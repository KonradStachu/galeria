package org.fossify.gallery.extras

import android.content.Context
import org.fossify.commons.extensions.getParentPath
import org.fossify.commons.extensions.isGif
import org.fossify.commons.extensions.isImageFast
import org.fossify.commons.extensions.isVideoFast
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.getFavoriteFromPath
import org.fossify.gallery.extensions.getFavoritePaths
import org.fossify.gallery.extensions.favoritesDB
import org.fossify.gallery.extensions.mediaDB
import org.fossify.gallery.extras.FolderTree.isInside
import org.fossify.commons.helpers.AlphanumericComparator
import org.fossify.commons.helpers.FAVORITES
import org.fossify.gallery.helpers.MediaFetcher
import org.fossify.commons.helpers.NOMEDIA
import org.fossify.gallery.helpers.TYPE_GIFS
import org.fossify.gallery.helpers.TYPE_IMAGES
import org.fossify.gallery.helpers.TYPE_VIDEOS
import org.fossify.gallery.models.Medium
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Everything here touches the disk: call it from a background thread. */
object Extras {
    fun dao(context: Context) = ExtrasDatabase.get(context).dao()

    /** Photos and GIFs the gallery may show, never from locked, hidden or excluded folders, except [folder] once it is opened. */
    fun visibleMedia(context: Context, folder: String = "", withVideos: Boolean = false, withComics: Boolean = false, folders: List<String>? = null): List<Medium> {
        val config = context.config
        val media = if (isFavoritesOrBest(folder)) {
            val best = if (folder == BEST) bestPaths(context).toHashSet() else null
            context.mediaDB.getFavorites().filter { !config.isFolderProtected(it.path.getParentPath()) && (best == null || it.path in best) }
        } else {
            val wanted = (folders ?: MediaFetcher(context).getFoldersToScan())
                .filter { folder.isEmpty() || it.isInside(folder) }
                .filter { it.equals(folder, true) || !config.isFolderProtected(it) }
                .filter { withComics || it.equals(folder, true) || !Folders.isComic(context, it) }
            // asking about one folder goes through the whole list, so for many it is read once
            val all = if (wanted.size > 3) context.mediaDB.getAllMedia().groupBy { it.parentPath.lowercase() } else null
            wanted.flatMap { folderMedia(it, if (all != null) all[it.lowercase()].orEmpty() else context.mediaDB.getMediaFromPath(it)) }
        }
        val showHidden = config.shouldShowHidden
        return media
            .filter { it.isImage() || it.isGIF() || (withVideos && it.isVideo()) }
            .filter { showHidden || !it.path.contains("/.") }
            .distinctBy { it.path }
    }

    /** The gallery's own list can be behind, e.g. right after copying a photo, so the files on disk decide. */
    private fun folderMedia(folder: String, known: List<Medium>): List<Medium> {
        val files = File(folder).listFiles() ?: return known
        val byPath = known.associateBy { it.path }
        return files.mapNotNull { file ->
            byPath[file.path] ?: run {
                val type = when {
                    file.path.isGif() -> TYPE_GIFS
                    file.path.isImageFast() -> TYPE_IMAGES
                    file.path.isVideoFast() -> TYPE_VIDEOS
                    else -> return@mapNotNull null
                }
                if (!file.isFile) return@mapNotNull null
                val modified = file.lastModified()
                Medium(null, file.name, file.path, folder, modified, modified, file.length(), type, 0, false, 0L, 0L)
            }
        }
    }

    // keys of files looked at since [seenSince]. Asking the disk about thousands of files takes seconds
    private val seen = HashMap<String, String>()
    private var seenSince = 0L
    private val comicKeys = HashMap<String, Pair<Long, String>>()

    @Synchronized
    fun forgetSeen() {
        seen.clear()
        comicKeys.clear()
    }

