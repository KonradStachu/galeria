package org.fossify.gallery.extras

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

private const val SAMPLE = 64 * 1024

/**
 * Identifies a photo by what is in the file, not by where it is, so tags and stories survive
 * moving, renaming and copying to another phone. Reads only the beginning and the end of the file.
 */
fun contentKey(file: File): String? = try {
    RandomAccessFile(file, "r").use { input ->
        val size = input.length()
        if (size == 0L) return null
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(minOf(size, SAMPLE.toLong()).toInt())
        input.readFully(buffer)
        digest.update(buffer)
        if (size > SAMPLE) {
            input.seek(size - buffer.size)
            input.readFully(buffer)
            digest.update(buffer)
        }
        "$size-${digest.digest().hex().take(24)}"
    }
} catch (_: Exception) {
    null
}

/** Full hash, used before anything is called a duplicate. */
fun fullHash(file: File): String? = try {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(256 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    digest.digest().hex()
} catch (_: Exception) {
    null
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

/** Groups of byte-for-byte identical files, each group oldest first. */
fun findDuplicates(paths: List<String>, isCancelled: () -> Boolean = { false }, progress: (Int, Int) -> Unit = { _, _ -> }): List<List<File>> {
    val candidates = paths.distinct().map(::File).filter { it.length() > 0 }.groupBy { it.length() }.values.filter { it.size > 1 }
    val total = candidates.sumOf { it.size }
    var done = 0
    val groups = ArrayList<List<File>>()
    for (sameSize in candidates) {
        val byHash = HashMap<String, MutableList<File>>()
        for (file in sameSize) {
            if (isCancelled()) return emptyList()
            // the short key rules most files out without reading them whole
            contentKey(file)?.let { byHash.getOrPut(it) { ArrayList() }.add(file) }
            progress(++done, total)
        }
        byHash.values.filter { it.size > 1 }.forEach { similar ->
            similar.filter { !isCancelled() }.groupBy { fullHash(it) }
                .filter { it.key != null && it.value.size > 1 }
                .values.forEach { group -> groups.add(group.sortedWith(compareBy({ it.lastModified() }, { it.path }))) }
        }
    }
    return groups.sortedByDescending { it[0].length() * (it.size - 1) }
}
