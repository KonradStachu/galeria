package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import java.io.File
import kotlin.math.ln
import kotlin.random.Random

/**
 * Tags photos on the phone. Runs only when asked to, never touches tags given by hand, never moves or deletes files.
 * Every photo is looked at once. Tagging itself takes little time and is done again on every run, with what was learned since.
 */
object Agent {
    enum class Phase { IDLE, LOOKING, TAGGING, DONE, FAILED }

    /** Own tags waiting for more photos, with how many they have. */
    class Report(val photos: Int, val tags: Int, val top: List<TagCount>, val learned: List<String>, val waiting: List<TagCount>)

    class State(
        val phase: Phase = Phase.IDLE, val done: Int = 0, val total: Int = 0, val secondsLeft: Long = -1,
        val report: Report? = null, val error: String? = null
    ) {
        val isBusy get() = phase == Phase.LOOKING || phase == Phase.TAGGING
    }

    @Volatile
    var state = State()
        private set

    @Volatile
    private var isStopped = false

    fun start(context: Context) {
        if (state.isBusy) return
        state = State(Phase.LOOKING)
        ContextCompat.startForegroundService(context, Intent(context, AgentService::class.java))
    }

    /** Whatever has been looked at so far still gets its tags. The next run goes on from there. */
    fun stop() {
        isStopped = true
    }

    fun work(context: Context, open: () -> Eyes = { ModelEyes(context) }) {
        isStopped = false
        state = State(Phase.LOOKING)
        state = try {
            val subjects = subjects(context)
            look(context, subjects, open)
            state = State(Phase.TAGGING, state.done, state.total)
            State(Phase.DONE, report = tag(context, subjects.keys))
        } catch (e: UnsatisfiedLinkError) {
            State(Phase.FAILED, error = context.getString(org.fossify.gallery.R.string.agent_unsupported))
        } catch (e: OutOfMemoryError) {
            State(Phase.FAILED, error = e.toString())
        } catch (e: Exception) {
            State(Phase.FAILED, error = e.toString())
        }
    }

    /** What to look at under each key: a photo, or several pages of a comic. */
    private fun subjects(context: Context): Map<String, List<String>> {
        val photos = Extras.visibleMedia(context).map { it.path }
        val comics = Extras.comics(context)
        val keys = Extras.index(context, photos + comics.map { it.path })
        val result = LinkedHashMap<String, List<String>>()
        // photos with own tags first, so that stopping early still leaves something to learn from
        val tagged = Extras.dao(context).allTags().filter { it.source == TAG_FROM_USER }.map { it.ckey }.toHashSet()
        photos.sortedBy { keys[it] !in tagged }.forEach { path -> keys[path]?.let { result.putIfAbsent(it, listOf(path)) } }
        comics.forEach { comic ->
            val pages = comic.pages.map(File::getPath)
            val chosen = (0 until PAGES).map { pages[it * (pages.size - 1) / (PAGES - 1)] }.distinct()
            keys[comic.path]?.let { result.putIfAbsent(it, chosen) }
        }
        return result
    }

    private fun look(context: Context, subjects: Map<String, List<String>>, open: () -> Eyes) {
        val dao = Extras.dao(context)
        val known = dao.lookedAt().toHashSet()
        val left = subjects.filterKeys { it !in known }
        if (left.isEmpty()) return
        open().use { eyes ->
            val fresh = ArrayList<Look>()
            val started = System.nanoTime()
            var done = 0
            for ((key, paths) in left) {
                if (isStopped) break
                val sights = paths.mapNotNull(eyes::look)
                fresh.add(if (sights.isEmpty()) Look(key, ByteArray(0), "") else remember(key, sights))
                done++
                val each = (System.nanoTime() - started) / done / 1e9
                state = State(Phase.LOOKING, done, left.size, if (done < 5) -1 else (each * (left.size - done)).toLong())
                if (fresh.size == 20) {
                    dao.putLooks(ArrayList(fresh))
                    fresh.clear()
                }
            }
            dao.putLooks(fresh)
        }
    }

    private fun remember(key: String, sights: List<Sight>): Look {
        val features = average(sights.map { it.features })
        val scores = average(sights.map { it.scores })
        val guesses = scores.indices.filter { scores[it] >= 0.05f }.joinToString(";") { "$it:${(scores[it] * 100).toInt()}" }
        return Look(key, packFeatures(features), guesses)
    }

    private fun average(rows: List<FloatArray>) = FloatArray(rows[0].size) { i -> rows.sumOf { it[i].toDouble() }.toFloat() / rows.size }

    // ---- tagging ----

    private class Photo(val key: String, val packed: ByteArray, val guesses: Map<Int, Float>)

    private class Rule(val tag: String, val index: Int?, val rule: TagRule, val most: Int)

