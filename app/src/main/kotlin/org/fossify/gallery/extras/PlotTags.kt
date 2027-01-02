package org.fossify.gallery.extras

import android.content.Context
import org.fossify.gallery.extensions.config
import java.io.File
import kotlin.math.exp

/**
 * Tags that say what a comic is about. The model reads a comic only once and writes its plot down. Questions about tags are then asked
 * about that text, which is much quicker, so a new tag does not mean reading everything again.
 */
object PlotTags {
    /** Known from the start, the owner can add others and ban these. */
    val LIBRARY = listOf(
        "betrayal", "revenge", "romance", "friendship", "family drama", "war", "time travel", "mind control", "transformation", "kidnapping", "rescue", "imprisonment", "escape",
        "murder", "death of a character", "monster hunting", "survival", "slavery", "politics", "mystery", "horror story", "comedy", "tragedy", "redemption", "training",
        "tournament", "school life", "everyday life", "quest", "treasure hunt", "heist", "assassination", "amnesia", "parallel world", "reincarnation", "secret identity",
        "forbidden love", "jealousy", "curse", "possession", "experiment", "invasion", "rebellion", "crime", "investigation", "apocalypse", "space travel", "adventure"
    )

    val KNOWN = LIBRARY.toHashSet()

    const val PAGES = 10

    // found on real comics: below it there are more mistakes than right guesses
    const val ENOUGH = 1f

    const val QUESTION = "These are pages from one comic, in reading order, with some pages left out. Tell its story in 6 to 8 sentences: who the main characters are " +
        "and what they look like, what each of them wants, what happens to them, and how it ends. Use only what you can see or read on the pages. " +
        "If you are not sure who somebody is, describe them instead of guessing a name."

    fun textOf(plot: String) = "This is the story of a comic:\n$plot"

    fun questionAbout(tag: String) = "Is \"$tag\" an important part of this story? Answer yes or no."

    /** The owner's comic tags and the known ones, without those banned. */
    fun words(context: Context): List<String> {
        val banned = Extras.dao(context).bannedTags().toSet()
        return (context.config.comicTags + LIBRARY.filter { it !in context.config.wordTags }).filter { it !in banned && it !in FILE_TAGS && !isOffLimits(it) }.sorted()
    }

    /** Nobody should look for a betrayal on a single photo. Unless the owner has put it on one himself and has not said where it belongs. */
    fun onlyForComics(context: Context, onPhotos: Set<String>) = LIBRARY.filterTo(HashSet()) { it !in onPhotos && it !in context.config.wordTags } + context.config.comicTags

    /** How sure is enough for one tag: higher when its guesses were often refused, lower when also unsure ones were right. */
    fun enoughFor(right: List<Float>, wrong: List<Float>): Float {
        var line = ENOUGH
        if (right.isEmpty() && wrong.isEmpty()) return line
        // the usual line counts as much as a few decisions
        repeat(60) {
            var slope = PULL * (line - ENOUGH)
            right.forEach { slope += 1 / (1 + exp(STEEP * (it - line))) * STEEP }
            wrong.forEach { slope -= 1 / (1 + exp(-STEEP * (it - line))) * STEEP }
            line -= 0.05f * slope.coerceIn(-4f, 4f)
        }
        return line.coerceIn(ENOUGH - 1.5f, ENOUGH + 3f)
    }

    private const val PULL = 3f
    private const val STEEP = 2f

