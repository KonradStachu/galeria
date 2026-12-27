package org.fossify.gallery.extras

import android.content.Context
import android.os.Environment
import org.fossify.commons.extensions.getParentPath
import org.fossify.gallery.extensions.updateDBMediaPath
import org.fossify.gallery.extras.FolderTree.isInside
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.exp
import kotlin.random.Random

/** Where a photo should go. [options] are the best folders, [folder] the chosen one or null. Photos of a story share [group]. */
class Match(val path: String, var folder: String?, val options: List<String>, val group: String?)

/** [right] of [checked] photos already lying in folders were put back into their own one, which shows how far to trust it. */
class Matching(
    val matches: List<Match>, val right: Int, val checked: Int,
    /** How many photos already in folders were checked, -1 when the photos were only looking for a folder. */
    val seen: Int = -1
) {
    val isCheck get() = seen >= 0
}

// ---- learning folders, without Android ----

class FolderLesson(val x: FloatArray, val folder: Int, val fit: FloatArray, val weight: Float = 1f)

/** Tells folders apart. Starts from the average photo of each and then learns what differs between similar ones. */
class FolderRule(private val w: Array<FloatArray>) {
    /** How likely each folder is. [fit] says how well the photo matches the tags of each folder, from 0 to 1. */
    fun judge(x: FloatArray, fit: FloatArray): FloatArray {
        val scores = FloatArray(w.size) { SHARP * dot(w[it], x) + TAGS * fit[it] }
        val most = scores.max()
        var sum = 0f
        for (i in scores.indices) {
            scores[i] = exp(scores[i] - most)
            sum += scores[i]
        }
        for (i in scores.indices) scores[i] /= sum
        return scores
    }

    companion object {
        private const val SHARP = 10f
        private const val TAGS = 3f
        private const val STEPS = 30

        fun learn(lessons: List<FolderLesson>, folders: Int): FolderRule {
            val size = lessons.first().x.size
            val start = centers(lessons, folders)
            val w = Array(folders) { start[it].copyOf() }
            val rule = FolderRule(w)
            // a folder with a thousand photos must not outweigh one with ten
            val total = FloatArray(folders)
            lessons.forEach { total[it.folder] += it.weight }
            val slope = Array(folders) { FloatArray(size) }
            repeat(STEPS) {
                slope.forEach { it.fill(0f) }
                for (lesson in lessons) {
                    val p = rule.judge(lesson.x, lesson.fit)
                    for (c in 0 until folders) {
                        val error = (p[c] - if (c == lesson.folder) 1f else 0f) * lesson.weight / total[lesson.folder]
                        if (error < 1e-4f && error > -1e-4f) continue
                        val row = slope[c]
                        for (i in 0 until size) row[i] += error * lesson.x[i]
                    }
                }
                for (c in 0 until folders) for (i in 0 until size) w[c][i] -= 0.5f * slope[c][i] + 0.05f * (w[c][i] - start[c][i])
            }
            return rule
        }

        fun centers(lessons: List<FolderLesson>, folders: Int): Array<FloatArray> {
            val result = Array(folders) { FloatArray(lessons.first().x.size) }
            lessons.forEach { lesson -> result[lesson.folder].let { row -> for (i in row.indices) row[i] += lesson.x[i] * lesson.weight } }
            result.forEach(::normalize)
            return result
        }
    }
}

/** The rule together with when to say "I don't know". */
class FolderJudge(lessons: List<FolderLesson>, folders: Int) {
    private val rule: FolderRule
    private val centers: Array<FloatArray>
    private val leastSure: Float
    private val leastAlike: Float
    var right = 0
        private set
    var checked = 0
        private set