    /**
     * Makes sure every given file has an up to date content key. Returns path to key. For many files those seen a moment ago are not
     * checked again, unless [isFresh]: a file changed since then keeps its old key, and its tags, until the gallery is loaded again.
     */
    @Synchronized
    fun index(context: Context, paths: List<String>, isFresh: Boolean = false): Map<String, String> {
        val now = android.os.SystemClock.elapsedRealtime()
        if (isFresh || now - seenSince > SEEN_TIME) {
            seen.clear()
            seenSince = now
        }
        if (paths.size <= FEW) return check(context, paths).also { found ->
            seen.keys.removeAll(paths.toSet())
            seen.putAll(found)
        }
        val (before, left) = paths.partition { it in seen }
        if (left.isNotEmpty()) seen.putAll(check(context, left))
        val result = HashMap<String, String>(paths.size * 2)
        before.forEach { result[it] = seen.getValue(it) }
        left.forEach { path -> seen[path]?.let { result[path] = it } }
        return result
    }

    private fun check(context: Context, paths: List<String>): Map<String, String> {
        val dao = dao(context)
        val known = dao.allKeys().associateBy { it.path }
        val result = HashMap<String, String>(paths.size * 2)
        val fresh = ArrayList<MediaKey>()
        for (path in paths) {
            val file = File(path)
            if (file.isDirectory) {
                val key = if (Folders.isComic(context, path)) comicKey(file) else null
                // a folder of comics has no pages, so its tags belong to its path
                result[path] = key ?: (Folders.FOLDER_KEY + path)
                continue
            }
            val size = file.length()
            val modified = file.lastModified()
            val old = known[path]
            if (old != null && old.size == size && old.modified == modified) {
                result[path] = old.ckey
                continue
            }
            val key = contentKey(file) ?: continue
            result[path] = key
            fresh.add(MediaKey(path, key, size, modified))
            if (old != null && old.ckey != key) dao.carryOver(old.ckey, key)
            if (fresh.size == 200) {
                dao.putKeys(ArrayList(fresh))
                fresh.clear()
            }
        }
        if (fresh.isNotEmpty()) dao.putKeys(fresh)
        return result
    }

    /** A comic is recognised by its first page, so its tags survive renaming the folder. */
    private fun comicKey(folder: File): String? {
        // a page that comes or goes changes the time of the folder
        val changed = folder.lastModified()
        comicKeys[folder.path]?.takeIf { it.first == changed }?.let { return it.second }
        return pagesOf(folder).firstOrNull()?.let { contentKey(it) }?.let { "comic:$it" }?.also { comicKeys[folder.path] = changed to it }
    }

    /** By names, whatever order they are read in: the first one identifies the comic, so it must not change. */
    fun pagesOf(folder: File): List<File> {
        val names = AlphanumericComparator()
        return folder.listFiles().orEmpty().filter { it.path.isImageFast() && it.isFile && !it.name.startsWith(".") }
            .sortedWith { a, b -> names.compare(a.name.lowercase(), b.name.lowercase()) }
    }

    fun comics(context: Context, folders: List<String>? = null): List<Comic> = (folders ?: MediaFetcher(context).getFoldersToScan())
        .filter { Folders.isComic(context, it) && !context.config.isFolderProtected(it) }
        .map { Comic(it, ComicOrder.pages(context, it)) }
        .filter { it.pages.isNotEmpty() }

    /** Tags of the folders each comic lies in, given to all the comics there at once. */
    fun tagsOfComicSets(context: Context, comics: List<Comic>): Map<String, Set<String>> {
        val types = Folders.types(context)
        val given = dao(context).allTags().filter { it.ckey.startsWith(Folders.FOLDER_KEY) }.groupBy({ it.ckey.removePrefix(Folders.FOLDER_KEY).lowercase() }, { it.tag })
        if (given.isEmpty()) return emptyMap()
        return comics.associate { comic ->
            comic.path to generateSequence(comic.path.lowercase().substringBeforeLast('/', "")) { it.substringBeforeLast('/', "") }.takeWhile { it.isNotEmpty() }
                .filter { Folders.isAboutComics(it, types) }.flatMapTo(HashSet()) { given[it].orEmpty() }
        }
    }

