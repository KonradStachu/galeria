package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.toast
import org.fossify.gallery.R
import org.fossify.gallery.extensions.config
import java.io.File
import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random

/**
 * Tags photos on the phone. Runs only when asked to, never touches tags given by hand, never moves or deletes files.
 * Every photo is looked at once. Tagging itself takes little time and is done again on every run, with what was learned since.
 */
object Agent {
    enum class Phase { IDLE, LOOKING, TAGGING, DONE, FAILED }

    enum class Job {
        TAGS, SORT, ANALYZE, CHECK_TAGS, CHECK_FOLDER, STORIES, EXPAND,

        /** The only one that is about comics. All others leave them alone. */
        COMICS,

        /** Not work, only a question about photos that have come since. */
        NEW,

        /** Not work either: names of comics to decide about. */
        NAMES;

        val isAboutFolders get() = this == SORT || this == CHECK_FOLDER
    }

    /** Own tags waiting for more photos, with how many they have. */
    class Report(
        val photos: Int, val tags: Int, val top: List<TagCount>, val learned: List<String>, val waiting: List<TagCount>,
        val seenKeys: Set<String> = emptySet(), val taggedKeys: Set<String> = emptySet()
    )

    /** New photos to go through for each chosen tag, and [strangers]: tags the agent cannot look for yet. [isWhole] unless it was stopped. */
    class Expansion(val found: List<TagCount>, val strangers: List<String>, val isWhole: Boolean = true)

    /** [tags] given to [comics], [failed] of them could not be read. [secondsEach] is what reading one took. */
    class ComicReport(val comics: Int, val tags: Int, val failed: Int, val secondsEach: Int, val refused: List<String>)

    class State(
        val phase: Phase = Phase.IDLE, val done: Int = 0, val total: Int = 0, val secondsLeft: Long = -1,
        val report: Report? = null, val sorted: Matching? = null, val checkedTags: TagCheck? = null, val stories: StoryFinding? = null, val comics: ComicReport? = null, val expanded: Expansion? = null, val copies: Int = 0, val error: String? = null,
        /** While learning tags, [done] and [total] count them. */
        val isLearning: Boolean = false,
        /** How much of the next one is done already, for those that take minutes. */
        val part: Float = 0f
    ) {
        /** For a progress bar that goes up to [total] times [STEPS]. */
        val steps get() = ((done + part) * STEPS).toInt()

        val isBusy get() = phase == Phase.LOOKING || phase == Phase.TAGGING
    }

    const val STEPS = 1000

    /** Own words of the agent are shown only from this many photos on. */
    @Volatile
    var leastPhotos = 10

    @Volatile
    var state = State()
        private set(value) {
            val isNew = field.phase != value.phase
            field = value
            if (isNew) changed()
        }

    private val watchers = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /** Called on the main thread when the agent starts, ends or leaves a message. */
    fun watch(watcher: () -> Unit) = watchers.add(watcher)

    fun unwatch(watcher: () -> Unit) = watchers.remove(watcher)

    fun changed() {
        main.post { watchers.forEach { it() } }
    }

    @Volatile
    private var isStopped = false

    /** Folders and photos to tag, null for the whole gallery. */
    @Volatile
    private var scope: List<String>? = null

    @Volatile
    var job = Job.ANALYZE
        private set

    fun start(context: Context, only: List<String>? = null, job: Job = Job.ANALYZE) {
        if (state.isBusy) return
        scope = only
        this.job = job
        state = State(Phase.LOOKING)
        ContextCompat.startForegroundService(context, Intent(context, AgentService::class.java))
    }

    /** Told to stop, but what it is in the middle of has to end first. */
    val isStopping get() = isStopped && state.isBusy

    /** Whatever has been looked at so far still gets its tags. The next run goes on from there. */
    fun stop() {
        isStopped = true
    }

    /** With null for the whole gallery. */
    fun startFor(activity: BaseSimpleActivity, paths: List<String>?, job: Job, done: () -> Unit = {}) = when {
        paths?.isEmpty() == true -> activity.toast(R.string.agent_no_photos)
        state.isBusy -> activity.toast(R.string.agent_is_busy)
        else -> activity.handleNotificationPermission {
            // works without the permission too, only the progress stays out of the notifications
            start(activity.applicationContext, paths, job)
            done()
        }
    }

    fun work(context: Context, only: List<String>? = scope, job: Job = this.job, openReader: () -> PlotReader = { readerOf(context) }, open: () -> Eyes = { ModelEyes(context) }) {
        isStopped = false
        state = State(Phase.LOOKING)
        val result = run(context, only, job, open, openReader)
        if (job == Job.COMICS) AgentNotes.remindOfNames(context)
        // the message first, so that it is there when the screens hear about the end
        AgentNotes.add(context, job, result, tagged)
        state = result
    }

    private var tagged = emptyList<String>()

    // in nanoseconds, of the last time tags were learned
    @Volatile
    private var learningTime = 0L

    private fun readerOf(context: Context): PlotReader = PlotModel.ready(context)?.let { ModelReader(it.words, it.eyes, it.kind) } ?: throw ModelReader.CannotRead("model")

    /** Both agents work here: one reads the plot, the other one looks for characters and things on the pages. */
    private fun tagComics(context: Context, only: List<String>, open: () -> Eyes, openReader: () -> PlotReader): State {
        ComicOrder.forgetMisread(context)
        val everything = subjects(context, only, withComics = true)
        val comics = Extras.comics(context).associateBy { it.path }
        val targets = everything.filterValues { it.isTarget && it.path in comics }
        look(context, targets.mapValues { it.value.files }, emptySet(), open)
        state = State(Phase.LOOKING)
        val unread = PlotTags.read(context, targets.mapValues { comics.getValue(it.value.path) }, openReader, { isStopped }) { done, total, left, part -> state = State(Phase.LOOKING, done, total, left, part = part) }
        state = State(Phase.TAGGING, state.done, state.total)
        val report = tag(context, everything, targets.keys, isBold = false, hasSecondChances = false, open, PlotTags.found(context, targets.keys))
        tagged = targets.filterKeys(report.taggedKeys::contains).values.map { it.path }
        return State(Phase.DONE, comics = ComicReport(report.photos, report.tags, unread.failed, context.config.plotSeconds, unread.refused))
    }

