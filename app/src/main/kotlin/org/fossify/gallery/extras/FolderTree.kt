package org.fossify.gallery.extras

import org.fossify.commons.helpers.FAVORITES
import org.fossify.gallery.helpers.RECYCLE_BIN
import org.fossify.gallery.models.Directory

/** Shows folders the way they are nested on the phone, one level at a time. */
object FolderTree {
    /**
     * @param dirs every folder that holds media
     * @param prefix the opened folder, empty on the main screen
     * @param roots storage roots such as /storage/emulated/0
     * @param makeParent builds a tile for a folder which only holds other folders
     */
    fun level(
        dirs: List<Directory>,
        prefix: String,
        roots: List<String>,
        makeParent: (path: String, members: List<Directory>) -> Directory
    ): ArrayList<Directory> {
        val result = ArrayList<Directory>()
        val groups = LinkedHashMap<String, MutableList<Directory>>()
        val childPaths = HashMap<String, String>()

        for (dir in dirs) {
            if (isFavoritesOrBest(dir.path) || dir.path == RECYCLE_BIN) {
                if (prefix.isEmpty()) result.add(dir.single())
                continue
            }

            val base = if (prefix.isNotEmpty()) prefix else roots.filter { dir.path.isInside(it) }.maxByOrNull { it.length }
            if (prefix.isNotEmpty() && !dir.path.isInside(prefix)) continue
            val child = if (base == null) dir.path else childOf(dir.path, base)
            childPaths.putIfAbsent(child.lowercase(), child)
            groups.getOrPut(child.lowercase()) { ArrayList() }.add(dir)
        }

        for ((id, members) in groups) {
            var path = childPaths.getValue(id)
            // skip folders which only lead to one other folder, e.g. Android/media/com.app/Media
            while (members.none { it.path.equals(path, true) }) {
                val next = members.map { childOf(it.path, path) }.distinctBy { it.lowercase() }
                if (next.size != 1) break
                path = next.first()
            }

            val own = members.firstOrNull { it.path.equals(path, true) }
            if (members.size == 1 && own != null) {
                result.add(own.single())
                continue
            }

            result.add((own?.copy() ?: makeParent(path, members)).apply {
                containsMediaFilesDirectly = own != null
                subfoldersCount = members.size
                subfoldersMediaCount = members.sumOf { it.mediaCnt }
            })
        }
        return result
    }

    /** Merges the new order of one level into the saved order of all folders, so levels do not overwrite each other. */
    fun mergeOrder(saved: List<String>, level: List<String>): List<String> {
        val moved = level.toHashSet()
        return saved.filterNot { it.isEmpty() || it in moved } + level
    }

    /** Is [target] shown inside [folder]? The main screen, an empty path, is above everything. */
    fun isAbove(folder: String, target: String) = folder.isEmpty() || (target.isNotEmpty() && target.isInside(folder))

    private fun Directory.single() = copy(subfoldersCount = 1, subfoldersMediaCount = mediaCnt, containsMediaFilesDirectly = true)

    /** Folders shown directly under [prefix], or on the first level when it is empty. [folders] are those that hold photos. */
    fun children(folders: Collection<String>, prefix: String, roots: List<String>): List<String> {
        val result = LinkedHashMap<String, String>()
        folders.filter { prefix.isEmpty() || (it.isInside(prefix) && !it.equals(prefix, true)) }.forEach { folder ->
            val base = prefix.ifEmpty { roots.filter { folder.isInside(it) }.maxByOrNull { it.length }.orEmpty() }
            var child = if (base.isEmpty()) folder else childOf(folder, base)
            // skip folders which only lead to one other folder
            while (folders.none { it.equals(child, true) }) {
                val next = folders.filter { it.isInside(child) }.map { childOf(it, child) }.distinctBy { it.lowercase() }
                child = next.singleOrNull() ?: break
            }
            result.putIfAbsent(child.lowercase(), child)
        }
        return result.values.toList()
    }

    private fun childOf(path: String, base: String): String {
        val rest = path.drop(base.trimEnd('/').length).trimStart('/')
        return if (rest.isEmpty()) path else "${base.trimEnd('/')}/${rest.substringBefore('/')}"
    }

    fun String.isInside(folder: String) = equals(folder, true) || startsWith("${folder.trimEnd('/')}/", true)
}