    /** Runs after the gallery has loaded: notices moved files and brings their hearts back. */
    fun refresh(context: Context) {
        val paths = visibleMedia(context, withVideos = true).map { it.path }
        val keys = index(context, paths, isFresh = true)
        markFiles(context, keys)
        val dao = dao(context)
        val current = paths.toHashSet()
        dao.allKeys().filter { it.path !in current && !File(it.path).exists() }.forEach { dao.deleteKey(it.path) }

        val liked = dao.allReactions().filter { it.value >= LIKED }.map { it.ckey }.toHashSet()
        val favorites = context.getFavoritePaths().toHashSet()
        // one copy of a photo in the favorites is enough
        val starred = favorites.mapNotNullTo(HashSet()) { keys[it] }
        keys.entries.filter { it.value in liked && starred.add(it.value) }.map { it.key }.forEach {
            context.favoritesDB.insert(context.getFavoriteFromPath(it))
            context.mediaDB.updateFavorite(it, true)
        }
        // stars given in plain Fossify, or before this version, count as hearts too
        val missing = favorites.mapNotNull { keys[it] }.filter { it !in liked }
        dao.putReactions(missing.map { Reaction(it, 1, System.currentTimeMillis()) })
    }

    private fun markFiles(context: Context, keys: Map<String, String>) =
        dao(context).markFiles(keys.entries.mapNotNull { (path, key) -> fileTagOf(path)?.let { key to it } }.toMap())

    private fun keyOf(context: Context, path: String) = index(context, listOf(path))[path]

    // ---- tags ----

    /** Files that cannot be read have no key and are left out. */
    @Synchronized
    fun tagsOf(context: Context, paths: List<String>): Map<String, List<TagRow>> {
        val keys = index(context, paths)
        val byKey = if (paths.size == 1) {
            keys.values.associateWith { dao(context).tagsFor(it) }
        } else {
            dao(context).allTags().groupBy { it.ckey }
        }
        return paths.filter { it in keys }.associateWith { byKey[keys[it]].orEmpty() }
    }

    /**
     * Files and comics whose tags can be gone through. The agent also tags what it is shown one by one, like pages of a comic, and
     * those have to be found too. [closed] counts the photos with guesses in locked, hidden or excluded folders.
     */
    class Tagged(val paths: List<String>, val closed: Int, val keys: Map<String, String>, val comics: List<Comic>) {
        /** Keys of comics. */
        val comicKeys = comics.mapNotNullTo(HashSet()) { keys[it.path] }
    }

    fun tagged(context: Context): Tagged {
        val config = context.config
        val dao = dao(context)
        val folders = MediaFetcher(context).getFoldersToScan()
        val comics = comics(context, folders)
        val usual = visibleMedia(context, withVideos = true, folders = folders).map { it.path } + comics.map { it.path }
        val shown = usual.toHashSet()
        val main = dao.mainTags().toHashSet()
        val guessed = dao.agentTags()
        val others = guessed.mapTo(HashSet()) { it.ckey }.let { keys -> dao.allKeys().filter { it.ckey in keys && it.path !in shown && File(it.path).exists() } }
        val hidden = HashMap<String, Boolean>()
        // a .nomedia file hides its folder and everything inside
        fun isHidden(folder: String): Boolean = folder.isNotEmpty() && hidden.getOrPut(folder) { File(folder, NOMEDIA).exists() || isHidden(folder.substringBeforeLast('/', "")) }
        val (closed, open) = others.partition { row ->
            config.isFolderProtected(row.path.getParentPath()) || (!config.shouldShowHidden && (row.path.contains("/.") || isHidden(row.path.getParentPath()))) ||
                (!config.temporarilyShowExcluded && config.excludedFolders.any { row.path.isInside(it) })
        }
        val waiting = guessed.filter { it.tag in main }.mapTo(HashSet()) { it.ckey }
        val paths = usual + open.map { it.path }
        val keys = index(context, paths)
        val reachable = keys.values.toHashSet()
        return Tagged(paths, closed.map { it.ckey }.distinct().count { it in waiting && it !in reachable }, keys, comics)
    }

