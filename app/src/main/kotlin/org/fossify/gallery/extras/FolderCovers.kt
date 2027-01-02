package org.fossify.gallery.extras

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.exifinterface.media.ExifInterface
import com.bumptech.glide.Glide
import com.google.gson.Gson
import org.fossify.commons.extensions.getParentPath
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.helpers.FAVORITES
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.getSortedDirectories
import org.fossify.gallery.extensions.mediaDB
import org.fossify.gallery.extras.FolderTree.isInside
import org.fossify.gallery.helpers.RECYCLE_BIN
import org.fossify.gallery.models.AlbumCover
import org.fossify.gallery.models.Directory
import java.io.File
import java.util.concurrent.TimeUnit

/** How the cover of a folder is chosen. It is kept where a photo chosen as the cover has always been, see [AlbumCover.tmb]. */
class CoverChoice(val mode: Mode, val paths: List<String> = emptyList()) {
    enum class Mode { ONE, SEVERAL, RANDOM, LIKED, BEST, PHOTO }

    fun write() = if (mode == Mode.PHOTO) paths.single() else (listOf(PREFIX + mode.name) + paths).joinToString("\n")

    companion object {
        private const val PREFIX = "mode:"
        const val MOST = 4

        fun isMode(saved: String) = saved.startsWith(PREFIX)

        fun read(saved: String): CoverChoice {
            if (!isMode(saved)) return CoverChoice(Mode.PHOTO, listOf(saved))
            val lines = saved.removePrefix(PREFIX).split('\n')
            return CoverChoice(Mode.entries.firstOrNull { it.name == lines[0] } ?: Mode.RANDOM, lines.drop(1))
        }
    }
}

/**
 * Covers of folders that are not simply one of their photos. They are worked out ahead by [prepare], away from the main thread,
 * and only looked up when a tile is drawn. Comics always show their first page.
 */
object FolderCovers {
    private const val BEST_CHANCE = 3

    private const val LASTS = 60 * 60 * 1000L
    private const val SIDE = 720
    private const val COMIC_TAG = "comic"

    @Volatile
    private var shown = emptyMap<String, String>()

    /** Changes whenever some cover does. */
    @Volatile
    var version = 0
        private set

    private val picks = HashMap<String, String>()
    private var before = emptyMap<String, String>()
    private var pickedAt = 0L

    fun of(folder: Directory) = shown[folder.path.lowercase()] ?: folder.tmb

    fun choiceOf(context: Context, folder: String) = context.config.parseAlbumCovers().firstOrNull { it.path.equals(folder, true) }?.let { CoverChoice.read(it.tmb) }

    fun choose(context: Context, folder: String, choice: CoverChoice?) {
        val covers = context.config.parseAlbumCovers().filterNot { it.path.equals(folder, true) } + listOfNotNull(choice?.let { AlbumCover(folder, it.write()) })
        context.config.albumCovers = Gson().toJson(covers)
        synchronized(this) { picks.remove(folder.lowercase()) }
    }

    /** Random covers are drawn again, others than now wherever there is a choice. */
    @Synchronized
    fun renew(now: Long = System.currentTimeMillis()) {
        before = before + picks
        picks.clear()
        pickedAt = now
    }

    /** Coming back to the gallery after a while is like opening it. */
    fun renewOld(now: Long = System.currentTimeMillis()) {
        if (now - pickedAt > LASTS || now < pickedAt) renew(now)
    }

    /** A renamed folder keeps its cover, and so do those that show it. */
    fun renamed(context: Context, old: String, new: String) {
        fun moved(path: String) = if (path.isInside(old)) new + path.drop(old.length) else path
        val covers = context.config.parseAlbumCovers()
        val changed = covers.map { cover -> AlbumCover(moved(cover.path), CoverChoice.read(cover.tmb).let { CoverChoice(it.mode, it.paths.map(::moved)) }.write()) }
        if (changed != covers) context.config.albumCovers = Gson().toJson(changed)
    }

    /** Sets and comics anywhere inside [folder], without locked ones: their photos must not show up on the outside. */
    fun setsIn(context: Context, folder: String, dirs: List<Directory>): List<Directory> {
        if (isFavoritesOrBest(folder) || folder == RECYCLE_BIN) return emptyList()
        val inside = dirs.filter { it.path.isInside(folder) && !it.path.equals(folder, true) && it.tmb.isNotEmpty() && !isLocked(context, it.path, folder) }
        return if (inside.size < 2) inside else context.getSortedDirectories(ArrayList(inside.map { it.copy() }))
    }