    init {
        // every fourth photo of a folder is put aside and used as an exam
        val seen = IntArray(folders)
        val count = IntArray(folders)
        lessons.forEach { count[it.folder]++ }
        val (exam, school) = lessons.partition { seen[it.folder]++ % 4 == 3 && count[it.folder] >= 4 }
        val examRule = FolderRule.learn(school, folders)
        val examCenters = FolderRule.centers(school, folders)
        val results = exam.map { lesson ->
            val p = examRule.judge(lesson.x, lesson.fit)
            val best = p.indices.maxBy { p[it] }
            p[best] to (best == lesson.folder)
        }.sortedByDescending { it.first }
        checked = results.size
        right = results.count { it.second }
        var good = 0
        var least = 0.9f
        results.forEachIndexed { i, (sure, isRight) ->
            if (isRight) good++
            if (good >= 0.8f * (i + 1)) least = sure
        }
        leastSure = if (checked < 12) 0.5f else least.coerceIn(0.3f, 0.9f)
        // photos unlike anything in the folders belong to none of them, however sure the choice between them is
        val alike = exam.map { dot(examCenters[it.folder], it.x) }.sorted()
        leastAlike = if (alike.isEmpty()) 0f else {
            val usual = alike[alike.size / 2]
            if (alike.size < 12) usual * 0.5f else maxOf(alike[alike.size / 20], usual * 0.4f)
        }
        rule = FolderRule.learn(lessons, folders)
        centers = FolderRule.centers(lessons, folders)
    }

    fun judge(x: FloatArray, fit: FloatArray) = rule.judge(x, fit)

    fun isSure(p: FloatArray, best: Int, photos: List<FolderLesson>) =
        p[best] >= leastSure && photos.any { dot(centers[best], it.x) >= leastAlike || it.fit[best] >= 0.5f }
}

// ---- the gallery ----

/** Proposes folders for photos. Files are moved only by [move], after the owner agrees. */
object FolderMatcher {
    class TooFewFolders : Exception()

    private class Target(val path: String, val key: String)

