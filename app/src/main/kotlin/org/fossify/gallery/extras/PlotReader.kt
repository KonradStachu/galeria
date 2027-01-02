package org.fossify.gallery.extras

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import androidx.core.graphics.scale
import org.fossify.commons.extensions.isVideoFast
import java.io.File
import kotlin.math.roundToInt

/** Reads a whole comic and answers questions about it. Unlike [Eyes] it understands what happens between the pages. */
interface PlotReader : AutoCloseable {
    /** What it writes about [pages] when asked [question]. Null when it could not, or was stopped. */
    fun read(pages: List<PageView>, question: String, progress: (Float) -> Unit): String?

    /** For each of [questions] about [text], how much likelier a yes is than a no, 0 for both the same. Null when stopped. */
    fun judge(text: String, questions: List<String>): FloatArray?

    /** What to call a comic with this [cover], see [ComicNames.questionAbout]. Null when it could not, or was stopped. */
    fun name(cover: PageView, question: String): String?

    /** From another thread. */
    fun stop()
}

/** A page, or one of the [parts] that a very tall one is cut into. */
class PageView(val path: String, val part: Int = 0, val parts: Int = 1) {
    /** Small enough to be read quickly, large enough for its text. */
    fun open(tallest: Int = HEIGHT): Bitmap? = try {
        val widest = tallest * WIDTH / HEIGHT
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, size)
        val height = size.outHeight / parts
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (size.outWidth / (inSampleSize * 2) >= widest && height / (inSampleSize * 2) >= tallest) inSampleSize *= 2
        }
        val picture = when {
            size.outWidth <= 0 || size.outHeight <= 0 -> null
            parts == 1 -> BitmapFactory.decodeFile(path, options)
            else -> {
                @Suppress("DEPRECATION")
                val whole = BitmapRegionDecoder.newInstance(path, false)
                whole?.decodeRegion(Rect(0, part * height, size.outWidth, (part + 1) * height), options).also { whole?.recycle() }
            }
        }
        picture?.let {
            val scale = minOf(widest.toFloat() / it.width, tallest.toFloat() / it.height, 1f)
            val small = it.scale((it.width * scale).roundToInt().coerceAtLeast(32), (it.height * scale).roundToInt().coerceAtLeast(32))
            // what can be seen through would be black
            Bitmap.createBitmap(small.width, small.height, Bitmap.Config.ARGB_8888).also { page ->
                Canvas(page).apply {
                    drawColor(Color.WHITE)
                    drawBitmap(small, 0f, 0f, null)
                }
            }
        }
    } catch (_: Exception) {
        null
    }

    companion object {
        private const val WIDTH = 900
        private const val HEIGHT = 1000

        // as in a comic drawn on paper
        private const val USUAL_RATIO = 1.5f
        private const val TALL = 2.4f

        /** Up to [most] views from all over a comic, in order. The cover says little about the plot, so it is only used when pages are few. */
        fun of(pages: List<File>, most: Int): List<PageView> {
            val all = pages.filterNot { it.path.isVideoFast() }.flatMap { page ->
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(page.path, size)
                val ratio = if (size.outWidth > 0) size.outHeight.toFloat() / size.outWidth else 0f
                val parts = if (ratio > TALL) (ratio / USUAL_RATIO).roundToInt().coerceAtLeast(2) else 1
                if (ratio <= 0f) emptyList() else List(parts) { PageView(page.path, it, parts) }
            }
            if (all.size <= most) return all
            val inside = all.drop(1)
            return List(most) { inside[(it * (inside.size - 1f) / (most - 1)).roundToInt()] }
        }
    }
}

/** llama.cpp (MIT), which runs the model from a file on the phone. */
internal object NativeReader {
    init {
        System.loadLibrary("reader")
    }

    interface Listener {
        fun pagesRead(part: Float)
    }

    @JvmStatic
    external fun open(model: ByteArray, eyes: ByteArray, threads: Int, error: Array<String?>): Long

    @JvmStatic
    external fun read(handle: Long, pages: Array<ByteArray>, sizes: IntArray, question: ByteArray, most: Int, listener: Listener): ByteArray

    @JvmStatic
    external fun judge(handle: Long, story: ByteArray, questions: Array<ByteArray>): FloatArray

    @JvmStatic
    external fun stop(handle: Long)

    @JvmStatic
    external fun close(handle: Long)
}

class ModelReader(model: File, eyes: File, private val kind: PlotModel.Kind) : PlotReader {
    private val handle: Long

    init {
        val error = arrayOfNulls<String>(1)
        handle = NativeReader.open(model.path.toByteArray(), eyes.path.toByteArray(), fastCores(), error)
        if (handle == 0L) throw CannotRead(error[0].orEmpty())
    }

    /** [reason] is "model", "eyes", "memory" or "processor". */
    class CannotRead(val reason: String) : Exception(reason)

    override fun name(cover: PageView, question: String) = read(listOf(cover), question) {}

    override fun read(pages: List<PageView>, question: String, progress: (Float) -> Unit): String? {
        val sizes = ArrayList<Int>()
        val pixels = pages.mapNotNull { view ->
            view.open(kind.height)?.let { page ->
                sizes.add(page.width)
                sizes.add(page.height)
                colorsOf(page).also { page.recycle() }
            }
        }
        if (pixels.isEmpty()) return null
        val listener = object : NativeReader.Listener {
            override fun pagesRead(part: Float) = progress(part)
        }
        return String(NativeReader.read(handle, pixels.toTypedArray(), sizes.toIntArray(), question.toByteArray(), MOST_WORDS, listener)).trim().ifEmpty { null }
    }

    private fun colorsOf(page: Bitmap): ByteArray {
        val row = IntArray(page.width * page.height)
        page.getPixels(row, 0, page.width, 0, 0, page.width, page.height)
        val colors = ByteArray(row.size * 3)
        row.forEachIndexed { i, color ->
            colors[3 * i] = (color shr 16).toByte()
            colors[3 * i + 1] = (color shr 8).toByte()
            colors[3 * i + 2] = color.toByte()
        }
        return colors
    }

    override fun judge(text: String, questions: List<String>): FloatArray? =
        NativeReader.judge(handle, text.toByteArray(), Array(questions.size) { questions[it].toByteArray() }).takeIf { it.size == questions.size }?.also { odds -> odds.indices.forEach { odds[it] += kind.shift } }

    override fun stop() = NativeReader.stop(handle)

    override fun close() = NativeReader.close(handle)

    private companion object {
        const val MOST_WORDS = 400

        /** All threads wait for the slowest one, so small cores would only hold the large ones back. */
        fun fastCores(): Int {
            val speeds = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull {
                try {
                    File("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
                } catch (_: Exception) {
                    null
                }
            }
            val fast = speeds.count { it * 3 >= (speeds.maxOrNull() ?: 0) * 2 }
            return (if (fast > 0) fast else 4).coerceIn(1, spareCores)
        }
    }
}
