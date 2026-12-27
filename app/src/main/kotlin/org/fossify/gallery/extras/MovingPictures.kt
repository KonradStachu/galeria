package org.fossify.gallery.extras

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import android.widget.ImageView
import com.bumptech.glide.gifdecoder.GifDecoder
import com.bumptech.glide.gifdecoder.GifHeaderParser
import com.bumptech.glide.gifdecoder.StandardGifDecoder
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPoolAdapter
import com.bumptech.glide.load.resource.gif.GifBitmapProvider
import org.fossify.commons.extensions.isGif
import com.github.penfeizhou.animation.webp.WebPDrawable
import org.fossify.commons.extensions.isVideoFast
import org.fossify.commons.extensions.isWebP
import org.fossify.commons.helpers.isOreoMr1Plus
import java.io.File
import java.nio.ByteBuffer

const val VIDEO_TAG = "video"
const val GIF_TAG = "gif"

/** Given by the app from the kind of file. They say nothing about what is in the picture, so the agent neither learns nor gives them. */
val FILE_TAGS = setOf(VIDEO_TAG, GIF_TAG)

fun fileTagOf(path: String) = if (path.isGif()) GIF_TAG else if (path.isVideoFast()) VIDEO_TAG else null

private const val FRAMES = 6
private const val LARGEST_GIF = 80_000_000L

/** A few pictures from all over a film or GIF, about [side] pixels large. Empty when it cannot be read. */
fun framesOf(path: String, side: Int): List<Bitmap> {
    val frames = try {
        if (path.isGif()) gifFrames(path, side) else videoFrames(path, side)
    } catch (_: Exception) {
        emptyList()
    } catch (_: OutOfMemoryError) {
        emptyList()
    }
    // black and white screens between scenes have nothing to look at
    return frames.filterNot(::isPlain).ifEmpty { frames.take(1) }
}

/** The middle of each of [FRAMES] equal parts. */
private fun moments(length: Long) = (0 until FRAMES).map { length * (2 * it + 1) / (2 * FRAMES) }.distinct()

private fun videoFrames(path: String, side: Int): List<Bitmap> {
    val film = MediaMetadataRetriever()
    try {
        film.setDataSource(path)
        fun number(key: Int) = film.extractMetadata(key)?.toLongOrNull() ?: 0
        val longer = maxOf(number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH), number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
        fun at(ms: Long, how: Int) = if (isOreoMr1Plus() && longer > side) {
            film.getScaledFrameAtTime(ms * 1000, how, side, side)
        } else {
            film.getFrameAtTime(ms * 1000, how)
        }
        return moments(number(MediaMetadataRetriever.METADATA_KEY_DURATION)).mapNotNull {
            at(it, MediaMetadataRetriever.OPTION_CLOSEST) ?: at(it, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
    } finally {
        film.release()
    }
}

private fun gifFrames(path: String, side: Int): List<Bitmap> {
    val file = File(path)
    if (file.length() > LARGEST_GIF) return emptyList()
    val bytes = file.readBytes()
    val header = GifHeaderParser().setData(bytes).parseHeader()
    if (header.numFrames <= 0 || header.status != GifDecoder.STATUS_OK) return emptyList()
    var sample = 1
    while (maxOf(header.width, header.height) / (sample * 2) >= side) sample *= 2
    val decoder = StandardGifDecoder(GifBitmapProvider(BitmapPoolAdapter()), header, ByteBuffer.wrap(bytes), sample)
    val wanted = moments(header.numFrames.toLong())
    val result = ArrayList<Bitmap>()
    // every frame is drawn over the one before, so none can be left out
    for (i in 0..wanted.last()) {
        decoder.advance()
        val frame = decoder.nextFrame ?: break
        if (i in wanted) result.add(frame) else frame.recycle()
    }
    decoder.clear()
    return result
}

private fun isPlain(picture: Bitmap): Boolean {
    var darkest = 255
    var brightest = 0
    for (y in 0 until 24) for (x in 0 until 24) {
        val color = picture.getPixel(picture.width * (2 * x + 1) / 48, picture.height * (2 * y + 1) / 48)
        val light = ((color shr 16 and 0xFF) * 3 + (color shr 8 and 0xFF) * 6 + (color and 0xFF)) / 10
        darkest = minOf(darkest, light)
        brightest = maxOf(brightest, light)
    }
    return brightest - darkest < 12
}

/**
 * A GIF or a moving WebP that plays by itself, null for everything else. Glide would enlarge every single frame to the size of
 * the screen, too much for the memory, and stay at the first one.
 */
fun movingPicture(path: String): Drawable? = try {
    when {
        path.isGif() -> pl.droidsonroids.gif.GifDrawable(path)
        path.isWebP() && isMovingWebp(path) -> WebPDrawable.fromFile(path)
        else -> null
    }
} catch (_: Exception) {
    null
} catch (_: LinkageError) {
    null
} catch (_: OutOfMemoryError) {
    null
}

fun canMove(path: String) = path.isGif() || path.isWebP()

private fun isMovingWebp(path: String): Boolean {
    val start = ByteArray(21)
    File(path).inputStream().use { if (it.read(start) < start.size) return false }
    return String(start, 12, 4, Charsets.US_ASCII) == "VP8X" && start[20].toInt() and 2 != 0
}

/** Lets go of the memory a GIF holds outside of Java. */
fun ImageView.dropMovingPicture() {
    val picture = drawable as? pl.droidsonroids.gif.GifDrawable ?: return
    setImageDrawable(null)
    picture.recycle()
}

/** Something seen in half of the frames is in the film, even if the other half shows something else. */
fun together(frames: List<Sight>): Sight {
    val half = (frames.size + 1) / 2
    return Sight(
        FloatArray(frames[0].features.size) { i -> frames.map { it.features[i] }.average().toFloat() },
        FloatArray(frames[0].scores.size) { i -> frames.map { it.scores[i] }.sortedDescending().take(half).average().toFloat() }
    )
}