    private fun isLocked(context: Context, path: String, below: String) = generateSequence(path) { it.getParentPath() }
        .takeWhile { it.length > below.length }.any(context.config::isFolderProtected)

    /** [dirs] are all folders with photos that may be seen now. */
    @Synchronized
    fun prepare(context: Context, dirs: List<Directory>) {
        val types = Folders.types(context)
        val choices = context.config.parseAlbumCovers().filter { CoverChoice.isMode(it.tmb) && Folders.kindOf(it.path, types) != Folders.COMIC }
            .associate { it.path.lowercase() to CoverChoice.read(it.tmb) }
        val sets = HashMap<String, List<Directory>>()
        fun setsOf(path: String) = sets.getOrPut(path.lowercase()) { setsIn(context, path, dirs) }

        // photos with a heart, only from folders that may be seen
        val liked by lazy {
            val visible = dirs.mapTo(HashSet()) { it.path.lowercase() }
            context.mediaDB.getFavorites().filter { (it.isImage() || it.isGIF()) && it.parentPath.lowercase() in visible && File(it.path).exists() }
                .filter { context.config.shouldShowHidden || !it.name.startsWith('.') }
                .let { photos ->
                    // a page full of small pictures and text says little on a tile
                    val tags = Extras.tagsOf(context, photos.map { it.path })
                    photos.filter { photo -> tags[photo.path].orEmpty().none { it.tag.equals(COMIC_TAG, true) } }
                }
        }

        val onFire by lazy { bestPaths(context).toHashSet() }

        fun likedPhoto(folder: String, isBest: Boolean = false) = liked.filter { (!isBest || it.path in onFire) && it.parentPath.isInside(folder) && !isLocked(context, it.parentPath, folder) }
            // three tickets in the draw for each of the best
            .flatMap { photo -> List(if (!isBest && photo.path in onFire) BEST_CHANCE else 1) { photo.path } }
            .takeIf { it.isNotEmpty() }?.let { pick(folder, it) }

        // what a set or comic shows on its own tile
        fun coverOf(set: Directory): String {
            val cover = when (choices[set.path.lowercase()]?.mode) {
                CoverChoice.Mode.RANDOM -> if (setsOf(set.path).isEmpty()) randomPhoto(context, set.path) else null
                CoverChoice.Mode.LIKED -> likedPhoto(set.path)
                CoverChoice.Mode.BEST -> likedPhoto(set.path, isBest = true)
                else -> null
            }
            return cover ?: set.tmb
        }

        val used = HashSet<String>()
        val result = HashMap<String, String>()
        choices.forEach { (path, choice) ->
            val inside = setsOf(path)
            val cover = when (choice.mode) {
                CoverChoice.Mode.RANDOM -> if (inside.isEmpty()) randomPhoto(context, dirs.firstOrNull { it.path.equals(path, true) }?.path ?: path) else {
                    val all = inside + dirs.filter { it.path.equals(path, true) && it.tmb.isNotEmpty() }
                    val pick = pick(path, all.map { it.path })
                    all.first { it.path == pick }.let { if (it.path.equals(path, true)) it.tmb else coverOf(it) }
                }
                CoverChoice.Mode.ONE -> inside.firstOrNull { it.path.equals(choice.paths.firstOrNull(), true) }?.let(::coverOf)
                CoverChoice.Mode.SEVERAL -> {
                    val chosen = choice.paths.mapNotNull { one -> inside.firstOrNull { it.path.equals(one, true) } }.ifEmpty { inside }.take(CoverChoice.MOST).map(::coverOf)
                    if (chosen.size < 2) chosen.firstOrNull() else together(context, chosen)?.also(used::add)
                }
                // until something gets a heart, the usual cover stays
                CoverChoice.Mode.LIKED -> likedPhoto(path)
                CoverChoice.Mode.BEST -> likedPhoto(path, isBest = true)
                CoverChoice.Mode.PHOTO -> null
            }
            if (cover != null) result[path] = cover
        }
        // the others may still be on the screen
        folder(context).listFiles()?.filter { it.path !in used && System.currentTimeMillis() - it.lastModified() > 24 * LASTS }?.forEach { it.delete() }
        if (result != shown) {
            shown = result
            version++
        }
    }