    private fun run(context: Context, only: List<String>?, job: Job, open: () -> Eyes, openReader: () -> PlotReader): State {
        tagged = emptyList()
        return try {
            if (job.isAboutFolders) {
                val matching = FolderMatcher.match(context, only.orEmpty(), job == Job.CHECK_FOLDER, { look(context, it, emptySet(), open) }) { state = State(Phase.TAGGING) }
                return State(Phase.DONE, sorted = matching)
            }
            if (job == Job.STORIES) {
                val targets = StoryFinder.targets(context, only.orEmpty())
                val paths = (targets + StoryFinder.lessons(context)).distinct()
                look(context, Extras.index(context, paths).entries.associate { it.value to listOf(it.key) }, emptySet(), open)
                state = State(Phase.TAGGING)
                val found = StoryFinder.find(context, targets)
                return State(Phase.DONE, stories = found, copies = StoryFinder.lookAlikes(context).sumOf { it.size - 1 })
            }
            if (job == Job.EXPAND) {
                val everything = subjects(context, null)
                look(context, everything.mapValues { it.value.files }, emptySet(), open)
                if (only.orEmpty().any(Concepts::isMadeByAi)) lookForAi(context, everything.mapValues { it.value.files }, open)
                state = State(Phase.TAGGING, state.done, state.total)
                val result = expand(context, everything, only.orEmpty(), open)
                // what the message leads to: also to what was found earlier and still waits
                val dao = Extras.dao(context)
                tagged = only.orEmpty().filter { tag -> dao.rowsWithTag(tag).any { it.source == TAG_FROM_AGENT } }
                return State(Phase.DONE, expanded = result)
            }
            if (job == Job.COMICS) return tagComics(context, only.orEmpty(), open, openReader)
            lookAgainAtGifs(context)
            val everything = subjects(context, only)
            val targets = if (only == null) everything else everything.filterValues { it.isTarget }
            // a chosen folder is analysed again because something is wrong there, so it gets a closer look
            val again = if (job == Job.ANALYZE && only != null) targets.keys else emptySet()
            // photos tagged by hand are the lessons, so they are looked at even when only others get tags
            look(context, everything.filterValues { it.isTarget || it.isLesson }.mapValues { it.value.files }, again, open)
            lookForAi(context, everything.filterValues { it.isTarget || it.isLesson }.mapValues { it.value.files }, open)
            if (job == Job.CHECK_TAGS) {
                state = State(Phase.TAGGING, state.done, state.total)
                val found = check(context, everything.keys, targets)
                TagCheck.save(context, found)
                return State(Phase.DONE, checkedTags = found)
            }
            if (only == null && !isStopped) context.config.wasGalleryAnalyzed = true
            state = State(Phase.TAGGING, state.done, state.total)
            val report = tag(context, everything, targets.keys, isBold = job == Job.TAGS, hasSecondChances = job == Job.ANALYZE && only == null && !isStopped, open)
            val shown = if (only == null) report.taggedKeys else report.seenKeys
            tagged = targets.filterKeys(shown::contains).values.map { it.path }
            State(Phase.DONE, report = report)
        } catch (e: ModelReader.CannotRead) {
            State(Phase.FAILED, error = context.getString(when (e.reason) {
                "memory" -> R.string.comics_no_memory
                "processor" -> R.string.comics_no_processor
                else -> R.string.comics_no_model
            }))
        } catch (e: FolderMatcher.TooFewFolders) {
            State(Phase.FAILED, error = context.getString(R.string.sort_too_few))
        } catch (e: UnsatisfiedLinkError) {
            State(Phase.FAILED, error = context.getString(R.string.agent_unsupported))
        } catch (e: OutOfMemoryError) {
            State(Phase.FAILED, error = e.toString())
        } catch (e: Exception) {
            State(Phase.FAILED, error = e.toString())
        }
    }

    /** Earlier versions saw only the first frame. */
    private fun lookAgainAtGifs(context: Context) {
        if (context.config.wereGifsSeenWhole) return
        val dao = Extras.dao(context)
        dao.allKeys().filter { fileTagOf(it.path) != null }.map { it.ckey }.chunked(500).forEach(dao::forgetLooks)
        context.config.wereGifsSeenWhole = true
    }

    /** A photo, or a comic with several of its pages to look at. */
    private class Subject(val path: String, val files: List<String>, val isTarget: Boolean, val isLesson: Boolean)

    private fun subjects(context: Context, only: List<String>?, withComics: Boolean = false): Map<String, Subject> {
        val folders = only.orEmpty().filter { File(it).isDirectory }
        val chosen = only.orEmpty().toHashSet()
        fun isTarget(path: String) = only == null || path in chosen || folders.any { with(FolderTree) { path.isInside(it) } }
        val media = Extras.visibleMedia(context, withVideos = true) + folders.flatMap { Extras.visibleMedia(context, it, withVideos = true) }
        val photos = (media.map { it.path } + (chosen - folders.toSet())).distinct()
        val comics = if (withComics) Extras.comics(context) else emptyList()
        val keys = Extras.index(context, photos + comics.map { it.path })
        val result = LinkedHashMap<String, Subject>()
        // photos with own tags first, so that stopping early still leaves something to learn from
        val tagged = Extras.dao(context).allTags().filter { it.source == TAG_FROM_USER && it.tag !in FILE_TAGS }.map { it.ckey }.toHashSet()
        fun add(path: String, files: List<String>) {
            val key = keys[path] ?: return
            // the same photo can lie in two folders
            if (result[key]?.isTarget != true) result[key] = Subject(path, files, isTarget(path), key in tagged)
        }
        photos.sortedBy { keys[it] !in tagged }.forEach { add(it, listOf(it)) }
        comics.forEach { comic ->
            add(comic.path, pagesSeen(comic.pages))
        }
        return result
    }

    /** The pages of a comic the agent judges it by, from all over it. */
    fun pagesSeen(pages: List<File>): List<String> =
        if (pages.isEmpty()) emptyList() else (0 until PAGES).map { pages[it * (pages.size - 1) / (PAGES - 1)].path }.distinct()

    /** A single photo, quietly and without tagging it. */
    fun lookAtOne(context: Context, key: String, path: String, open: () -> Eyes = { ModelEyes(context) }): Look =
        (open().use { it.look(path) }?.let { remember(key, listOf(it)) } ?: Look(key, ByteArray(0), "")).also { Extras.dao(context).putLooks(listOf(it)) }

