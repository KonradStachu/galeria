package org.fossify.gallery.extras

import android.content.Context
import android.graphics.BitmapFactory
import org.fossify.commons.extensions.isVideoFast
import org.fossify.commons.helpers.AlphanumericComparator
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/** What tells whether two photos belong together. [rank] is the place among all photos from the oldest to the newest. */
class StoryPage(
    val key: String, val path: String, val time: Long, val rank: Int, val x: FloatArray, val guesses: Map<Int, Float>,
    val characters: Set<Int>, val ratio: Float
) {
    val folder = path.substringBeforeLast('/')
    private val name = path.substringAfterLast('/').substringBeforeLast('.')
    private val number = Regex("^(.*?)(\\d+)\\D*$").find(name)
    val stem = number?.groupValues?.get(1).orEmpty()
    val place = number?.groupValues?.get(2)?.toLongOrNull() ?: 0L
}

/** [photos] that seem to belong to the story with this [id]. [whole] is the story with them, in order. */
class StoryMore(val id: String, val photos: List<String>, val whole: List<String>)

/** Stories the agent has put together, and photos it has found for those that exist, waiting for the owner. */
class StoryFinding(val stories: List<List<String>>, val seen: Int, val more: List<StoryMore> = emptyList()) {
    val count get() = stories.size + more.size
}

/**
 * Puts photos with a common plot together. How much each clue counts is learned from the stories the owner has made and from
 * refused proposals. With few of them it stays close to what usually makes sense.
 */
object StoryFinder {
    private const val CLUES = 8
    private const val SURE = 0.55f
    private const val WORTH_KEEPING = 0.2f

    // with more photos only those close in time are compared
    private const val MOST_COMPARED = 1500
    private const val WINDOW = 60
    private const val NEIGHBOURS = 12

    private const val SURE_ENOUGH_TO_JOIN = 0.6f
    private const val HARDLY_ALIKE = 0.15f
    private const val MOST_JOINING = 20

    /** A constant, then: looks, contents, characters, order of downloading, time, shape, numbered names, folder. */
    private val USUAL = floatArrayOf(-5f, 4f, 4f, 1.2f, 1.5f, 1f, 1f, 3.5f, 0.3f)

    fun clues(a: StoryPage, b: StoryPage, rarity: (Int) -> Float): FloatArray {
        var shared = 0f
        var total = 0f
        a.guesses.forEach { (tag, sure) ->
            val other = b.guesses[tag] ?: 0f
            shared += minOf(sure, other) * rarity(tag)
            total += maxOf(sure, other) * rarity(tag)
        }
        b.guesses.forEach { (tag, sure) -> if (tag !in a.guesses) total += sure * rarity(tag) }
        val people = if (a.characters.isEmpty() || b.characters.isEmpty()) 0f else if (a.characters.any(b.characters::contains)) 1f else -1f
        // "pixiv_1234_p0" and "pixiv_1234_p1", but not two photos of a camera taken on the same day
        val isSeries = a.stem.length > 3 && a.stem == b.stem && a.place != b.place && abs(a.place - b.place) <= 30 && a.place < 1000 && b.place < 1000
        return floatArrayOf(
            dot(a.x, b.x), if (total > 0) shared / total else 0f, people, exp(-abs(a.rank - b.rank) / 8f), exp(-abs(a.time - b.time) / 600_000f),
            if (abs(a.ratio - b.ratio) < 0.03f * a.ratio) 1f else 0f, if (isSeries) 1f else 0f, if (a.folder == b.folder) 1f else 0f
        )
    }

    /**
     * For photos that may join a story long after it was made. The time between them is no evidence then, neither for nor against, so
     * the looks decide. Tried on pages of real comics: about a third of the missing ones are found, and hardly anything unrelated.
     */
    fun anyTime(clues: FloatArray) = clues.copyOf().also {
        it[3] = maxOf(it[3], 0.5f)
        it[4] = maxOf(it[4], 0.5f)
    }

    fun chance(weights: FloatArray, clues: FloatArray): Float {
        var sum = weights[0]
        for (i in 0 until CLUES) sum += weights[i + 1] * clues[i]
        return 1 / (1 + exp(-sum))
    }