    private fun tag(context: Context, present: Set<String>): Report {
        val dao = Extras.dao(context)
        val vocabulary = knownTags(context)
        val byName = vocabulary.associateBy { it.name }
        val photos = generateSequence(0) { it + PAGE }.map { dao.looks(it, PAGE) }.takeWhile { it.isNotEmpty() }.flatten()
            .filter { it.ckey in present && it.features.isNotEmpty() }
            .map { Photo(it.ckey, it.features, readGuesses(it.guesses)) }.toList()
        if (photos.isEmpty()) return Report(0, 0, emptyList(), emptyList(), emptyList())

        val mean = FloatArray(photos[0].packed.size)
        photos.forEach { photo -> unpackFeatures(photo.packed).forEachIndexed { i, x -> mean[i] += x / photos.size } }

        val rows = dao.allTags()
        val own = rows.filter { it.source == TAG_FROM_USER }.groupBy({ it.ckey }, { it.tag }).mapValues { it.value.toSet() }
        val refused = dao.rejected().groupBy({ it.tag }, { it.ckey }).mapValues { it.value.toSet() }
        val main = dao.mainTags().filter { "*" !in refused[it].orEmpty() }

        val learned = ArrayList<String>()
        val waiting = ArrayList<TagCount>()
        val rules = main.mapNotNull { tag ->
            val index = (byName[tag] ?: byName[tag.removeSuffix("s")])?.index
            val yes = photos.count { tag in own[it.key].orEmpty() }
            when {
                yes >= TagRule.MIN_EXAMPLES -> {
                    learned.add(tag)
                    Rule(tag, index, learnTag(lessons(photos, tag, index, own, refused[tag].orEmpty(), mean), index != null), if (index != null) Int.MAX_VALUE else maxOf(20, yes * 3))
                }
                index != null -> Rule(tag, index, TagRule.known(), Int.MAX_VALUE)
                else -> null.also { if (yes > 0) waiting.add(TagCount(tag, yes)) }
            }
        }

        val found = ArrayList<TagRow>()
        val scored = rules.map { ArrayList<Pair<Float, String>>() }
        photos.forEach { photo ->
            val x = unpackFeatures(photo.packed, mean)
            rules.forEachIndexed { i, rule ->
                val score = rule.rule.score(x, priorOf(photo, rule.index))
                if (score > rule.rule.threshold && isFree(photo.key, rule.tag, own, refused)) scored[i].add(score to photo.key)
            }
        }
        rules.forEachIndexed { i, rule ->
            scored[i].sortedByDescending { it.first }.take(rule.most).forEach { found.add(TagRow(it.second, rule.tag, TAG_FROM_AGENT)) }
        }
        found.addAll(proposals(photos, vocabulary, main.toSet(), own, refused))

        dao.replaceAgentTags(found)
        val counts = found.groupingBy { it.tag }.eachCount().map { TagCount(it.key, it.value) }.sortedByDescending { it.cnt }
        return Report(found.distinctBy { it.ckey }.size, found.size, counts, learned, waiting.sortedByDescending { it.cnt })
    }

    private fun isFree(key: String, tag: String, own: Map<String, Set<String>>, refused: Map<String, Set<String>>) =
        tag !in own[key].orEmpty() && refused[tag].orEmpty().let { key !in it && "*" !in it }

    /** The strongest and most telling things in each photo, as long as they come up more than once or twice. */
    private fun proposals(
        photos: List<Photo>, vocabulary: List<KnownTag>, main: Set<String>, own: Map<String, Set<String>>, refused: Map<String, Set<String>>
    ): List<TagRow> {
        val all = photos.flatMap { photo ->
            photo.guesses.mapNotNull { (index, sure) -> vocabulary.getOrNull(index)?.let { it to sure } }
                .filter { (tag, sure) -> tag.canPropose && tag.name !in main && sure >= if (tag.isCharacter) 0.75f else 0.5f }
                .sortedByDescending { (tag, sure) -> sure * ln(1e7f / tag.count) }
                .take(PROPOSALS)
                .filter { isFree(photo.key, it.first.name, own, refused) }
                .map { TagRow(photo.key, it.first.name, TAG_FROM_AGENT) }
        }
        val counts = all.groupingBy { it.tag }.eachCount()
        val least = if (photos.size < 200) 1 else 3
        val kept = counts.filterValues { it >= least }.entries.sortedByDescending { it.value }.take(MOST_PROPOSED).map { it.key }.toSet()
        return all.filter { it.tag in kept }
    }

    private fun lessons(
        photos: List<Photo>, tag: String, index: Int?, own: Map<String, Set<String>>, refused: Set<String>, mean: FloatArray
    ): List<Example> {
        val random = Random(tag.hashCode())
        val (yes, rest) = photos.partition { tag in own[it.key].orEmpty() }
        val wrong = rest.filter { it.key in refused }
        // photos with other tags were looked through by the owner, untagged ones may simply be waiting for their turn
        val without = rest.filter { it.key !in refused && own[it.key].orEmpty().isNotEmpty() }.shuffled(random).take(300)
        val unknown = rest.filter { own[it.key].orEmpty().isEmpty() && it.key !in refused && (index == null || (it.guesses[index] ?: 0f) < 0.35f) }
            .shuffled(random).take(300)
        val example = { photo: Photo, isYes: Boolean, weight: Float -> Example(unpackFeatures(photo.packed, mean), priorOf(photo, index), isYes, weight) }
        return yes.shuffled(random).take(400).map { example(it, true, 1f) } + wrong.map { example(it, false, 3f) } +
            without.map { example(it, false, 1f) } + unknown.map { example(it, false, 0.3f) }
    }

    private fun priorOf(photo: Photo, index: Int?) = if (index == null) 0f else logit(photo.guesses[index] ?: 0f)

    private fun readGuesses(text: String): Map<Int, Float> = if (text.isEmpty()) emptyMap() else text.split(';').associate {
        val at = it.indexOf(':')
        it.substring(0, at).toInt() to it.substring(at + 1).toInt() / 100f
    }

    fun undo(context: Context) {
        Extras.dao(context).undoAgent()
        state = State()
    }

    private const val PAGES = 6
    private const val PAGE = 300
    private const val PROPOSALS = 6
    private const val MOST_PROPOSED = 300
}