    private fun look(context: Context, subjects: Map<String, List<String>>, again: Set<String>, open: () -> Eyes) {
        val dao = Extras.dao(context)
        val known = dao.lookedAt().toHashSet()
        val left = subjects.filterKeys { it !in known || it in again }
        if (left.isEmpty()) return
        open().use { eyes ->
            eyes.getReady(left.size)
            val fresh = ArrayList<Look>()
            val started = System.nanoTime()
            var done = 0
            inLanes(eyes.lanes, left.entries, { isStopped }, { (key, paths) ->
                val sights = paths.mapNotNull { if (key in again) eyes.lookClosely(it) else eyes.look(it) }
                if (sights.isEmpty()) Look(key, ByteArray(0), "") else remember(key, sights)
            }) { look ->
                fresh.add(look)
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

    /** A second, small model that knows only one thing. Each picture, film and GIF is shown to it once, also those looked at long ago. */
    private fun lookForAi(context: Context, subjects: Map<String, List<String>>, open: () -> Eyes) {
        val dao = Extras.dao(context)
        if (isStopped || MADE_BY_AI in dao.bannedTags()) return
        val known = dao.madeByAi().mapTo(HashSet()) { it.ckey }
        val left = subjects.filterKeys { it !in known }
        if (left.isEmpty()) return
        open().use { eyes ->
            eyes.getReady(left.size)
            val fresh = ArrayList<MadeByAi>()
            val started = System.nanoTime()
            var done = 0
            inLanes(eyes.lanes, left.entries, { isStopped }, { (key, paths) -> MadeByAi(key, paths.mapNotNull(eyes::madeByAi).ifEmpty { listOf(0f) }.average().toFloat()) }) { answer ->
                fresh.add(answer)
                done++
                val each = (System.nanoTime() - started) / done / 1e9
                state = State(Phase.LOOKING, done, left.size, if (done < 5) -1 else (each * (left.size - done)).toLong())
                if (fresh.size == 50) {
                    dao.putMadeByAi(ArrayList(fresh))
                    fresh.clear()
                }
            }
            dao.putMadeByAi(fresh)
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

    /** [unseen] by photo: judged as if its tags were not known. The tag is given above [from], which for characters is more than the rule asks for. */
    private class Rule(
        val tag: String, val meaning: Meaning?, val rule: TagRule, val most: Int, val unseen: Map<String, Float>, val doubt: Float, val belongs: Float, val from: Float,
        val veto: ((Map<Int, Float>) -> Boolean)?, val strangers: List<String>, val isCharacter: Boolean
    ) {
        /** Characters are mistaken too easily to be bold with them. */
        val boldFrom get() = if (isCharacter) from else from - BOLDER

        fun allows(photo: Photo) = veto?.invoke(photo.guesses) != true

        /** From 0 to 1, where just enough is the same for every tag, however it was learned. */
        fun sureness(score: Float) = 1 / (1 + exp(-(score - rule.threshold + logit(0.35f))))
    }

    private class Knowledge(
        val vocabulary: List<KnownTag>, val photos: List<Photo>, val mean: FloatArray, val rows: List<TagRow>, val own: Map<String, Set<String>>,
        val refused: Map<String, Set<String>>, val main: List<String>, val rules: List<Rule>, val learned: List<String>, val waiting: List<TagCount>,
        val concepts: Concepts, val characters: Characters
    )

    private fun comicKeys(context: Context): Set<String> = Extras.comics(context).map { it.path }.let { Extras.index(context, it).values.toHashSet() }

    /** Learns from everything in [present], all tags or [only] some. */
    private fun learn(context: Context, present: Set<String>, only: Set<String>? = null): Knowledge? {
        val dao = Extras.dao(context)
        val vocabulary = knownTags(context)
        val concepts = Concepts.of(vocabulary, dao)
        val rows = dao.allTags()
        val own = rows.filter { it.source == TAG_FROM_USER && it.tag !in FILE_TAGS }.groupBy({ it.ckey }, { it.tag }).mapValues { it.value.toSet() }
        val rejected = dao.rejected()
        val refused = rejected.groupBy({ it.tag }, { it.ckey }).mapValues { it.value.toSet() }
        val refusedOn = rejected.groupBy({ it.ckey }, { it.tag }).mapValues { it.value.toSet() }
        val madeByAi = dao.madeByAi().associate { it.ckey to it.sure }
        val photos = generateSequence(0) { it + PAGE }.map { dao.looks(it, PAGE) }.takeWhile { it.isNotEmpty() }.flatten()
            .filter { it.ckey in present && it.features.isNotEmpty() }
            .map { look ->
                val guesses = concepts.withOwnTags(readGuesses(look.guesses) + (MADE_BY_AI_NUMBER to (madeByAi[look.ckey] ?: 0f)), own[look.ckey].orEmpty(), refusedOn[look.ckey].orEmpty())
                Photo(look.ckey, look.features, guesses)
            }.toList()
        if (photos.isEmpty()) return null

        val mean = FloatArray(photos[0].packed.size)
        photos.forEach { photo -> unpackFeatures(photo.packed).forEachIndexed { i, x -> mean[i] += x / photos.size } }

        // a comic shows different things on each page, so what it is tagged with teaches nothing about single photos
        val comics = comicKeys(context)
        val onlyForComics = PlotTags.onlyForComics(context, own.filterKeys { it !in comics }.values.flatten().toSet())
        val main = (dao.mainTags() + concepts.names).distinct().filter { it !in onlyForComics && it !in FILE_TAGS && !isOffLimits(it) && "*" !in refused[it].orEmpty() && (only == null || it in only) }

        // accepting one guess on a photo does not mean that the owner has thought about all its other tags
        val accepted = dao.accepted().groupBy({ it.ckey }, { it.tag }).mapValues { it.value.toSet() }
        val gone = dao.reviewed().mapTo(HashSet()) { it.ckey }
        own.forEach { (key, tags) -> if ((tags - accepted[key].orEmpty()).isNotEmpty()) gone.add(key) }
        // guesses still to be accepted or taken off teach nothing yet
        val cancelled = AgentCancel.undecided(context, dao.reviewed().mapTo(HashSet()) { it.ckey })
        val waitingFor = rows.filter { it.source == TAG_FROM_AGENT }.groupBy({ it.tag }, { it.ckey }).mapValues { it.value.toSet() }
            .let { now ->
                val passed = PassedOver.all(context)
                (now.keys + cancelled.keys + passed.keys).associateWith { now[it].orEmpty() + cancelled[it].orEmpty() + passed[it].orEmpty() }
            }

        val teachers = photos.filter { it.key !in comics }
        val characters = Characters.of(context)
        val learned = ArrayList<String>()
        val waiting = ArrayList<TagCount>()
        // each tag is learned on its own, so many can be at the same time
        val learnedSoFar = java.util.concurrent.atomic.AtomicInteger()
        val before = state
        val started = System.nanoTime()
        val rules = spread(main) { tag ->
            val meaning = concepts.meaningOf(tag)
            val veto = concepts.vetoOf(tag)
            val strangers = concepts.strangersIn(tag)
            val isCharacter = tag in characters
            // somebody the model has never met, so what he looks like fits many others and only examples can tell
            val isUnique = isCharacter && !concepts.knowsCharacter(tag)
            val yes = teachers.count { tag in own[it.key].orEmpty() }
            when {
                yes >= TagRule.MIN_EXAMPLES -> {
                    val lessons = lessons(teachers, tag, meaning, own, refused[tag].orEmpty(), mean, gone, waitingFor[tag].orEmpty())
                    val study = studyTag(lessons, meaning != null, isStrict = meaning == null || isUnique)
                    val unseen = lessons.indices.associate { lessons[it].key to study.unseen[it] }
                    Rule(tag, meaning, study.rule, if (meaning != null && !isUnique) Int.MAX_VALUE else maxOf(20, yes * 3), unseen, study.doubt, study.belongs,
                        if (isCharacter) study.halfway else study.rule.threshold, veto, strangers, isCharacter)
                }
                meaning != null && !isUnique -> (if (isCharacter) TagRule.KNOWN_CHARACTER else 0f).let { from ->
                    Rule(tag, meaning, TagRule.known(), Int.MAX_VALUE, emptyMap(), TagRule.KNOWN_DOUBT, from, from, veto, strangers, isCharacter)
                }
                else -> null
            } to yes.also {
                // threads may get here in another order, the count only goes up
                synchronized(learnedSoFar) { state = State(Phase.TAGGING, learnedSoFar.incrementAndGet(), main.size, isLearning = true) }
            }
        }.also { all ->
            state = State(Phase.TAGGING, before.done, before.total)
            learningTime = System.nanoTime() - started
            all.forEachIndexed { i, (rule, yes) -> if (yes >= TagRule.MIN_EXAMPLES) learned.add(main[i]) else if (rule == null && yes > 0) waiting.add(TagCount(main[i], yes)) }
        }.mapNotNull { it.first }

        return Knowledge(vocabulary, photos, mean, rows, own, refused, main, rules, learned, waiting, concepts, characters)
    }

    /** Looks for tags that do not fit their photo and for those that seem to be missing. Changes nothing. */
    private fun check(context: Context, present: Set<String>, targets: Map<String, Subject>): TagCheck {
        val known = learn(context, present) ?: return TagCheck(emptyList(), 0)
        val settled = Extras.dao(context).confirmed().mapTo(HashSet()) { it.ckey to it.tag }
        val tags = known.rows.groupBy({ it.ckey }, { it.tag }).mapValues { it.value.toSet() }
        val chosen = known.photos.filter { it.key in targets && tags[it.key].orEmpty().any { tag -> tag !in FILE_TAGS } }
        val isOneEnough = context.config.oneCharacter
        val kin = Kin(known.characters, Extras.dao(context).recipes())
        val doubts = chosen.mapNotNull { photo ->
            val x = unpackFeatures(photo.packed, known.mean)
            val here = tags.getValue(photo.key)
            val wrong = ArrayList<Pair<Float, String>>()
            val missing = ArrayList<Pair<Float, String>>()
            val names = here.filter { it in known.characters }.associateWithTo(HashMap()) { 1f }
            known.rules.forEach { rule ->
                val score = rule.unseen[photo.key] ?: rule.rule.score(x, priorOf(photo, rule.meaning))
                if (rule.tag in here) {
                    if (score < rule.doubt && (photo.key to rule.tag) !in settled) wrong.add(rule.doubt - score to rule.tag)
                } else if (score > rule.belongs && rule.allows(photo) && isFree(photo.key, rule.tag, known.own, known.refused) && known.concepts.hasParts(rule.tag, photo.guesses, here::contains)) {
                    missing.add(score - rule.belongs to rule.tag)
                    if (rule.isCharacter) names[rule.tag] = rule.sureness(score)
                }
            }
            if (isOneEnough && targets.getValue(photo.key).files.size == 1) {
                val kept = mainCharacters(names, known.concepts.crowd(photo.guesses) >= 0.5f, kin::isSame)
                missing.removeAll { it.second in names && it.second !in kept }
            }
            if (wrong.isEmpty() && missing.isEmpty()) return@mapNotNull null
            wrong.sortByDescending { it.first }
            missing.sortByDescending { it.first }
            TagDoubt(targets.getValue(photo.key).path, wrong.map { it.second }, missing.take(MOST_MISSING).map { it.second })
        }
        // wrong tags do more harm than missing ones
        return TagCheck(doubts.sortedWith(compareByDescending<TagDoubt> { it.wrong.size }.thenByDescending { it.missing.size }), chosen.size)
    }

    /**
     * Gives tags to [targets] with what was learned from [everything]. When [isBold] the owner is going to look through these very photos,
     * and taking a wrong tag off is quicker for him than typing a missing one, so there are also some it is less sure of.
     */
    private fun tag(context: Context, everything: Map<String, Subject>, targets: Set<String>, isBold: Boolean, hasSecondChances: Boolean, open: () -> Eyes, plots: List<GuessScore> = emptyList()): Report {
        Extras.dao(context).closeLostChances()
        val started = System.nanoTime()
        val comics = comicKeys(context)
        val known = learn(context, everything.keys) ?: return Report(0, 0, emptyList(), emptyList(), emptyList())
        val dao = Extras.dao(context)
        val mean = known.mean
        val own = known.own
        val refused = known.refused
        val rules = known.rules
        val rows = known.rows
        val chosen = known.photos.filter { it.key in targets }
        val found = ArrayList<TagRow>()
        val scored = rules.map { ArrayList<Pair<Float, String>>() }
        val learnable = rules.mapTo(HashSet()) { it.tag }
        spread(chosen) { photo ->
            val x = unpackFeatures(photo.packed, mean)
            val sureOnes = ArrayList<Pair<Float, Int>>()
            val weak = ArrayList<Pair<Float, Int>>()
            rules.forEachIndexed { i, rule ->
                val score = rule.rule.score(x, priorOf(photo, rule.meaning))
                val isEnough = score > rule.from
                if ((isEnough || isBold && score > rule.boldFrom) && rule.allows(photo) && isFree(photo.key, rule.tag, own, refused) &&
                    known.concepts.hasParts(rule.tag, photo.guesses) { it in learnable || it in own[photo.key].orEmpty() }
                ) {
                    (if (isEnough) sureOnes else weak).add(score to i)
                }
            }
            photo.key to sureOnes + weak.sortedByDescending { (score, i) -> rules[i].sureness(score) }.take(MOST_WEAK)
        }.forEach { (key, all) -> all.forEach { (score, i) -> scored[i].add(score to key) } }
        val sure = ArrayList<GuessScore>()
        rules.forEachIndexed { i, rule ->
            scored[i].sortedByDescending { it.first }.take(rule.most).forEach { (score, key) ->
                found.add(TagRow(key, rule.tag, TAG_FROM_AGENT))
                sure.add(GuessScore(key, rule.tag, rule.sureness(score)))
            }
        }
        dropForbidden(found, rules, found)
        dropWithoutParts(found, known, emptyList())
        val inUse = rows.filter { it.source == TAG_FROM_AGENT && it.ckey !in targets }.mapTo(HashSet()) { it.tag }
        val parts = Concepts.partsInUse(known.vocabulary, dao.recipes(), dao.bannedTags().toSet())
        val plotOnly = context.config.comicTags
        val proposed = proposals(chosen, known.vocabulary, known.main.toSet(), own, refused, inUse, parts, isBold)
            // what is on single pages says little about a comic, but who is there does
            .filter { (it.ckey !in comics || it.tag in known.characters) && it.tag !in plotOnly }
        found.addAll(proposed)
        val numbers = known.vocabulary.associate { it.name to it.index }
        val guessesOf = chosen.associate { it.key to it.guesses }
        proposed.mapTo(sure) { GuessScore(it.ckey, it.tag, numbers[it.tag]?.let(guessesOf.getValue(it.ckey)::get) ?: 0f) }

        evenOutStories(dao, known, targets, rows.filter { it.source == TAG_FROM_AGENT && it.ckey !in targets }, found, sure)
        dropForbidden(found, rules, found)

        keepMain(context, known, everything, targets, null, found, sure, open)
        addCompanions(known.concepts, Companions(dao.recipes()), chosen, own, refused, found, sure)

        val chosenAt = System.nanoTime()
        // the plot has the last word about its own tags
        val there = found.mapTo(HashSet()) { it.ckey to it.tag }
        plots.filter { (it.ckey to it.tag) !in there && isFree(it.ckey, it.tag, own, refused) }.forEach {
            found.add(TagRow(it.ckey, it.tag, TAG_FROM_AGENT))
            sure.add(it)
        }
        // also a comic whose pages could not be looked at
        val seen = chosen.mapTo(HashSet()) { it.key } + plots.map { it.ckey }
        val asked = openChances(dao)
        dao.replaceAgentTags(seen, found, sure, leastPhotos, comics)
        // whatever the agent thinks now, what has been asked waits for its answer
        dao.giveSecondChance(asked)
        if (hasSecondChances) dao.giveSecondChance(secondChances(dao, known, targets, MOST_CHANCES - asked.size))
        // shown with the information about the AI, to see what takes long
        fun seconds(from: Long, to: Long) = ((to - from) / 1_000_000_000).toInt()
        context.config.tagTimes = listOf((learningTime / 1_000_000_000).toInt(), seconds(started, chosenAt) - (learningTime / 1_000_000_000).toInt(), seconds(chosenAt, System.nanoTime())).joinToString(" ")
        val held = dao.heldTags().mapTo(HashSet()) { it.ckey to it.tag }
        found.removeAll { (it.ckey to it.tag) in held }
        val counts = found.groupingBy { it.tag }.eachCount().map { TagCount(it.key, it.value) }.sortedByDescending { it.cnt }
        val taggedKeys = found.mapTo(HashSet()) { it.ckey }
        return Report(taggedKeys.size, found.size, counts, known.learned, known.waiting.sortedByDescending { it.cnt }, seen, taggedKeys)
    }

    /**
     * Photos of a story show the same people and things, so what is on most of them is probably on the rest as well: there a weaker
     * trace of it is enough. And what only one of them seems to show, without being sure, is rather a mistake. [given] are guesses
     * that stay as they are.
     */
    private fun evenOutStories(dao: ExtrasDao, known: Knowledge, targets: Set<String>, given: List<TagRow>, found: MutableList<TagRow>, sure: MutableList<GuessScore>) {
        val photos = known.photos.associateBy { it.key }
        val stories = dao.allStoryItems().groupBy { it.storyId }.values.map { story -> story.map { it.ckey }.distinct().filter(photos::containsKey) }.filter { it.size > 1 }
        if (stories.isEmpty()) return
        val keys = stories.flatten().toHashSet()
        val have = HashMap<String, HashSet<String>>()
        keys.forEach { have[it] = known.own[it].orEmpty().toHashSet() }
        (given + found).forEach { have[it.ckey]?.add(it.tag) }
        val seen = keys.associateWith { unpackFeatures(photos.getValue(it).packed, known.mean) }
        val words = known.vocabulary.associateBy { it.name }
        val rules = known.rules.associateBy { it.tag }
        val sureOf = sure.associate { (it.ckey to it.tag) to it.sure }
        val mine = found.mapTo(HashSet()) { it.ckey to it.tag }
        val more = ArrayList<GuessScore>()
        val less = HashSet<Pair<String, String>>()
        stories.forEach { story ->
            story.flatMapTo(HashSet()) { have.getValue(it) }.filter { it !in FILE_TAGS && !Concepts.isMadeByAi(it) }.forEach { tag ->
                val (with, without) = story.partition { tag in have.getValue(it) }
                if (story.size >= 3 && with.size == 1) {
                    val one = with[0] to tag
                    if (one in mine && (sureOf[one] ?: 1f) < ALONE) less.add(one)
                }
                val ease = if (with.size * 2 >= story.size) MOST_EASE else if (with.size * 3 >= story.size) MOST_EASE / 2 else return@forEach
                val rule = rules[tag]
                without.filter { it in targets && isFree(it, tag, known.own, known.refused) }.forEach { key ->
                    val photo = photos.getValue(key)
                    if (rule != null) {
                        val score = rule.rule.score(seen.getValue(key), priorOf(photo, rule.meaning))
                        if (score > rule.from - ease && rule.allows(photo) && known.concepts.hasParts(tag, photo.guesses, have.getValue(key)::contains)) more.add(GuessScore(key, tag, rule.sureness(score)))
                    } else {
                        val value = words[tag]?.let { photo.guesses[it.index] } ?: return@forEach
                        if (logit(value) > logit(0.5f) - ease) more.add(GuessScore(key, tag, value))
                    }
                }
            }
        }
        found.removeAll { (it.ckey to it.tag) in less }
        sure.removeAll { (it.ckey to it.tag) in less }
        val fresh = more.filter { (it.ckey to it.tag) !in mine }.distinctBy { it.ckey to it.tag }
        sure.addAll(fresh)
        fresh.mapTo(found) { TagRow(it.ckey, it.tag, TAG_FROM_AGENT) }
    }

    private fun openChances(dao: ExtrasDao): List<GuessScore> {
        val rows = dao.openChances()
        val sure = rows.map { it.ckey }.distinct().chunked(500).flatMap(dao::scoresOn).associate { (it.ckey to it.tag) to it.sure }
        return rows.map { GuessScore(it.ckey, it.tag, sure[it.ckey to it.tag] ?: 0.5f) }
    }

    /**
     * Some tags are refused by mistake. Once in a while a few of these photos are shown again: only where a rule that has not been
     * told about the refusal finds the tag more surely than on many photos that have it, and never twice. Characters are left out,
     * since a photo of somebody similar would come back again and again.
     */
    private fun secondChances(dao: ExtrasDao, known: Knowledge, targets: Set<String>, most: Int): List<GuessScore> {
        if (most <= 0) return emptyList()
        val given = dao.secondChances().mapTo(HashSet()) { it.ckey to it.tag }
        val photos = known.photos.filter { it.key in targets }.associateBy { it.key }
        return known.rules.filter { !it.isCharacter && it.unseen.isNotEmpty() && "*" !in known.refused[it.tag].orEmpty() }.flatMap { rule ->
            known.refused[rule.tag].orEmpty().mapNotNull { key ->
                val photo = photos[key]?.takeIf { (key to rule.tag) !in given && rule.tag !in known.own[key].orEmpty() && rule.allows(it) } ?: return@mapNotNull null
                val above = (rule.unseen[key] ?: return@mapNotNull null) - rule.belongs
                if (above < CLEARLY || !known.concepts.hasParts(rule.tag, photo.guesses, known.own[key].orEmpty()::contains)) return@mapNotNull null
                GuessScore(key, rule.tag, 1 / (1 + exp(-(above + logit(0.35f)))))
            }.sortedByDescending { it.sure }.take(MOST_CHANCES_OF_TAG)
        }.sortedByDescending { it.sure }.take(most)
    }

    /** How much each photo with one of [keys] looks like [tag], judged as if nothing was known about it. Learns the tag anew. */
    fun likeness(context: Context, tag: String, keys: Set<String>): Map<String, Float> {
        val known = learn(context, Extras.dao(context).lookedAt().toHashSet(), setOf(tag)) ?: return emptyMap()
        val rule = known.rules.firstOrNull() ?: return emptyMap()
        return known.photos.filter { it.key in keys }.associate { it.key to (rule.unseen[it.key] ?: rule.rule.score(unpackFeatures(it.packed, known.mean), priorOf(it, rule.meaning))) }
    }

    /** Photos that have, or have just got, a tag made of others get those others as well, also when they are hardly seen. */
    private fun addCompanions(
        concepts: Concepts, companions: Companions, chosen: List<Photo>, own: Map<String, Set<String>>, refused: Map<String, Set<String>>,
        found: MutableList<TagRow>, sure: MutableList<GuessScore>
    ) {
        val foundOn = found.groupBy({ it.ckey }, { it.tag })
        val sureOf = sure.associate { (it.ckey to it.tag) to it.sure }
        val meanings = HashMap<String, Meaning?>()
        chosen.forEach { photo ->
            val mine = own[photo.key].orEmpty()
            val here = (mine + foundOn[photo.key].orEmpty()).toHashSet()
            val certain = HashMap<String, Float>()
            here.filter(companions::isAny).forEach { tag ->
                val parts = companions.of(tag, here) { part -> meanings.getOrPut(part) { concepts.meaningOf(part) }?.invoke(photo.guesses) ?: 0f }
                val value = if (tag in mine) 1f else sureOf[photo.key to tag] ?: 0f
                parts.filter { it !in here && isFree(photo.key, it, own, refused) }.forEach { certain[it] = maxOf(certain[it] ?: 0f, value) }
            }
            certain.forEach { (part, value) ->
                found.add(TagRow(photo.key, part, TAG_FROM_AGENT))
                sure.add(GuessScore(photo.key, part, value))
            }
        }
    }

    /**
     * Looks through the whole gallery for a few chosen tags only. The owner goes through everything it finds, so it may be bolder
     * than usual. All other tags stay as they are.
     */
    private fun expand(context: Context, everything: Map<String, Subject>, tags: List<String>, open: () -> Eyes): Expansion {
        val dao = Extras.dao(context)
        // choosing a word from the library makes it an own one
        val main = dao.mainTags().toSet()
        tags.filter { it !in main }.forEach { dao.acceptTag(it, false) }
        dao.closeLostChances()
        val known = learn(context, everything.keys, tags.toSet()) ?: return Expansion(emptyList(), tags, !isStopped)
        val sure = ArrayList<GuessScore>()
        val looked = known.rules.mapTo(HashSet()) { it.tag }
        // guesses of the tags looked for are made anew
        val others = known.rows.filter { it.source != TAG_FROM_AGENT || it.tag !in looked }
        val given = others.groupBy({ it.ckey }, { it.tag }).mapValues { it.value.toSet() }
        val found = spread(known.rules) { rule ->
            known.photos.filter { rule.allows(it) && isFree(it.key, rule.tag, known.own, known.refused) }
                .filter { photo -> known.concepts.hasParts(rule.tag, photo.guesses) { it in looked || it in given[photo.key].orEmpty() } }
                .map { rule.rule.score(unpackFeatures(it.packed, known.mean), priorOf(it, rule.meaning)) to it.key }
                .filter { it.first > rule.boldFrom }
                .sortedByDescending { it.first }.take(rule.most)
                .map { (score, key) -> GuessScore(key, rule.tag, rule.sureness(score)) }
        }.flatten().onEach(sure::add).mapTo(ArrayList()) { TagRow(it.ckey, it.tag, TAG_FROM_AGENT) }
        evenOutStories(dao, known, everything.keys, others.filter { it.source == TAG_FROM_AGENT }, found, sure)
        dropForbidden(found, known.rules, found + known.rows)
        dropWithoutParts(found, known, others)
        val before = known.rows.filter { it.source == TAG_FROM_AGENT }.mapTo(HashSet()) { it.ckey to it.tag }
        val able = known.rules.map { it.tag }
        keepMain(context, known, everything, everything.keys, able.toSet(), found, sure, open)
        val asked = openChances(dao)
        dao.replaceAgentTagsOf(able, everything.keys, found, sure)
        dao.giveSecondChance(asked)
        val fresh = found.filter { (it.ckey to it.tag) !in before }.groupingBy { it.tag }.eachCount()
        return Expansion(able.map { TagCount(it, fresh[it] ?: 0) }.sortedByDescending { it.cnt }, tags - able.toSet(), !isStopped)
    }

    /**
     * Leaves only the character each photo is about, see [mainCharacters]. Also one that the owner has put there, or that the model
     * is sure of but nobody asked about, can turn out to be that one. When [only] some tags are looked for, the others stay as they are.
     */
    private fun keepMain(
        context: Context, known: Knowledge, everything: Map<String, Subject>, targets: Set<String>, only: Set<String>?,
        found: MutableList<TagRow>, sure: MutableList<GuessScore>, open: () -> Eyes
    ) {
        if (!context.config.oneCharacter) return PassedOver.replace(context, targets, only, emptyList())
        val dao = Extras.dao(context)
        val characters = known.characters
        val kin = Kin(characters, dao.recipes())
        val rules = known.rules.associateBy { it.tag }
        val names = known.vocabulary.filter { it.isCharacter && it.name.isNotEmpty() }.associateBy { it.index }
        val numbers = names.values.associate { it.name to it.index }
        val sureOf = sure.associate { (it.ckey to it.tag) to it.sure }
        // a comic is about many
        val here = found.filter { it.tag in characters && everything[it.ckey]?.files?.size == 1 }.groupBy({ it.ckey }, { it.tag })
        val others = if (only == null) emptyMap() else {
            val waiting = known.rows.filter { it.source == TAG_FROM_AGENT && it.tag !in only && it.ckey in here && it.tag in characters }.mapTo(HashSet()) { it.ckey to it.tag }
            waiting.map { it.first }.distinct().chunked(500).flatMap(dao::scoresOn).filter { (it.ckey to it.tag) in waiting }.groupBy { it.ckey }
        }
        // whom the model takes somebody unknown to it for
        val mistaken = here.values.flatten().distinct().filter { !known.concepts.knowsCharacter(it) }.associateWith { tag ->
            val examples = known.photos.filter { tag in known.own[it.key].orEmpty() }
            examples.flatMap { photo -> photo.guesses.filter { it.key in names && it.value >= 0.5f }.keys }.groupingBy { it }.eachCount()
                .filter { it.value >= 2 && it.value * 5 >= examples.size }.keys.mapTo(HashSet()) { names.getValue(it).name }
        }

        class Contest(val photo: Photo, val tags: List<String>, val sure: Map<String, Float>, val lost: Set<String>)

        val contests = known.photos.mapNotNull { photo ->
            val tags = here[photo.key] ?: return@mapNotNull null
            val all = HashMap<String, Float>()
            fun add(tag: String, value: Float) {
                all[tag] = maxOf(all[tag] ?: 0f, value)
            }
            tags.forEach { add(it, sureOf[photo.key to it] ?: 0f) }
            photo.guesses.forEach { (index, value) -> names[index]?.name?.takeIf { value >= 0.75f && photo.key !in known.refused[it].orEmpty() }?.let { add(it, value) } }
            others[photo.key].orEmpty().forEach { add(it.tag, it.sure) }
            val own = known.own[photo.key].orEmpty().filter { it in characters }
            own.forEach { add(it, 1f) }
            val lost = tags.flatMapTo(HashSet()) { mistaken[it].orEmpty() } - own.toSet()
            all.keys.removeAll(lost)
            if (lost.none(tags::contains) && mainCharacters(all, false, kin::isSame).size == all.size) null else Contest(photo, tags, all, lost)
        }
        val unclear = contests.filter { mainCharacters(it.sure, false, kin::isSame).size < it.sure.size }
        val middles = lookAtMiddles(context, unclear.associate { it.photo.key to everything.getValue(it.photo.key).files[0] }, open)
        val gone = HashSet<Pair<String, String>>()
        contests.forEach { contest ->
            val key = contest.photo.key
            val own = known.own[key].orEmpty()
            val middle = middles[key]?.takeIf { it.features.isNotEmpty() }?.let {
                Photo(key, it.features, known.concepts.withOwnTags(readGuesses(it.guesses), own, known.refused.filterValues { keys -> key in keys }.keys))
            }
            val x = middle?.let { unpackFeatures(it.packed, known.mean) }
            val visible = contest.sure.mapValues { (tag, whole) ->
                val rule = rules[tag]
                val inside = when {
                    middle == null || tag in own -> whole
                    rule != null && tag in contest.tags -> rule.sureness(rule.rule.score(x!!, priorOf(middle, rule.meaning)))
                    tag in numbers -> middle.guesses[numbers.getValue(tag)] ?: 0f
                    else -> whole
                }
                (whole + inside) / 2
            }
            val kept = mainCharacters(visible, known.concepts.crowd(contest.photo.guesses) >= 0.5f, kin::isSame)
            contest.tags.filter { it !in kept }.mapTo(gone) { key to it }
        }
        found.removeAll { (it.ckey to it.tag) in gone }
        sure.removeAll { (it.ckey to it.tag) in gone }
        PassedOver.replace(context, targets, only, gone.map { TagRow(it.first, it.second, TAG_FROM_AGENT) })
    }

    /** Each is looked at once. Those left out when it was stopped are judged by the whole photo. */
    private fun lookAtMiddles(context: Context, paths: Map<String, String>, open: () -> Eyes): Map<String, Middle> {
        val dao = Extras.dao(context)
        val result = paths.keys.chunked(500).flatMap(dao::middlesOf).associateByTo(HashMap()) { it.ckey }
        val left = paths.filter { it.key !in result && fileTagOf(it.value) == null }
        if (left.isEmpty() || isStopped) return result
        open().use { eyes ->
            var done = 0
            for ((key, path) in left) {
                if (isStopped) break
                state = State(Phase.LOOKING, done++, left.size)
                val sight = eyes.lookAtMiddle(path) ?: continue
                val middle = remember(key, listOf(sight)).let { Middle(key, it.features, it.guesses) }
                dao.putMiddles(listOf(middle))
                result[key] = middle
            }
        }
        state = State(Phase.TAGGING, state.done, state.total)
        return result
    }

    /** A tag that must not stand next to a learned one is given up where that one has just been found, or was before. */
    private fun dropForbidden(found: MutableList<TagRow>, rules: List<Rule>, given: List<TagRow>) {
        val strangers = rules.filter { it.strangers.isNotEmpty() }.associate { it.tag to it.strangers }
        if (strangers.isEmpty()) return
        val names = strangers.values.flatten().toSet()
        val there = given.filter { it.tag in names }.mapTo(HashSet()) { it.ckey to it.tag }
        found.removeAll { row -> strangers[row.tag].orEmpty().any { (row.ckey to it) in there } }
    }

    /** A tag made of others is given up where they are not, and then maybe those made of it. [given] are already on the photos. */
    private fun dropWithoutParts(found: MutableList<TagRow>, known: Knowledge, given: List<TagRow>) {
        val keys = found.mapTo(HashSet()) { it.ckey }
        val photos = known.photos.filter { it.key in keys }.associateBy { it.key }
        val before = given.filter { it.ckey in keys }.groupBy({ it.ckey }, { it.tag }).mapValues { it.value.toSet() }
        do {
            val now = found.groupBy({ it.ckey }, { it.tag }).mapValues { it.value.toSet() }
            val isLess = found.removeAll { row ->
                !known.concepts.hasParts(row.tag, photos.getValue(row.ckey).guesses) { part ->
                    part in now.getValue(row.ckey) || part in before[row.ckey].orEmpty() || part in known.own[row.ckey].orEmpty()
                }
            }
        } while (isLess)
    }

    private fun isFree(key: String, tag: String, own: Map<String, Set<String>>, refused: Map<String, Set<String>>) =
        !isOffLimits(tag) && tag !in own[key].orEmpty() && refused[tag].orEmpty().let { key !in it && "*" !in it }

    /** The strongest and most telling things in each photo, as long as they come up more than once or twice. */
    private fun proposals(
        photos: List<Photo>, vocabulary: List<KnownTag>, main: Set<String>, own: Map<String, Set<String>>, refused: Map<String, Set<String>>,
        inUse: Set<String>, parts: Set<String>, isBold: Boolean
    ): List<TagRow> {
        val all = photos.flatMap { photo ->
            val seen = photo.guesses.mapNotNull { (index, sure) -> vocabulary.getOrNull(index)?.let { it to sure } }
            // words the owner has made own tags of matter to him, also plain ones that are not proposed otherwise
            val used = seen.filter { (tag, sure) -> tag.name in parts && tag.name !in main && sure >= 0.5f }
            val others = seen
                .filter { (tag, sure) -> tag.canPropose && tag.name !in main && sure >= (if (tag.isCharacter) 0.75f else if (isBold) 0.35f else 0.5f) }
                // what has been decided must not take the place of new words
                .filter { (tag, _) -> isFree(photo.key, tag.name, own, refused) }
                .sortedByDescending { (tag, sure) -> sure * ln(1e7f / tag.count) }
                .take(if (isBold) BOLD_PROPOSALS else PROPOSALS)
            (used + others).distinctBy { it.first.name }
                .filter { isFree(photo.key, it.first.name, own, refused) }
                .map { TagRow(photo.key, it.first.name, TAG_FROM_AGENT) }
        }
        val counts = all.groupingBy { it.tag }.eachCount()
        val least = if (isBold || photos.size < 200) 1 else 3
        val kept = counts.filter { it.value >= least || it.key in inUse || it.key in parts }.entries.sortedByDescending { it.value }.take(MOST_PROPOSED).map { it.key }.toSet()
        return all.filter { it.tag in kept }
    }

    private fun lessons(
        photos: List<Photo>, tag: String, meaning: Meaning?, own: Map<String, Set<String>>, refused: Set<String>, mean: FloatArray,
        gone: Set<String>, waiting: Set<String>
    ): List<Example> {
        val random = Random(tag.hashCode())
        val (yes, rest) = photos.partition { tag in own[it.key].orEmpty() }
        val wrong = rest.filter { it.key in refused }
        // photos with other tags were looked through by the owner, untagged ones may simply be waiting for their turn
        val without = rest.filter { it.key !in refused && it.key in gone && it.key !in waiting }.shuffled(random).take(300)
        val unknown = rest.filter { it.key !in gone && it.key !in waiting && it.key !in refused && (meaning == null || meaning(it.guesses) < 0.35f) }
            .shuffled(random).take(300)
        val example = { photo: Photo, isYes: Boolean, weight: Float -> Example(unpackFeatures(photo.packed, mean), priorOf(photo, meaning), isYes, weight, photo.key) }
        return yes.shuffled(random).take(400).map { example(it, true, 1f) } + wrong.map { example(it, false, 3f) } +
            without.map { example(it, false, 1f) } + unknown.map { example(it, false, 0.3f) }
    }

    private fun priorOf(photo: Photo, meaning: Meaning?) = if (meaning == null) 0f else logit(meaning(photo.guesses))

    fun readGuesses(text: String): Map<Int, Float> = if (text.isEmpty()) emptyMap() else text.split(';').associate {
        val at = it.indexOf(':')
        it.substring(0, at).toInt() to it.substring(at + 1).toInt() / 100f
    }

    /** The summary of a result that was thrown away. */
    fun forgetResult() {
        if (!state.isBusy) state = State()
    }

    fun undo(context: Context) {
        Extras.dao(context).undoAgent()
        state = State()
    }


    private const val PAGES = 6

    // inside a story: about 11% sure is enough instead of 35% when half of its photos have the tag
    private const val MOST_EASE = 1.5f
    private const val ALONE = 0.5f

    // refused tags shown once more: a few at a time, so that going through them stays short
    private const val MOST_CHANCES = 8
    private const val MOST_CHANCES_OF_TAG = 2
    private const val CLEARLY = 0.6f
    private const val PAGE = 300
    private const val PROPOSALS = 10
    private const val BOLD_PROPOSALS = 15
    private const val MOST_WEAK = 12

    // about 20% sure instead of 35%
    private const val BOLDER = 0.75f
    private const val MOST_MISSING = 6
    private const val MOST_PROPOSED = 500
}