    /** [together] holds the pairs of each story, so that a long one does not outweigh all the others. */
    fun learn(together: List<List<FloatArray>>, apart: List<FloatArray>): FloatArray {
        val w = USUAL.copyOf()
        val yes = together.filter { it.isNotEmpty() }
        if (yes.isEmpty() && apart.isEmpty()) return w
        val lessons = yes.flatMap { pairs -> pairs.map { Triple(it, 1f, minOf(1f, 10f / pairs.size)) } }.toMutableList()
        val weight = lessons.sumOf { it.third.toDouble() }.toFloat()
        val each = if (apart.isEmpty()) 0f else minOf(1f, maxOf(20f, 2 * weight) / apart.size)
        apart.forEach { lessons.add(Triple(it, 0f, each)) }
        val all = lessons.sumOf { it.third.toDouble() }.toFloat()
        val pull = 3f
        val step = 1f / (2.25f * all + pull)
        repeat(500) {
            val slope = FloatArray(w.size) { pull * (w[it] - USUAL[it]) }
            lessons.forEach { (clues, isYes, much) ->
                val error = (chance(w, clues) - isYes) * much
                slope[0] += error
                for (i in 0 until CLUES) slope[i + 1] += error * clues[i]
            }
            for (i in w.indices) w[i] -= step * slope[i]
        }
        return w
    }

    /** The most similar photos are joined first, and a group grows only while it stays similar as a whole. */
    fun group(pages: List<StoryPage>, chanceOf: (StoryPage, StoryPage) -> Float): List<List<StoryPage>> {
        class Link(var sum: Float, var best: Float)
        class Join(val a: Int, val b: Int, val score: Float, val versionA: Int, val versionB: Int)

        val sorted = pages.sortedBy { it.rank }
        val members = Array(sorted.size) { arrayListOf(it) }
        val links = Array(sorted.size) { HashMap<Int, Link>() }
        val version = IntArray(sorted.size)
        val queue = PriorityQueue<Join>(compareByDescending { it.score })
        // not only the closest pair decides: the first and the last page of a story may look different, yet not everything may differ
        fun score(a: Int, b: Int) = links[a].getValue(b).let { (it.sum / (members[a].size * members[b].size) + it.best) / 2 }
        fun offer(a: Int, b: Int) = score(a, b).let { if (it >= SURE) queue.add(Join(a, b, it, version[a], version[b])) }

        val reach = if (sorted.size <= MOST_COMPARED) sorted.size else WINDOW
        for (i in sorted.indices) for (j in i + 1 until minOf(sorted.size, i + reach)) {
            val p = chanceOf(sorted[i], sorted[j])
            if (p < WORTH_KEEPING) continue
            links[i][j] = Link(p, p)
            links[j][i] = links[i].getValue(j)
        }
        for (i in sorted.indices) links[i].keys.filter { it > i }.forEach { offer(i, it) }
        while (true) {
            val join = queue.poll() ?: break
            val (a, b) = join.a to join.b
            if (version[a] != join.versionA || version[b] != join.versionB || members[a].size + members[b].size > MAX_STORY_PHOTOS) continue
            members[a].addAll(members[b])
            members[b].clear()
            links[a].remove(b)
            links[b].forEach { (other, link) ->
                if (other == a) return@forEach
                links[other].remove(b)
                val mine = links[a][other]
                val joined = if (mine == null) link else Link(mine.sum + link.sum, maxOf(mine.best, link.best))
                links[a][other] = joined
                links[other][a] = joined
            }
            links[b].clear()
            version[a]++
            version[b]++
            links[a].keys.forEach { offer(a, it) }
        }
        return members.filter { it.size > 1 }.map { list -> list.sorted().map(sorted::get) }.sortedByDescending { it.size }
    }