    /**
     * With [isCheck] the photos are asked whether they lie in the right folder, and only those that seem not to come back.
     * Each is judged by a rule that has not seen it, otherwise every photo would look at home.
     */
    fun match(context: Context, only: List<String>, isCheck: Boolean, look: (Map<String, List<String>>) -> Unit, looked: () -> Unit): Matching {
        Folders.types(context)
        val dao = Extras.dao(context)
        val media = Extras.visibleMedia(context)
        val chosenFolders = only.filter { File(it).isDirectory }
        val photos = (only - chosenFolders.toSet()) +
            chosenFolders.flatMap { folder ->
                val inside = Extras.visibleMedia(context, folder, withVideos = isCheck).map { it.path }
                if (isCheck) inside else inside.filter { it.getParentPath().equals(folder, true) }
            }
        val sources = photos.map { it.getParentPath().lowercase() }.toSet()

        val rows = dao.allTags()
        val folderTags = rows.filter { it.ckey.startsWith(Folders.FOLDER_KEY) }
            .groupBy({ it.ckey.removePrefix(Folders.FOLDER_KEY).lowercase() }, { it.tag })
        val downloads = File(Environment.getExternalStorageDirectory(), Environment.DIRECTORY_DOWNLOADS).path
        val groups = media.groupBy({ it.parentPath }, { it.path })
        val folders = groups.filter { (path, inside) ->
            (isCheck || path.lowercase() !in sources) && !path.equals(downloads, true) && !path.contains("/Android/") &&
                Folders.effectiveKind(path, hasPhotos = true) == Folders.PHOTOS &&
                // loose photos next to subfolders are the ones still waiting to be sorted
                groups.keys.none { it != path && it.isInside(path) } &&
                (inside.size >= 3 || path.lowercase() in folderTags)
        }.keys.sorted()
        if (folders.size < 2) throw TooFewFolders()

        val keys = Extras.index(context, photos + folders.flatMap(groups::getValue))
        // those placed by the owner's own decision are not questioned
        val agreed = if (isCheck) dao.placed().toHashSet() else emptySet()
        val targets = photos.distinct().mapNotNull { path -> keys[path]?.takeIf { it !in agreed }?.let { Target(path, it) } }
        val targetKeys = targets.mapTo(HashSet()) { it.key }
        val known = dao.lookedAt().toHashSet()
        val placed = dao.placed().toHashSet()
        val samples = folders.map { folder ->
            val random = Random(folder.hashCode())
            val own = groups.getValue(folder).mapNotNull { path -> keys[path]?.let { it to path } }.filter { isCheck || it.first !in targetKeys }.shuffled(random)
            val seen = own.filter { it.first in placed } + own.filter { it.first in known && it.first !in placed }
            (seen.take(MOST_SEEN) + own.filter { it.first !in known && it.first !in placed }.take((ENOUGH - seen.size).coerceAtLeast(0))).distinctBy { it.first }
        }

        val toSee = LinkedHashMap<String, List<String>>()
        targets.forEach { toSee.putIfAbsent(it.key, listOf(it.path)) }
        // a bit of every folder in turn, so that stopping early leaves something from each
        for (i in 0 until MOST_SEEN) samples.forEach { list -> list.getOrNull(i)?.let { toSee.putIfAbsent(it.first, listOf(it.second)) } }
        look(toSee)
        looked()

        val looks = toSee.keys.chunked(500).flatMap(dao::looksFor).filter { it.features.isNotEmpty() }.associateBy { it.ckey }
        val inFolders = samples.map { list -> list.mapNotNull { looks[it.first] } }
        val usable = folders.indices.filter { inFolders[it].isNotEmpty() }
        if (usable.size < 2) throw TooFewFolders()

        val learned = usable.flatMap(inFolders::get)
        val mean = FloatArray(learned.first().features.size)
        learned.forEach { row -> unpackFeatures(row.features).forEachIndexed { i, x -> mean[i] += x / learned.size } }
        val concepts = Concepts(knownTags(context), dao.recipes())
        val tags = rows.groupBy({ it.ckey }, { it.tag }).mapValues { it.value.toSet() }
        // a folder also answers for the tags of the folders above it
        val wanted = usable.map { i -> folderTags.filterKeys { folders[i].lowercase().isInside(it) }.values.flatten().distinct().map { it to concepts.meaningOf(it) } }
        fun fit(look: Look): FloatArray {
            val guesses = Agent.readGuesses(look.guesses)
            val own = tags[look.ckey].orEmpty()
            return FloatArray(usable.size) { i ->
                wanted[i].map { (tag, meaning) -> if (tag in own) 1f else meaning?.invoke(guesses) ?: 0f }.ifEmpty { listOf(0f) }.average().toFloat()
            }
        }

        // photos that show something banned from a folder neither go there nor teach what it is like
        val bans = dao.folderBans().groupBy({ it.path.lowercase() }, { it.tag })
        val refused = dao.rejected().groupBy({ it.ckey }, { it.tag }).mapValues { it.value.toSet() }
        val bannedIn = HashMap<String, List<Pair<String, Meaning?>>>()
        fun isBanned(key: String, folder: String): Boolean {
            if (bans.isEmpty()) return false
            val here = bannedIn.getOrPut(folder) { Folders.bannedIn(folder, folderTags, bans).map { it to concepts.meaningOf(it) } }
            if (here.isEmpty()) return false
            val own = tags[key].orEmpty()
            val guesses = looks[key]?.let { Agent.readGuesses(it.guesses) }.orEmpty()
            return here.any { (tag, meaning) -> tag in own || (tag !in refused[key].orEmpty() && (meaning?.invoke(guesses) ?: 0f) >= SURELY_SEEN) }
        }

        fun lesson(look: Look, folder: Int) = FolderLesson(unpackFeatures(look.features, mean), folder, fit(look), if (look.ckey in placed) 2f else 1f)
        val everything = usable.flatMapIndexed { i, folder -> inFolders[folder].mapIndexed { at, seen -> Triple(seen.ckey, at % FOLDS, lesson(seen, i)) } }
        val lessons = everything.filterNot { isBanned(it.first, folders[usable[it.third.folder]]) }.ifEmpty { everything }
        val judges = if (isCheck) {
            (0 until FOLDS).map { fold -> FolderJudge(lessons.filter { it.second != fold }.map { it.third }, usable.size) }
        } else {
            listOf(FolderJudge(lessons.map { it.third }, usable.size))
        }
        val foldOf = if (isCheck) everything.associate { it.first to it.second } else emptyMap()
        fun judgeOf(target: Target) = judges[foldOf[target.key] ?: 0]

        // photos of one story go to one folder
        val stories = Folders.storyGroups(context)
        val owner = targets.map { it.path }.let { paths -> Folders.claim(paths, paths.toHashSet().let { here -> stories.map { it.within(here) } }) }
        // the surest first, those without a folder at the end
        val certain = HashMap<String, Float>()
        val matches = targets.groupBy { owner[it.path]?.let { story -> "s$story" } ?: it.path }.flatMap { (group, together) ->
            val asked = together.filter { it.key in looks }
            val seen = asked.map { lesson(looks.getValue(it.key), 0) }
            val name = group.takeIf { together.size > 1 }
            val isStranger = { folder: String -> together.any { isBanned(it.key, folder) } }
            val isOut = isCheck && together.any { isBanned(it.key, it.path.getParentPath()) }
            if (seen.isEmpty()) return@flatMap if (isCheck && !isOut) emptyList() else together.map { Match(it.path, null, emptyList(), name) }
            val judged = seen.mapIndexed { i, it -> judgeOf(asked[i]).judge(it.x, it.fit) }
            val p = FloatArray(usable.size) { i -> judged.map { it[i] }.average().toFloat() }
            val closed = BooleanArray(usable.size) { isStranger(folders[usable[it]]) }
            if (closed.any { it }) {
                val rest = p.indices.sumOf { if (closed[it]) 0.0 else p[it].toDouble() }.toFloat().coerceAtLeast(1e-9f)
                for (i in p.indices) p[i] = if (closed[i]) 0f else p[i] / rest
            }
            val order = p.indices.sortedByDescending { p[it] }
            val best = folders[usable[order[0]]].takeIf { !closed[order[0]] && judgeOf(asked[0]).isSure(p, order[0], seen) }
            if (best != null) together.forEach { certain[it.path] = p[order[0]] }
            val options = order.filter { !closed[it] }.take(OPTIONS).map { i -> folders[usable[i]] }
            if (!isCheck) return@flatMap together.map { Match(it.path, best, options, name) }
            val homes = together.map { it.path.getParentPath() }.distinct()
            val isAtHome = !isOut && (best == null || homes.any { home ->
                val at = usable.indexOfFirst { folders[it].equals(home, true) }
                // a folder with a handful of photos is not known well enough to send them away
                at != -1 && (at == order[0] || inFolders[usable[at]].size < FEWEST_KNOWN || p[order[0]] < 0.5f || p[at] > p[order[0]] / 3)
            })
            if (isAtHome) emptyList() else together.map { Match(it.path, best, options, name) }
        }.sortedByDescending { certain[it.path] ?: 0f }
        return Matching(matches, judges.sumOf { it.right }, judges.sumOf { it.checked }, if (isCheck) targets.count { it.key in looks } else -1).also { save(context, it) }
    }

