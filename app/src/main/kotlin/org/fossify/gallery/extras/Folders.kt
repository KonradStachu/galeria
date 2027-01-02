package org.fossify.gallery.extras

import android.content.Context
import org.fossify.commons.helpers.AlphanumericComparator
import org.fossify.commons.helpers.FAVORITES
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extras.FolderTree.isInside
import org.fossify.gallery.helpers.GROUP_BY_NONE
import org.fossify.gallery.helpers.RECYCLE_BIN
import org.fossify.gallery.models.Directory
import org.fossify.gallery.models.Medium
import java.io.File

/** What a folder holds. Set by hand on one folder, everything inside it follows. */
object Folders {
    const val FOLDER_KEY = "dir:"

    const val AUTO = 0
    const val PHOTO_SET = 1
    const val PHOTOS = 2
    const val COMIC_SET = 3
    const val COMIC = 4

    @Volatile
    private var types: Map<String, Int>? = null

    fun types(context: Context): Map<String, Int> =
        types ?: Extras.dao(context).folderTypes().associate { it.path.lowercase() to it.type }.also { types = it }

    fun forget() {
        types = null
    }

    fun setType(context: Context, path: String, type: Int) {
        if (type == AUTO) Extras.dao(context).deleteFolderType(path) else Extras.dao(context).putFolderTypes(listOf(FolderType(path, type)))
        forget()
        types(context)
    }

    /** A renamed folder keeps its type and order, and so do the folders inside it. */
    fun renamed(context: Context, old: String, new: String) {
        FolderCovers.renamed(context, old, new)
        val dao = Extras.dao(context)
        dao.folderTypes().filter { it.path.isInside(old) }.forEach {
            dao.deleteFolderType(it.path)
            dao.putFolderTypes(listOf(it.copy(path = new + it.path.drop(old.length))))
        }
        dao.allPhotoOrders().filter { it.folder.isInside(old) }.groupBy { it.folder }.forEach { (folder, rows) ->
            dao.savePhotoOrder(new + folder.drop(old.length), rows.sortedBy { it.position }.map { it.name })
            dao.clearPhotoOrder(folder)
        }
        dao.folderBans().filter { it.path.isInside(old) }.groupBy { it.path }.forEach { (path, rows) ->
            dao.saveFolderBans(new + path.drop(old.length), rows.mapTo(HashSet()) { it.tag })
            dao.clearFolderBans(path)
        }
        // tags of a photo set belong to its path, comics have theirs tied to the first page
        dao.allTags().filter { it.ckey.startsWith(FOLDER_KEY) && it.ckey.removePrefix(FOLDER_KEY).isInside(old) }.forEach {
            dao.putTags(listOf(it.copy(ckey = FOLDER_KEY + new + it.ckey.removePrefix(FOLDER_KEY).drop(old.length))))
            dao.deleteTag(it.ckey, it.tag)
        }
        forget()
        types(context)
    }

    /** The type of [path] itself, or what it gets from the closest folder above that has one. */
    fun kindOf(path: String, types: Map<String, Int>): Int {
        if (types.isEmpty()) return AUTO
        types[path.lowercase()]?.let { return it }
        var parent = path.lowercase().substringBeforeLast('/', "")
        while (parent.isNotEmpty()) {
            when (types[parent]) {
                COMIC_SET, COMIC -> return COMIC
                PHOTO_SET, PHOTOS -> return PHOTOS
            }
            parent = parent.substringBeforeLast('/', "")
        }
        return AUTO
    }

    /** Without a type set by hand, a folder with photos is a photo set and one with only folders is a photo folder. */
    fun effectiveKind(folder: Directory) = effectiveKind(folder.path, folder.containsMediaFilesDirectly)

    fun effectiveKind(path: String, hasPhotos: Boolean): Int {
        val known = types.orEmpty()
        val own = known[path.lowercase()]
        val kind = own ?: kindOf(path, known)
        return when {
            own != null -> kind
            kind == COMIC -> if (hasPhotos) COMIC else COMIC_SET
            else -> if (hasPhotos) PHOTOS else PHOTO_SET
        }
    }

    fun isComic(context: Context, path: String) = kindOf(path, types(context)) == COMIC

    /** For drawing: never touches the disk, knows nothing until the types were loaded once. */
    fun isComicLoaded(path: String) = kindOf(path, types.orEmpty()) == COMIC

    fun isAboutComics(path: String, types: Map<String, Int>) = kindOf(path, types).let { it == COMIC || it == COMIC_SET }

    /** A comic, or a folder of comics. */
    fun isAboutComicsLoaded(path: String) = isAboutComics(path, types.orEmpty())

    /** Folders new comics can be put into: marked ones, and those between them and their comics. */
    fun comicSets(context: Context, folders: List<String>): List<String> {
        val types = types(context)
        val marked = Extras.dao(context).folderTypes().filter { it.type == COMIC_SET && File(it.path).isDirectory }.map { it.path }
        val between = folders.filter { kindOf(it, types) == COMIC }.mapNotNull { File(it).parent }
            .filter { parent -> marked.any { parent.isInside(it) } }
        val names = AlphanumericComparator()
        return (marked + between).distinctBy { it.lowercase() }.sortedWith { a, b -> names.compare(a.lowercase(), b.lowercase()) }
    }