    /**
     * Finds the story each of [groups] belongs to, by its place among [stories]. A group is taken as a whole or not at all. It has to be
     * surer than with a new story, since photos from any time are compared, see [anyTime].
     */
    fun extend(groups: List<List<StoryPage>>, stories: List<List<StoryPage>>, isRefused: (Int, StoryPage) -> Boolean, chanceOf: (StoryPage, StoryPage) -> Float): Map<Int, List<StoryPage>> {
        class Fit(val story: Int, val group: List<StoryPage>, val score: Float)

        val fits = groups.mapNotNull { group ->
            stories.indices.mapNotNull { i ->
                val story = stories[i]
                if (story.isEmpty() || group.any { isRefused(i, it) }) return@mapNotNull null
                // what is neither alike nor saved at a similar time is not worth a closer look
                if (group.none { a -> story.any { b -> abs(a.rank - b.rank) <= WINDOW || dot(a.x, b.x) > HARDLY_ALIKE } }) return@mapNotNull null
                var sum = 0f
                var best = 0f
                group.forEach { a -> story.forEach { b -> chanceOf(a, b).let { sum += it; best = maxOf(best, it) } } }
                Fit(i, group, (sum / (group.size * story.size) + best) / 2).takeIf { it.score >= SURE_ENOUGH_TO_JOIN }
            }.maxByOrNull { it.score }
        }
        return fits.groupBy { it.story }.mapValues { (story, list) ->
            var size = stories[story].size
            list.sortedByDescending { it.score }.flatMap { fit -> if (size + fit.group.size > minOf(MAX_STORY_PHOTOS, stories[story].size + MOST_JOINING)) emptyList() else fit.group.also { size += it.size } }
        }.filterValues { it.isNotEmpty() }
    }

    /** The order the owner has chosen stays. New photos go between the others only if the whole story is in the usual order. */
    fun insert(story: List<StoryPage>, added: List<StoryPage>, isNewestFirst: Boolean): List<StoryPage> =
        if (arrange(story, isNewestFirst) == story) arrange(story + added, isNewestFirst) else story + arrange(added, isNewestFirst)

    /** Whether the owner saves the pages of his stories from the last to the first. Assumed until his stories say otherwise. */
    fun isNewestFirst(stories: List<List<Long>>): Boolean {
        val steps = stories.flatMap { it.zipWithNext { a, b -> b.compareTo(a) } }
        return steps.count { it > 0 } <= steps.count { it < 0 }
    }

    fun arrange(pages: List<StoryPage>, isNewestFirst: Boolean): List<StoryPage> {
        val names = AlphanumericComparator()
        val byName = Comparator<StoryPage> { a, b -> names.compare(a.path.lowercase(), b.path.lowercase()) }
        val isNumbered = pages[0].stem.length > 3 && pages.all { it.stem == pages[0].stem && it.place < 1000 }
        if (isNumbered) return pages.sortedWith(byName)
        val byTime = if (isNewestFirst) compareByDescending<StoryPage> { it.time } else compareBy { it.time }
        return pages.sortedWith(byTime.then(byName))
    }

    // ---- the gallery ----

    /** Photos to look at first: the chosen ones and the lessons. */
    fun lessons(context: Context): List<String> {
        val here = Extras.visibleMedia(context, withVideos = true).mapTo(HashSet()) { it.path }
        return Folders.storyGroups(context).flatMap { it.within(here) }
    }

    /** The photos among [only], folders with everything inside. */
    fun targets(context: Context, only: List<String>): List<String> {
        val folders = only.filter { File(it).isDirectory }
        val chosen = only.toHashSet()
        val media = Extras.visibleMedia(context, withVideos = true) + folders.flatMap { Extras.visibleMedia(context, it, withVideos = true) }
        return media.map { it.path }.distinct().filter { path -> path in chosen || folders.any { with(FolderTree) { path.isInside(it) } } }
    }