    // ---- kept between screens and restarts ----

    private fun file(context: Context) = File(context.filesDir, "agent_folders.json")

    private fun movesFile(context: Context) = File(context.filesDir, "agent_moves.json")

    fun save(context: Context, matching: Matching) {
        val rows = JSONArray()
        matching.matches.forEach { rows.put(JSONObject().put("path", it.path).put("folder", it.folder).put("options", JSONArray(it.options)).put("group", it.group)) }
        file(context).writeText(JSONObject().put("right", matching.right).put("checked", matching.checked).put("seen", matching.seen).put("rows", rows).toString())
    }

    fun last(context: Context): Matching? {
        val json = file(context).takeIf { it.exists() }?.let { JSONObject(it.readText()) } ?: return null
        val rows = json.getJSONArray("rows")
        val matches = (0 until rows.length()).map(rows::getJSONObject).filter { File(it.getString("path")).exists() }.map { row ->
            val options = row.getJSONArray("options").let { list -> (0 until list.length()).map(list::getString) }
            Match(row.getString("path"), if (row.isNull("folder")) null else row.getString("folder"), options, if (row.isNull("group")) null else row.getString("group"))
        }
        return Matching(matches, json.getInt("right"), json.getInt("checked"), json.optInt("seen", -1))
    }

    /** The owner says these photos are where they should be, which is also a lesson. */
    fun keep(context: Context, matches: List<Match>) = Extras.dao(context).putPlaced(Extras.index(context, matches.map { it.path }).values.map(::Placed))