    /** All photos or none, and nobody reads the tags in the middle of it. */
    @Synchronized
    fun changeTags(context: Context, paths: List<String>, add: Set<String>, remove: Set<String>) =
        dao(context).changeTags(index(context, paths).values.distinct(), add, remove)

    /** [tags] on the files with [keys], and [folderTags] of the chosen folders themselves. */
    class TagsToClear(val keys: List<String>, val tags: Int, val folderKeys: List<String>, val folderTags: Int)

    /** Everything inside folders counts, with their subfolders and comics, but not what is locked. */
    fun tagsToClear(context: Context, paths: List<String>): TagsToClear {
        Folders.types(context)
        val folders = paths.filter { File(it).isDirectory }
        val comics = if (folders.isEmpty()) emptyList() else comics(context).map { it.path }.filter { comic -> folders.any { comic.isInside(it) } }
        val inside = folders.flatMap { visibleMedia(context, it, withVideos = true) }.map { it.path }
        val keys = index(context, (paths - folders.toSet() + inside + comics).distinct()).values.toSet()
        // "video" and "gif" from the app would be back at the next start
        val rows = dao(context).allTags().filter { it.source != TAG_FROM_FILE }.groupBy { it.ckey }
        val files = rows.filterKeys { it in keys }
        val own = folders.map { Folders.FOLDER_KEY + it }.filter { it in rows }
        return TagsToClear(files.keys.toList(), files.values.sumOf { it.size }, own, own.sumOf { rows.getValue(it).size })
    }

    /**
     * What the tag is made of is remembered, for when the ban is taken off. Tags made of a banned word still work, unless nobody
     * but the photos that have just lost it could tell what it means.
     */
    fun removeTag(context: Context, tag: String) {
        val dao = dao(context)
        val isKnown = Concepts.of(knownTags(context), dao).meaningOf(tag) != null
        dao.removeTag(tag, keepsRecipe = true)
        if (!isKnown) {
            dao.forgetAsPart(tag)
            dao.forgetInFolderBans(tag)
        }
    }

    // ---- hearts ----

    /** The heart and Fossify's favorite star are the same thing. */
    fun setReaction(context: Context, path: String, value: Int) {
        if (value >= LIKED) {
            context.favoritesDB.insert(context.getFavoriteFromPath(path))
        } else {
            // a star left on a copy would bring the heart back
            (keyOf(context, path)?.let { dao(context).pathsOf(it) }.orEmpty() + path).distinct().forEach {
                context.favoritesDB.deleteFavoritePath(it)
                context.mediaDB.updateFavorite(it, false)
            }
        }
        if (value >= LIKED) context.mediaDB.updateFavorite(path, true)
        rememberReaction(context, path, value)
    }

    fun rememberReaction(context: Context, path: String, value: Int) {
        val key = keyOf(context, path) ?: return
        // another heart does not put out the fire
        if (value == LIKED && dao(context).reactionFor(key)?.value == ON_FIRE) return
        if (value == 0) dao(context).deleteReaction(key) else dao(context).putReactions(listOf(Reaction(key, value, System.currentTimeMillis())))
    }

    fun putOutFire(context: Context, path: String) {
        val key = keyOf(context, path) ?: return
        dao(context).putReactions(listOf(Reaction(key, LIKED, System.currentTimeMillis())))
    }

    fun reactionOf(context: Context, path: String) = keyOf(context, path)?.let { dao(context).reactionFor(it)?.value } ?: 0

    // ---- viewing history ----

    fun logView(context: Context, path: String, ms: Long) {
        if (!context.config.rememberViews || ms < 150) return
        val key = dao(context).keyFor(path)?.ckey ?: return
        val old = dao(context).viewFor(key) ?: ViewStat(key)
        val skipped = ms < 1000
        dao(context).putViews(
            listOf(
                old.copy(
                    count = old.count + if (skipped) 0 else 1,
                    skips = old.skips + if (skipped) 1 else 0,
                    // a phone left on the table should not count as an hour of interest
                    totalMs = old.totalMs + ms.coerceAtMost(60_000),
                    lastTs = System.currentTimeMillis()
                )
            )
        )
    }