    fun find(context: Context, paths: List<String>): StoryFinding {
        val dao = Extras.dao(context)
        val vocabulary = knownTags(context)
        val everything = (Extras.visibleMedia(context, withVideos = true).map { it.path } + paths).distinct()
        val keys = Extras.index(context, everything)
        val times = dao.allKeys().associate { it.path to it.modified }
        val names = AlphanumericComparator()
        val order = everything.filter { it in keys }.sortedWith(compareBy<String> { times[it] ?: 0L }.thenComparator { a, b -> names.compare(a.lowercase(), b.lowercase()) })
        val rank = order.withIndex().associate { it.value to it.index }
        val (ids, stories) = Folders.storyGroups(context).map { it.id to it.within(rank.keys) }.filter { it.second.size > 1 }.unzip()
        val taken = dao.allStoryItems().mapTo(HashSet()) { it.ckey }
        val refused = refused(context)
        val notJoining = notJoining(context)
        val pathOf = HashMap<String, String>()
        order.forEach { pathOf.putIfAbsent(keys.getValue(it), it) }

        // a copy of a photo is not its next page
        val chosen = paths.filter { it in rank && keys[it] !in taken }.distinctBy { keys[it] }
        val storyOf = HashMap<String, Int>()
        stories.forEachIndexed { i, story -> story.forEach { storyOf[it] = i } }
        val around = stories.flatten().flatMap { path -> rank.getValue(path).let { order.subList(maxOf(0, it - NEIGHBOURS), minOf(order.size, it + NEIGHBOURS + 1)) } }
        val needed = (chosen + stories.flatten() + around + (refused.flatten() + notJoining.map { it.second }).mapNotNull(pathOf::get)).toHashSet()
        val pages = pages(context, needed.toList(), keys, times, rank, vocabulary)
        val rarity = FloatArray(vocabulary.maxOf { it.index } + 1)
        vocabulary.forEach { rarity[it.index] = ln(1e7f / it.count.coerceAtLeast(1)) }
        val cluesOf = { a: StoryPage, b: StoryPage -> clues(a, b) { rarity[it] } }

        val together = stories.map { story ->
            val list = story.mapNotNull(pages::get)
            list.indices.flatMap { i -> (i + 1 until minOf(list.size, i + 6)).map { list[i] to list[it] } }.take(200).map { (a, b) -> cluesOf(a, b) }
        }
        val apart = stories.flatten().flatMap { path ->
            val here = pages[path] ?: return@flatMap emptyList()
            order.subList(maxOf(0, here.rank - NEIGHBOURS), minOf(order.size, here.rank + NEIGHBOURS + 1))
                .filter { storyOf[it] != storyOf[path] && keys[it] != here.key }.mapNotNull(pages::get).map { it to cluesOf(here, it) }
                // a free photo this close may simply not have been added yet, so it teaches nothing
                .filterNot { (page, clues) -> page.key !in taken && chance(USUAL, clues) >= SURE_ENOUGH_TO_JOIN }.map { it.second }
        }.shuffled(kotlin.random.Random(1)).take(4000)
        val wrong = refused.flatMap { group ->
            val list = group.mapNotNull { pathOf[it]?.let(pages::get) }
            list.zipWithNext().map { (a, b) -> cluesOf(a, b) }
        }
        // a photo refused in a story differs from all of it, but the closest one says the most
        val strangers = notJoining.mapNotNull { (id, key) ->
            val page = pathOf[key]?.let(pages::get) ?: return@mapNotNull null
            val story = ids.indexOf(id).takeIf { it >= 0 }?.let { stories[it] }?.mapNotNull(pages::get).orEmpty()
            story.maxByOrNull { dot(it.x, page.x) }?.let { cluesOf(page, it) }
        }
        val weights = learn(together, apart + wrong + strangers)
        val chanceOf = { a: StoryPage, b: StoryPage -> chance(weights, cluesOf(a, b)) }
        val free = chosen.mapNotNull(pages::get)
        val groups = group(free, chanceOf)
        // photos that belong together also join a story together
        val alone = groups.flatten().mapTo(HashSet()) { it.key }.let { grouped -> free.filter { it.key !in grouped }.map { listOf(it) } }
        val no = notJoining.toHashSet()
        val inStories = stories.map { it.mapNotNull(pages::get) }
        val joining = extend(groups + alone, inStories, { i, page -> (ids[i] to page.key) in no }) { a, b -> chance(weights, anyTime(cluesOf(a, b))) }
        val joined = joining.values.flatten().mapTo(HashSet()) { it.key }
        val found = groups.filter { it[0].key !in joined }
            .filterNot { story -> refused.any { isSame(it, story.map { page -> page.key }) } }
        val isNewestFirst = isNewestFirst(stories.map { story -> story.map { times[it] ?: 0L } })
        val more = joining.map { (i, added) -> StoryMore(ids[i], arrange(added, isNewestFirst).map { it.path }, insert(inStories[i], added, isNewestFirst).map { it.path }) }
        return StoryFinding(found.map { story -> arrange(story, isNewestFirst).map { it.path } }, chosen.size, more).also { save(context, it) }
    }

