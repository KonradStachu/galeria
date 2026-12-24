package org.fossify.gallery.extras

import android.content.Context
import org.fossify.commons.extensions.getParentPath

/** How many photos of each folder have their tags approved in [TagSessionActivity]. */
object TagProgress {
    data class Count(val done: Int, val total: Int) {
        val isComplete get() = done >= total
    }

    @Volatile
    private var folders = emptyMap<String, Count>()

    /** Null for a folder that has not been started. */
    fun of(folder: String) = folders[folder.lowercase()]?.takeIf { it.done > 0 }

    /** Counts again, with new files as not done. Returns whether anything is different. Call it from a background thread. */
    fun load(context: Context): Boolean {
        val dao = Extras.dao(context)
        val reviewed = dao.reviewed().mapTo(HashSet()) { it.ckey }
        val counts = HashMap<String, IntArray>()
        if (reviewed.isNotEmpty()) {
            val keys = dao.allKeys().associate { it.path to it.ckey }
            Extras.visibleMedia(context, withVideos = true).forEach { medium ->
                val isDone = keys[medium.path] in reviewed
                // a folder also counts what is in its subfolders
                var folder = medium.parentPath
                while (folder.length > 1) {
                    val count = counts.getOrPut(folder.lowercase()) { IntArray(2) }
                    if (isDone) count[0]++
                    count[1]++
                    val parent = folder.getParentPath()
                    if (parent.length >= folder.length) break
                    folder = parent
                }
            }
        }
        val fresh = counts.mapValues { Count(it.value[0], it.value[1]) }
        if (fresh == folders) return false
        folders = fresh
        return true
    }

    internal fun forgetForTests() {
        folders = emptyMap()
    }
}