    // ---- stories ----

    /** Stories with the current location of each photo. Photos missing from this phone are left out of paths. */
    fun stories(context: Context, media: List<Medium>, keys: Map<String, String>, preferred: Set<String> = emptySet()): List<ResolvedStory> {
        val copies = HashMap<String, ArrayList<String>>()
        media.forEach { m -> keys[m.path]?.let { copies.getOrPut(it, ::ArrayList).add(m.path) } }
        val items = dao(context).allStoryItems().groupBy { it.storyId }
        return dao(context).allStories().map { story ->
            val storyKeys = items[story.id].orEmpty().sortedBy { it.position }.map { it.ckey }
            ResolvedStory(story, storyKeys, Folders.oneOfEach(storyKeys.mapNotNull { copies[it] }.map { files -> files.filter(preferred::contains).ifEmpty { files } }))
        }
    }

    fun saveStory(context: Context, id: String?, name: String, keys: List<String>): Story {
        val old = dao(context).allStories().firstOrNull { it.id == id }
        val story = Story(old?.id ?: UUID.randomUUID().toString(), name, old?.created ?: System.currentTimeMillis())
        dao(context).saveStory(story, keys)
        return story
    }

    /** Units to draw from in [folder] and its subfolders, or in the whole gallery. */
    fun playUnits(context: Context, folder: String): List<PlayUnit> {
        // films are drawn only as a part of their story
        val inStories = dao(context).allStoryItems().mapTo(HashSet()) { it.ckey }
        val films = HashSet<String>()
        fun media(folder: String) = visibleMedia(context, folder, withVideos = true).also { all -> all.filter { it.isVideo() }.mapTo(films) { it.path } }
        val all = media("")
        val here = if (folder.isEmpty()) all else media(folder)
        val keys = index(context, (all + here).map { it.path }.distinct())
        fun List<Medium>.drawable() = filter { it.path !in films || keys[it.path] in inStories }
        val everything = all.drawable()
        val inFolder = here.drawable()
        val media = (everything + inFolder).distinctBy { it.path }
        val paths = inFolder.map { it.path }
        val stories = stories(context, media, keys, paths.toHashSet())
        return buildUnits(withoutCopies(paths, stories, keys), stories)
    }

    /** A second copy of a photo from a story would come up alone, without the rest of it. */
    private fun withoutCopies(paths: List<String>, stories: List<ResolvedStory>, keys: Map<String, String>): List<String> {
        val inStories = stories.flatMapTo(HashSet()) { it.keys }
        val shown = stories.flatMapTo(HashSet()) { it.paths }
        return paths.filter { it in shown || keys[it] !in inStories }
    }

    fun feedItems(context: Context): List<FeedItem> {
        val dao = dao(context)
        val media = visibleMedia(context, withVideos = true)
        val keys = index(context, media.map { it.path })
        val rows = dao.allTags()
        val tags = rows.groupBy({ it.ckey }, { it.tag })
        // a guess does not count until the owner says yes
        val madeByAi = rows.filter { it.source == TAG_FROM_USER && Concepts.isMadeByAi(it.tag) }.mapTo(HashSet()) { it.ckey }
        val reactions = dao.allReactions().associate { it.ckey to it.value }
        val views = dao.allViews().associateBy { it.ckey }
        val stories = stories(context, media, keys)
        return buildUnits(withoutCopies(media.map { it.path }, stories, keys), stories).map { unit ->
            val unitKeys = unit.paths.mapNotNull { keys[it] }
            val stats = unitKeys.mapNotNull { views[it] }
            FeedItem(
                unit = unit,
                folder = unit.paths.first().getParentPath(),
                tags = unitKeys.flatMap { tags[it].orEmpty() }.toSet(),
                liked = unitKeys.any { (reactions[it] ?: 0) >= LIKED },
                allLiked = unitKeys.isNotEmpty() && unitKeys.all { (reactions[it] ?: 0) >= LIKED },
                madeByAi = unitKeys.any { it in madeByAi },
                allOnFire = unitKeys.isNotEmpty() && unitKeys.all { reactions[it] == ON_FIRE },
                disliked = unitKeys.isNotEmpty() && unitKeys.all { reactions[it] == -1 },
                views = stats.maxOfOrNull { it.count } ?: 0,
                skips = stats.minOfOrNull { it.skips } ?: 0,
                lastSeen = stats.maxOfOrNull { it.lastTs } ?: 0
            )
        }
    }