    /** Refused once, even if a photo more or less is in it now. */
    private fun isSame(a: List<String>, b: List<String>): Boolean {
        val shared = a.count(b.toHashSet()::contains)
        return shared >= 2 && shared >= 0.6f * (a.size + b.size - shared)
    }

    private fun pages(
        context: Context, paths: List<String>, keys: Map<String, String>, times: Map<String, Long>, rank: Map<String, Int>, vocabulary: List<KnownTag>
    ): Map<String, StoryPage> {
        val dao = Extras.dao(context)
        val characters = vocabulary.filter { it.isCharacter }.mapTo(HashSet()) { it.index }
        val wanted = paths.mapTo(HashSet()) { keys.getValue(it) }
        val looks = HashMap<String, Look>()
        var mean = FloatArray(0)
        var count = 0
        // the mean of the whole gallery: what all photos have in common says nothing about two of them
        generateSequence(0) { it + 300 }.map { dao.looks(it, 300) }.takeWhile { it.isNotEmpty() }.flatten().filter { it.features.isNotEmpty() }.forEach { look ->
            if (look.ckey in wanted) looks[look.ckey] = look
            if (mean.isEmpty()) mean = FloatArray(look.features.size)
            unpackFeatures(look.features).forEachIndexed { i, x -> mean[i] += x }
            count++
        }
        for (i in mean.indices) mean[i] /= count.toFloat()
        return paths.mapNotNull { path ->
            val look = looks[keys.getValue(path)] ?: return@mapNotNull null
            val guesses = Agent.readGuesses(look.guesses)
            path to StoryPage(
                look.ckey, path, times[path] ?: 0L, rank.getValue(path), unpackFeatures(look.features, mean), guesses.filter { it.value >= 0.2f && it.key >= RecipeEditor.RATINGS },
                guesses.filter { it.value >= 0.5f && it.key in characters }.keys, ratioOf(path)
            )
        }.toMap()
    }

    private fun ratioOf(path: String): Float {
        if (path.isVideoFast()) return filmRatio(path)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        return if (options.outWidth > 0 && options.outHeight > 0) options.outHeight.toFloat() / options.outWidth else 1f
    }

    // ---- what waits for the owner, and what he did not want ----

    private fun file(context: Context) = File(context.filesDir, "agent_stories.json")

    private fun refusedFile(context: Context) = File(context.filesDir, "agent_stories_refused.json")

    private fun write(lists: List<List<String>>) = JSONArray().apply { lists.forEach { put(JSONArray(it)) } }

    private fun read(rows: JSONArray) = (0 until rows.length()).map { rows.getJSONArray(it) }.map { row -> (0 until row.length()).map(row::getString) }

    @Synchronized
    fun save(context: Context, finding: StoryFinding) =
        file(context).writeText(JSONObject().put("seen", finding.seen).put("stories", write(finding.stories)).put("more", JSONArray().apply {
            finding.more.forEach { put(JSONObject().put("id", it.id).put("photos", JSONArray(it.photos)).put("whole", JSONArray(it.whole))) }
        }).toString())

    /**
     * Photos inside the waiting stories that look the same, although their files differ. The best one of each group is first.
     * Comparing takes a while, so it is done once and remembered with the stories.
     */
    fun lookAlikes(context: Context): List<List<String>> {
        fun saved() = try {
            JSONObject(file(context).readText())
        } catch (_: Exception) {
            null
        }

        val now = saved() ?: return emptyList()
        val found = now.optJSONArray("same")?.let(::read) ?: read(now.getJSONArray("stories")).flatMap { story -> findLookAlikes(story).map { group -> group.map { it.path } } }.also { same ->
            synchronized(this) {
                // unless other stories were found in the meantime
                saved()?.takeIf { it.getJSONArray("stories").toString() == now.getJSONArray("stories").toString() }?.let { file(context).writeText(it.put("same", write(same)).toString()) }
            }
        }
        return found.map { group -> group.filter { File(it).exists() } }.filter { it.size > 1 }
    }