    /** "akcja1", "akcja2" gives "akcja3". Without a numbered folder the name of the set is used. */
    fun nextName(set: String, existing: List<String>): String {
        val numbered = existing.mapNotNull { Regex("^(.*?)(\\d+)$").find(it)?.destructured }.map { (name, number) -> name to number.toLong() }
        val prefix = numbered.groupingBy { it.first }.eachCount().maxByOrNull { it.value }?.key ?: set
        val used = existing.map { it.lowercase() }.toSet()
        var next = (numbered.filter { it.first == prefix }.maxOfOrNull { it.second } ?: 0) + 1
        while ("$prefix$next".lowercase() in used) next++
        return "$prefix$next"
    }

    /**
     * What must not lie in [path]. Folders above count too, but the closer word wins: a tag wanted right here is not banned by
     * the folder it is in. Keys of both maps are in lower case.
     */
    fun bannedIn(path: String, wanted: Map<String, List<String>>, bans: Map<String, List<String>>): Set<String> {
        val banned = HashSet<String>()
        val above = generateSequence(path.lowercase()) { it.substringBeforeLast('/', "").ifEmpty { null } }.toList()
        above.reversed().forEach {
            banned.removeAll(wanted[it].orEmpty().toSet())
            banned.addAll(bans[it].orEmpty())
        }
        return banned
    }

    /** Page order in a comic, the chosen shuffle elsewhere, and photos of one story next to each other. */
    fun arrange(context: Context, folder: String, media: ArrayList<Medium>) {
        if (folder.isEmpty() || folder == RECYCLE_BIN || media.size < 2) return
        try {
            if (!isFavoritesOrBest(folder) && isComic(context, folder)) {
                val pages = ComicOrder.sort(media, ComicOrder.of(context, folder)) { File(it.path) }
                media.clear()
                media.addAll(pages)
                return
            }

            val order = Extras.dao(context).photoOrder(folder).associate { it.name to it.position }
            // photos added later are not in the order yet and go first
            if (order.isNotEmpty()) media.sortBy { order[it.name] ?: -1 }
            if (context.config.getFolderGrouping(folder) and GROUP_BY_NONE != 0) {
                val byPath = media.associateBy { it.path }
                val here = byPath.keys
                val groups = storyGroups(context).map { it.within(here) }
                val together = gather(media.map { it.path }, groups).map { byPath.getValue(it) }
                media.clear()
                media.addAll(together)
            }
        } catch (_: Exception) {
            // the usual order is good enough
        }
    }

    /** [copies] of every photo in order. The same photo may lie in two places, and a story shows it once. */
    class StoryGroup(val id: String, val name: String, val copies: List<List<String>>) {
        val paths = copies.flatten().distinct()

        fun within(here: Set<String>) = oneOfEach(copies.map { files -> files.filter(here::contains) })
    }

    /** One file for every photo, from the folder where most of them are. */
    fun oneOfEach(copies: List<List<String>>): List<String> {
        val present = copies.filter { it.isNotEmpty() }
        if (present.all { it.size == 1 }) return present.map { it[0] }.distinct()
        val folders = present.flatMap { files -> files.map { it.substringBeforeLast('/') }.distinct() }.groupingBy { it }.eachCount()
        return present.map { files -> files.maxByOrNull { folders.getValue(it.substringBeforeLast('/')) }!! }.distinct()
    }

    /** Further copies of story photos among [here]. Shown apart from the story they would look like photos torn out of it. */
    fun spareCopies(here: Set<String>, groups: List<StoryGroup>): Set<String> {
        val shown = groups.flatMapTo(HashSet()) { it.within(here) }
        return groups.flatMapTo(HashSet()) { group -> group.paths.filter { it in here && it !in shown } }
    }

    fun storyGroups(context: Context) = Extras.dao(context).storyPhotos().groupBy { it.storyId }
        .map { (id, rows) -> StoryGroup(id, rows[0].name, rows.groupBy { it.ckey }.values.map { files -> files.map { it.path } }) }

    /** Gives the photos lying directly in each folder a new random order, kept until another sorting is chosen. */
    fun shuffleOrder(context: Context, folders: List<String>) = folders.forEach { folder ->
        val names = Extras.visibleMedia(context, folder, withVideos = true).filter { it.parentPath.equals(folder, true) }.map { it.name }
        Extras.dao(context).savePhotoOrder(folder, names.shuffled())
    }

    /** Which group each path is shown in. A photo in two stories stays with the older one. */
    fun claim(paths: List<String>, groups: List<List<String>>): Map<String, Int> {
        val here = paths.toHashSet()
        val owner = HashMap<String, Int>()
        groups.forEachIndexed { i, group ->
            val free = group.filter { it in here && it !in owner }
            if (free.size > 1) free.forEach { owner[it] = i }
        }
        return owner
    }

    /** Moves the photos of each group to where its first photo is, in the order of the group. */
    fun gather(paths: List<String>, groups: List<List<String>>): List<String> {
        val owner = claim(paths, groups)
        if (owner.isEmpty()) return paths
        val done = HashSet<Int>()
        return paths.flatMap { path ->
            val group = owner[path] ?: return@flatMap listOf(path)
            if (done.add(group)) groups[group].filter { owner[it] == group } else emptyList()
        }
    }
}

data class Comic(val path: String, val pages: List<File>) {
    val name: String get() = File(path).name
}