    // ---- moving to another phone ----

    fun exportJson(context: Context): String {
        val dao = dao(context)
        val items = dao.allStoryItems().groupBy { it.storyId }
        return JSONObject()
            .put("format", EXPORT_FORMAT)
            .put("version", 2)
            .put("likedTags", JSONArray(dao.likedTags()))
            .put("mainTags", JSONArray(dao.mainTags()))
            .put("characterTags", JSONArray(context.config.characterTags))
            .put("comicTags", JSONArray(context.config.comicTags))
            .put("wordTags", JSONArray(context.config.wordTags))
            .put("notCharacterTags", JSONArray(context.config.notCharacterTags))
            .put("rejected", JSONArray().apply { dao.rejected().forEach { put(JSONArray().put(it.ckey).put(it.tag)) } })
            .put("secondChances", JSONArray().apply { dao.secondChances().forEach { put(JSONArray().put(it.ckey).put(it.tag)) } })
            .put("reviewed", JSONArray().apply { dao.reviewed().forEach { put(JSONArray().put(it.ckey).put(it.ts)) } })
            .put("recipes", JSONArray().apply { dao.recipes().forEach { put(JSONArray().put(it.tag).put(it.part).put(it.kind).put(it.grp)) } })
            .put("accepted", JSONArray().apply { dao.accepted().forEach { put(JSONArray().put(it.ckey).put(it.tag)) } })
            .put("folderBans", JSONArray().apply { dao.folderBans().forEach { put(JSONArray().put(it.path).put(it.tag)) } })
            .put("folderTypes", JSONArray().apply { dao.folderTypes().forEach { put(JSONArray().put(it.path).put(it.type)) } })
            .put("photoOrder", JSONArray().apply { dao.allPhotoOrders().forEach { put(JSONArray().put(it.folder).put(it.name).put(it.position)) } })
            .put("tags", JSONArray().apply { dao.allTags().forEach { put(JSONArray().put(it.ckey).put(it.tag).put(it.source)) } })
            .put("reactions", JSONArray().apply { dao.allReactions().forEach { put(JSONArray().put(it.ckey).put(it.value).put(it.ts)) } })
            .put("views", JSONArray().apply {
                dao.allViews().forEach { put(JSONArray().put(it.ckey).put(it.count).put(it.totalMs).put(it.lastTs).put(it.skips)) }
            })
            .put("stories", JSONArray().apply {
                dao.allStories().forEach { story ->
                    put(
                        JSONObject().put("id", story.id).put("name", story.name).put("created", story.created)
                            .put("keys", JSONArray(items[story.id].orEmpty().sortedBy { it.position }.map { it.ckey }))
                    )
                }
            })
            .toString()
    }