    /**
     * Reads those of [comics] (by key) that were not read yet, and asks about tags nobody has asked about. Each comic is saved at once, so
     * stopping loses at most the one being read. One the model has refused to describe is asked about again only when chosen alone, since
     * the answer would take minutes and most likely be the same.
     */
    fun read(context: Context, comics: Map<String, Comic>, open: () -> PlotReader, isStopped: () -> Boolean, progress: (done: Int, total: Int, secondsLeft: Long) -> Unit): Unread {
        val dao = Extras.dao(context)
        val words = words(context)
        val plots = comics.keys.chunked(500).flatMap(dao::plotsOf).filterNot { isRefusal(it.text) }.associateByTo(HashMap()) { it.ckey }
        val asked = comics.keys.chunked(500).flatMap(dao::plotOdds).groupBy { it.ckey }.mapValues { entry -> entry.value.mapTo(HashSet()) { it.tag } }
        val refused = if (comics.size > 1) comics.keys.filterTo(LinkedHashSet()) { it !in plots && it in context.config.refusedComics } else LinkedHashSet()
        fun unread(failed: Int) = Unread(failed, refused.map { comics.getValue(it).name })
        val left = comics.filterKeys { it !in refused && (it !in plots || words.any { word -> word !in asked[it].orEmpty() }) }
        if (left.isEmpty() || isStopped()) return unread(0)
        // those already read take seconds
        val unread = left.keys.count { it !in plots }
        var failed = 0
        open().use { reader ->
            val watcher = kotlin.concurrent.thread(name = "agent-stop", isDaemon = true) {
                try {
                    while (!isStopped()) Thread.sleep(300)
                    reader.stop()
                } catch (_: InterruptedException) {
                    // the work has ended before
                }
            }
            try {
                var done = 0
                var spent = 0L
                left.entries.sortedBy { it.key !in plots }.forEachIndexed { at, (key, comic) ->
                    if (isStopped()) return@forEachIndexed
                    val started = System.nanoTime()
                    val usual = if (done > 0) spent / done else context.config.plotSeconds.toLong()
                    fun tell(part: Float) {
                        val now = (System.nanoTime() - started) / 1_000_000_000
                        // the first one says how long the others will take
                        val one = if (usual > 0) usual else if (part > 0.1f) (now / part).toLong() else 0L
                        progress(at, left.size, if (one == 0L) -1 else (one * (unread - done) - now).coerceAtLeast(0))
                    }
                    val isNew = key !in plots
                    if (isNew) {
                        tell(0f)
                        val text = reader.read(PageView.of(comic.pages, PAGES), QUESTION, ::tell)
                        if (text == null) {
                            if (!isStopped()) failed++
                            return@forEachIndexed
                        }
                        if (isRefusal(text)) {
                            refused.add(key)
                            context.config.refusedComics += key
                            return@forEachIndexed
                        }
                        context.config.refusedComics -= key
                        plots[key] = Plot(key, text).also(dao::putPlot)
                    }
                    val fresh = words.filter { it !in asked[key].orEmpty() }
                    val odds = reader.judge(textOf(plots.getValue(key).text), fresh.map(::questionAbout)) ?: return@forEachIndexed
                    dao.putPlotOdds(fresh.mapIndexed { i, tag -> PlotOdds(key, tag, odds[i]) })
                    if (isNew) {
                        spent += (System.nanoTime() - started) / 1_000_000_000
                        done++
                        context.config.plotSeconds = (spent / done).toInt().coerceAtLeast(1)
                    }
                }
            } finally {
                // it must not touch a reader that is closed
                watcher.interrupt()
                watcher.join()
            }
        }
        return unread(failed)
    }

    /** [refused] are names of comics that the model did not want to describe. */
    class Unread(val failed: Int, val refused: List<String>)

    private val REFUSAL = Regex(
        "^\\W*(i('m| am) sorry|sorry\\b|i apologi[sz]e|as an ai\\b|i('m| am) (unable|not able) to|i (can't|cannot|can not|won't|will not) " +
            "(help|assist|provide|describe|summari[sz]e|create|generate|write|fulfil|comply|process|continue|engage|analy[sz]e|discuss|share|offer|produce|view))"
    )

    /** "I can't help with that" is no plot, and tags would be made up from it. */
    fun isRefusal(text: String) = REFUSAL.containsMatchIn(text.trim().lowercase().replace('\u2019', '\''))