    private fun pick(folder: String, from: List<String>): String {
        picks[folder.lowercase()]?.takeIf { it in from }?.let { return it }
        return from.filter { it != before[folder.lowercase()] }.ifEmpty { from }.random().also { picks[folder.lowercase()] = it }
    }

    private fun randomPhoto(context: Context, folder: String): String? {
        val id = folder.lowercase()
        picks[id]?.takeIf { File(it).exists() }?.let { return it }
        val config = context.config
        val photos = if (folder == FAVORITES) context.mediaDB.getFavorites().filter { !config.isFolderProtected(it.path.getParentPath()) } else if (folder == BEST) Extras.visibleMedia(context, BEST) else context.mediaDB.getMediaFromPath(folder)
        val showHidden = config.shouldShowHidden
        val paths = photos.filter { (it.isImage() || it.isGIF()) && (showHidden || !it.name.startsWith('.')) }.map { it.path }.shuffled()
        return (paths.filter { it != before[id] } + paths).firstOrNull { File(it).exists() }?.also { picks[id] = it }
    }

    // ---- a few covers next to each other ----

    private fun folder(context: Context) = File(context.cacheDir, "folder_covers")

    /** Where each of 2, 3 or 4 covers goes, in parts of the whole. */
    fun places(count: Int): List<RectF> = when (count) {
        2 -> listOf(RectF(0f, 0f, 0.5f, 1f), RectF(0.5f, 0f, 1f, 1f))
        3 -> listOf(RectF(0f, 0f, 0.5f, 1f), RectF(0.5f, 0f, 1f, 0.5f), RectF(0.5f, 0.5f, 1f, 1f))
        else -> listOf(RectF(0f, 0f, 0.5f, 0.5f), RectF(0.5f, 0f, 1f, 0.5f), RectF(0f, 0.5f, 0.5f, 1f), RectF(0.5f, 0.5f, 1f, 1f))
    }

    /** One picture made of [covers], drawn only once. */
    private fun together(context: Context, covers: List<String>): String? {
        val between = context.getProperBackgroundColor()
        val name = Integer.toHexString(covers.map { it to File(it).lastModified() }.hashCode()) + Integer.toHexString(between)
        val file = File(folder(context), "$name.jpg")
        if (file.exists()) return file.path
        val pictures = covers.mapNotNull { open(context, it) }
        if (pictures.isEmpty()) return null
        val whole = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(whole)
        canvas.drawColor(between)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val gap = SIDE / 120f
        val places = if (pictures.size == 1) listOf(RectF(0f, 0f, 1f, 1f)) else places(pictures.size)
        pictures.zip(places).forEach { (picture, part) ->
            val place = RectF(
                part.left * SIDE + if (part.left > 0) gap else 0f, part.top * SIDE + if (part.top > 0) gap else 0f,
                part.right * SIDE - if (part.right < 1) gap else 0f, part.bottom * SIDE - if (part.bottom < 1) gap else 0f
            )
            val scale = maxOf(place.width() / picture.width, place.height() / picture.height)
            canvas.save()
            canvas.clipRect(place)
            canvas.drawBitmap(picture, Matrix().apply {
                postScale(scale, scale)
                // of a tall picture the upper part says more
                postTranslate(place.left + (place.width() - picture.width * scale) / 2, place.top + (place.height() - picture.height * scale) * 0.3f)
            }, paint)
            canvas.restore()
            picture.recycle()
        }
        file.parentFile!!.mkdirs()
        val unfinished = File(file.path + ".tmp")
        unfinished.outputStream().use { whole.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        whole.recycle()
        return file.path.takeIf { unfinished.renameTo(file) }
    }

    private fun open(context: Context, path: String): Bitmap? = try {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (minOf(options.outWidth, options.outHeight) / (options.inSampleSize * 2) >= SIDE / 2) options.inSampleSize *= 2
        val picture = if (options.outWidth > 0) BitmapFactory.decodeFile(path, options) else null
        val turn = if (picture == null) 0 else ExifInterface(path).rotationDegrees
        when {
            // films and rarer formats
            picture == null -> Glide.with(context.applicationContext).asBitmap().load(path).submit(SIDE, SIDE).get(5, TimeUnit.SECONDS).let { it.copy(Bitmap.Config.ARGB_8888, false) }
            turn == 0 -> picture
            else -> Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
        }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
}