    /** Adds to what is already here. A story with the same id is replaced by the imported one. */
    fun importJson(context: Context, text: String): ImportResult {
        val json = JSONObject(text)
        require(json.optString("format") == EXPORT_FORMAT) { "wrong file" }
        val tags = json.getJSONArray("tags").arrays().map { TagRow(it.getString(0), it.getString(1), it.getInt(2)) }
        val reactions = json.getJSONArray("reactions").arrays().map { Reaction(it.getString(0), it.getInt(1), it.getLong(2)) }
        val views = json.getJSONArray("views").arrays()
            .map { ViewStat(it.getString(0), it.getInt(1), it.getLong(2), it.getLong(3), it.getInt(4)) }
        val storyArray = json.getJSONArray("stories")
        val stories = (0 until storyArray.length()).map { storyArray.getJSONObject(it) }.map { story ->
            val keys = story.getJSONArray("keys")
            Story(story.getString("id"), story.getString("name"), story.getLong("created")) to
                (0 until keys.length()).map { keys.getString(it) }
        }

        // not in files saved by the first version
        val liked = json.optJSONArray("likedTags")?.let { list -> (0 until list.length()).map { LikedTag(list.getString(it)) } }.orEmpty()
        val main = json.optJSONArray("mainTags")?.let { list -> (0 until list.length()).map { MainTag(list.getString(it)) } }.orEmpty()
        val rejected = json.optJSONArray("rejected")?.arrays().orEmpty().map { RejectedTag(it.getString(0), it.getString(1)) }
        val chances = json.optJSONArray("secondChances")?.arrays().orEmpty().map { SecondChance(it.getString(0), it.getString(1)) }
        val reviewed = json.optJSONArray("reviewed")?.arrays().orEmpty().map { Reviewed(it.getString(0), it.getLong(1)) }
        val recipes = json.optJSONArray("recipes")?.arrays().orEmpty().map { RecipePart(it.getString(0), it.getString(1), it.getInt(2), it.optInt(3)) }
        val accepted = json.optJSONArray("accepted")?.arrays().orEmpty().map { AcceptedTag(it.getString(0), it.getString(1)) }
        val bans = json.optJSONArray("folderBans")?.arrays().orEmpty().map { FolderBan(it.getString(0), it.getString(1)) }
        val types = json.optJSONArray("folderTypes")?.arrays().orEmpty().map { FolderType(it.getString(0), it.getInt(1)) }
        val orders = json.optJSONArray("photoOrder")?.arrays().orEmpty().map { PhotoOrder(it.getString(0), it.getString(1), it.getInt(2)) }

        val characters = json.optJSONArray("characterTags")?.let { list -> (0 until list.length()).map(list::getString) }.orEmpty()
        val notCharacters = json.optJSONArray("notCharacterTags")?.let { list -> (0 until list.length()).map(list::getString) }.orEmpty()

        val comicTags = json.optJSONArray("comicTags")?.let { list -> (0 until list.length()).map(list::getString) }.orEmpty()

        val wordTags = json.optJSONArray("wordTags")?.let { list -> (0 until list.length()).map(list::getString) }.orEmpty()

        // everything parsed, only now write
        val dao = dao(context)
        val db = ExtrasDatabase.get(context)
        db.runInTransaction {
            dao.addTags(tags)
            dao.likeTags(liked)
            dao.addMainTags(main)
            dao.reject(rejected)
            dao.putSecondChances(chances)
            dao.putReviewed(reviewed)
            dao.putRecipes(recipes)
            dao.putAccepted(accepted)
            dao.putFolderBans(bans)
            dao.putFolderTypes(types)
            dao.putPhotoOrder(orders)
            val newer = dao.allReactions().associateBy { it.ckey }
            dao.putReactions(reactions.filter { (newer[it.ckey]?.ts ?: 0) < it.ts })
            val seen = dao.allViews().associateBy { it.ckey }
            dao.putViews(views.filter { (seen[it.ckey]?.lastTs ?: 0) < it.lastTs })
            stories.forEach { (story, keys) -> dao.saveStory(story, keys) }
        }
        context.config.characterTags = context.config.characterTags - notCharacters.toSet() + characters
        context.config.notCharacterTags = context.config.notCharacterTags - characters.toSet() + notCharacters
        context.config.comicTags = context.config.comicTags - wordTags.toSet() + comicTags
        context.config.wordTags = context.config.wordTags - comicTags.toSet() + wordTags
        Folders.forget()
        return ImportResult(stories.size, tags.size, reactions.size)
    }

    private fun JSONArray.arrays() = (0 until length()).map { getJSONArray(it) }

    data class ImportResult(val stories: Int, val tags: Int, val reactions: Int)

    private const val FEW = 50
    private const val SEEN_TIME = 15 * 60_000L
    private const val EXPORT_FORMAT = "galeria-extras"
}
