package org.fossify.gallery.extras

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.fossify.commons.extensions.isGif
import org.fossify.commons.extensions.isImageFast
import java.io.File
import kotlin.math.abs

/**
 * What a picture looks like, whatever the size and quality it was saved in. [cells] are the mean colours of a [GRID] by [GRID]
 * net, so sharpness does not matter, but a changed detail does.
 */
class Appearance(val file: File, val cells: FloatArray, val width: Int, val height: Int) {
    val pixels get() = width.toLong() * height
}

private const val GRID = 64
private const val BLOCK = 4

// measured: another quality or size changes no place by more than 9 of 255, a detail as large as 3% of the picture by at least 11
private const val MOST_ANYWHERE = 9f
private const val MOST_ON_AVERAGE = 3f

fun appearanceOf(path: String): Appearance? {
    // of a moving picture only the beginning would be compared
    if (!path.isImageFast() || path.isGif()) return null
    return try {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, size)
        if (size.outWidth < GRID || size.outHeight < GRID) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(size.outWidth, size.outHeight) / (inSampleSize * 2) >= 1024) inSampleSize *= 2
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = BitmapFactory.decodeFile(path, options) ?: return null
        val cells = cellsOf(bitmap)
        bitmap.recycle()
        cells?.let { Appearance(File(path), it, size.outWidth, size.outHeight) }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
}

private fun cellsOf(bitmap: Bitmap): FloatArray? {
    val width = bitmap.width
    val height = bitmap.height
    if (width < GRID || height < GRID) return null
    val sums = FloatArray(GRID * GRID * 3)
    val counts = IntArray(GRID * GRID)
    val row = IntArray(width)
    for (y in 0 until height) {
        bitmap.getPixels(row, 0, width, 0, y, width, 1)
        val line = y * GRID / height * GRID
        for (x in 0 until width) {
            val cell = line + x * GRID / width
            val color = row[x]
            sums[cell * 3] += (color shr 16 and 255).toFloat()
            sums[cell * 3 + 1] += (color shr 8 and 255).toFloat()
            sums[cell * 3 + 2] += (color and 255).toFloat()
            counts[cell]++
        }
    }
    for (i in sums.indices) sums[i] /= counts[i / 3].toFloat()
    return sums
}

fun looksSame(a: Appearance, b: Appearance): Boolean {
    val ratio = a.width.toFloat() * b.height / (a.height.toFloat() * b.width)
    if (abs(ratio - 1) > 0.02f) return false
    val apart = FloatArray(GRID * GRID) { i -> (0..2).sumOf { abs(a.cells[i * 3 + it] - b.cells[i * 3 + it]).toDouble() }.toFloat() / 3 }
    if (apart.average() > MOST_ON_AVERAGE) return false
    // pages of a story often differ only in a face
    for (top in 0..GRID - BLOCK) for (left in 0..GRID - BLOCK) {
        var sum = 0f
        for (y in top until top + BLOCK) for (x in left until left + BLOCK) sum += apart[y * GRID + x]
        if (sum / (BLOCK * BLOCK) > MOST_ANYWHERE) return false
    }
    return true
}

/** Groups of photos that look the same, the best one of each first: the largest, then the one with the biggest file. */
fun findLookAlikes(paths: List<String>, isCancelled: () -> Boolean = { false }, progress: (Int, Int) -> Unit = { _, _ -> }): List<List<File>> {
    val all = paths.distinct()
    val seen = all.mapIndexedNotNull { i, path ->
        if (isCancelled()) return emptyList()
        appearanceOf(path).also { progress(i + 1, all.size) }
    }
    val groups = ArrayList<ArrayList<Appearance>>()
    seen.sortedWith(compareByDescending<Appearance> { it.pixels }.thenByDescending { it.file.length() }.thenBy { it.file.path }).forEach { one ->
        groups.firstOrNull { looksSame(it[0], one) }?.add(one) ?: groups.add(arrayListOf(one))
    }
    return groups.filter { it.size > 1 }.map { group -> group.map { it.file } }
}