    /** Without photos that are gone, and without those that have found their story since. */
    fun last(context: Context): StoryFinding? {
        val saved = try {
            JSONObject(file(context).readText())
        } catch (_: Exception) {
            return null
        }
        val stories = read(saved.getJSONArray("stories")).map { story -> story.filter { File(it).exists() } }
        val more = saved.optJSONArray("more")?.let { rows -> (0 until rows.length()).map(rows::getJSONObject) }.orEmpty().map { row ->
            fun paths(name: String) = row.getJSONArray(name).let { list -> (0 until list.length()).map(list::getString) }.filter { File(it).exists() }
            StoryMore(row.getString("id"), paths("photos"), paths("whole"))
        }
        val keys = Extras.index(context, (stories.flatten() + more.flatMap { it.photos }).distinct())
        val dao = Extras.dao(context)
        val taken = dao.allStoryItems().mapTo(HashSet()) { it.ckey }
        val ids = dao.allStories().mapTo(HashSet()) { it.id }
        fun isFree(path: String) = keys[path] != null && keys[path] !in taken
        return StoryFinding(stories.map { it.filter(::isFree) }.filter { it.size > 1 }, saved.getInt("seen"), more.filter { it.id in ids }.mapNotNull { one ->
            val (free, gone) = one.photos.partition(::isFree)
            StoryMore(one.id, free, one.whole - gone.toSet()).takeIf { free.isNotEmpty() }
        })
    }

    fun create(context: Context, story: List<String>) {
        val keys = Extras.index(context, story)
        Extras.saveStory(context, null, "", story.mapNotNull(keys::get).distinct())
    }

    @Synchronized
    fun refuse(context: Context, story: List<String>) {
        val keys = Extras.index(context, story)
        refusedFile(context).writeText(write((listOf(story.mapNotNull(keys::get)) + refused(context)).take(200)).toString())
        val same = lookAlikes(context)
        last(context)?.let { now -> save(context, StoryFinding(now.stories.filter { it.none(story::contains) }, now.seen, now.more)) }
        file(context).takeIf { it.exists() }?.let { it.writeText(JSONObject(it.readText()).put("same", write(same)).toString()) }
    }

    /** The story grows by [more]. If the owner has changed it since, the photos go to its end. */
    fun join(context: Context, more: StoryMore) {
        val dao = Extras.dao(context)
        val story = dao.allStories().firstOrNull { it.id == more.id } ?: return
        val now = dao.allStoryItems().filter { it.storyId == more.id }.sortedBy { it.position }.map { it.ckey }
        val keys = Extras.index(context, (more.whole + more.photos).distinct())
        val added = more.photos.mapNotNull(keys::get).distinct() - now.toSet()
        val whole = more.whole.mapNotNull(keys::get).distinct()
        Extras.saveStory(context, story.id, story.name, if (whole - added.toSet() == now) whole else now + added)
    }

    /** These photos do not belong to that story. They may still be proposed for another one. */
    @Synchronized
    fun refuse(context: Context, more: StoryMore) {
        val keys = Extras.index(context, more.photos)
        val rows = more.photos.mapNotNull(keys::get).distinct().map { more.id to it } + notJoining(context)
        notJoiningFile(context).writeText(write(rows.distinct().take(1000).map { listOf(it.first, it.second) }).toString())
        last(context)?.let { now -> save(context, StoryFinding(now.stories, now.seen, now.more.filter { it.id != more.id })) }
    }

    private fun notJoiningFile(context: Context) = File(context.filesDir, "agent_stories_not_joining.json")

    /** Ids of stories with keys of photos refused there. */
    private fun notJoining(context: Context): List<Pair<String, String>> = try {
        read(JSONArray(notJoiningFile(context).readText())).map { it[0] to it[1] }
    } catch (_: Exception) {
        emptyList()
    }

    fun refused(context: Context): List<List<String>> = try {
        read(JSONArray(refusedFile(context).readText()))
    } catch (_: Exception) {
        emptyList()
    }
}