    /** Tags for comics with [keys], with what the owner has decided about earlier ones taken into account. */
    fun found(context: Context, keys: Set<String>): List<GuessScore> {
        val dao = Extras.dao(context)
        val words = words(context).toSet()
        val own = dao.allTags().filter { it.source == TAG_FROM_USER }.mapTo(HashSet()) { it.ckey to it.tag }
        val refused = dao.rejected().mapTo(HashSet()) { it.ckey to it.tag }
        return dao.allPlotOdds().filter { it.tag in words }.groupBy { it.tag }.flatMap { (_, all) ->
            val line = enoughFor(all.filter { (it.ckey to it.tag) in own }.map { it.odds }, all.filter { (it.ckey to it.tag) in refused }.map { it.odds })
            all.filter { it.ckey in keys && it.odds >= line && (it.ckey to it.tag) !in own && (it.ckey to it.tag) !in refused }
                .map { GuessScore(it.ckey, it.tag, 1 / (1 + exp(-(it.odds - line + logit(0.5f))))) }
        }
    }
}

/** The two files of the model for comics. They are too large for the app, so the owner downloads them with a browser and the app finds them. */
object PlotModel {
    class Part(val name: String, val size: Long, val sha256: String) {
        val address get() = "https://huggingface.co/unsloth/Qwen3.5-4B-GGUF/resolve/e87f176479d0855a907a41277aca2f8ee7a09523/$name?download=true"
    }

    val WORDS = Part("Qwen3.5-4B-Q4_0.gguf", 2_583_221_408, "298fcb5fe7a77ccc79745ae24751560c5ac56874caff4bb39b1f2055bd72b8bb")
    val EYES = Part("mmproj-F16.gguf", 672_423_616, "cd88edcf8d031894960bb0c9c5b9b7e1fea6ebee02b9f7ce925a00d12891f864")
    val parts = listOf(WORDS, EYES)

    /** With less the system would close the app in the middle of the work. */
    const val LEAST_MEMORY = 7_000_000_000L

    private fun places(context: Context) = listOf(
        android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOCUMENTS),
        AutoBackup.folder(context)
    ).distinct()

    /** Whole files only: one still being downloaded has another size. The name may differ, browsers add numbers to it. */
    fun find(context: Context, part: Part): File? {
        val known = File(context.config.plotModel(part.name).substringBefore('|'))
        if (known.length() == part.size) return known
        return places(context).asSequence().flatMap { it.walkTopDown().maxDepth(3).asSequence() }.firstOrNull { it.isFile && it.length() == part.size && it.name.contains(".gguf") }
    }

    private fun mark(file: File) = "${file.path}|${file.lastModified()}"

    fun isChecked(context: Context, part: Part, file: File) = context.config.plotModel(part.name) == mark(file)

    /** Compares the content, once for each file. What runs the model trusts what is in it. */
    fun check(context: Context, part: Part, file: File): Boolean {
        if (isChecked(context, part, file)) return true
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) digest.update(buffer, 0, input.read(buffer).takeIf { it >= 0 } ?: break)
        }
        val isRight = digest.digest().joinToString("") { "%02x".format(it) } == part.sha256
        if (isRight) context.config.setPlotModel(part.name, mark(file))
        return isRight
    }

    /** Found among downloads, where they are easily deleted with everything else. */
    fun isInDownloads(context: Context): Boolean {
        val downloads = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).path
        return parts.any { part -> find(context, part)?.path?.startsWith("$downloads/") == true }
    }

    /** To the folder of backups. The content stays the same, so it is not checked again. False when some file is still where it was. */
    fun move(context: Context): Boolean {
        val folder = AutoBackup.folder(context)
        if (!folder.isDirectory && !folder.mkdirs()) return false
        return parts.all { part ->
            val old = find(context, part) ?: return@all false
            val new = File(folder, part.name)
            if (old.parentFile == folder) return@all true
            val wasChecked = isChecked(context, part, old)
            // within one storage this only changes the address, without copying gigabytes
            val isMoved = !new.exists() && old.renameTo(new)
            if (isMoved && wasChecked) context.config.setPlotModel(part.name, mark(new))
            isMoved
        }
    }

    /** Both files, already checked. */
    fun ready(context: Context): Pair<File, File>? {
        val (words, eyes) = parts.map { part -> find(context, part)?.takeIf { isChecked(context, part, it) } ?: return null }
        return words to eyes
    }
}