    fun canUndo(context: Context) = movesFile(context).exists()

    /** Moves the files and returns the matches that are done. Tags, hearts and stories follow the photo. */
    fun move(context: Context, matches: List<Match>): List<Match> {
        val moved = matches.mapNotNull { match ->
            val to = match.folder?.let { moveFile(File(match.path), File(it)) } ?: return@mapNotNull null
            match to to
        }
        if (moved.isEmpty()) return emptyList()
        settle(context, moved.map { it.first.path to it.second.path })
        Extras.dao(context).putPlaced(Extras.index(context, moved.map { it.second.path }).values.map(::Placed))
        movesFile(context).writeText(JSONArray().apply { moved.forEach { put(JSONArray().put(it.first.path).put(it.second.path)) } }.toString())
        return moved.map { it.first }
    }

    /** One photo moved by hand, which also shows where such photos belong. Returns its new place. */
    fun moveOne(context: Context, path: String, folder: String): String? {
        val to = moveFile(File(path), File(folder))?.path ?: return null
        settle(context, listOf(path to to))
        Extras.dao(context).putPlaced(Extras.index(context, listOf(to)).values.map(::Placed))
        return to
    }

    /** Puts the photos of the last move back. Returns how many. */
    fun undo(context: Context): Int {
        val rows = movesFile(context).takeIf { it.exists() }?.let { JSONArray(it.readText()) } ?: return 0
        val back = (0 until rows.length()).map(rows::getJSONArray).mapNotNull { row ->
            val now = File(row.getString(1))
            if (!now.exists()) return@mapNotNull null
            moveFile(now, File(row.getString(0)).parentFile!!, File(row.getString(0)).name)?.let { now.path to it.path }
        }
        settle(context, back)
        Extras.index(context, back.map { it.second }).values.forEach(Extras.dao(context)::removePlaced)
        movesFile(context).delete()
        return back.size
    }

    private fun settle(context: Context, moved: List<Pair<String, String>>) {
        moved.forEach { (old, new) -> context.updateDBMediaPath(old, new) }
        Extras.index(context, moved.map { it.second })
        moved.forEach { (old, _) -> Extras.dao(context).deleteKey(old) }
        android.media.MediaScannerConnection.scanFile(context.applicationContext, moved.flatMap { listOf(it.first, it.second) }.toTypedArray(), null, null)
    }

    private const val ENOUGH = 15
    private const val MOST_SEEN = 40
    private const val OPTIONS = 4
    private const val FOLDS = 4
    private const val FEWEST_KNOWN = 5
    private const val SURELY_SEEN = 0.5f
}

/** Nothing is ever written over: a taken name gets a number. The old file goes only when the new one is complete. */
fun moveFile(from: File, folder: File, name: String = from.name): File? {
    if (!from.exists() || (!folder.isDirectory && !folder.mkdirs())) return null
    var target = File(folder, name)
    var number = 1
    while (target.exists()) target = File(folder, "${File(name).nameWithoutExtension}_${number++}.${from.extension}".removeSuffix("."))
    val size = from.length()
    val time = from.lastModified()
    val isMoved = from.renameTo(target) || try {
        from.copyTo(target)
        target.setLastModified(time)
        target.length() == size && from.delete()
    } catch (_: Exception) {
        false
    }
    return target.takeIf { isMoved }
}
