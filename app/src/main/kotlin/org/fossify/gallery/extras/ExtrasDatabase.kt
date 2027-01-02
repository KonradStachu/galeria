package org.fossify.gallery.extras

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

const val TAG_FROM_USER = 0
const val TAG_FROM_AGENT = 1
/** One of [FILE_TAGS], given by the app itself. */
const val TAG_FROM_FILE = 2

/** Maps a file on this phone to its content key. Rebuilt whenever a file moves, so nothing else stores paths. */
@Entity(tableName = "media_keys", indices = [Index("ckey")])
data class MediaKey(@PrimaryKey val path: String, val ckey: String, val size: Long, val modified: Long)

@Entity(tableName = "tags", primaryKeys = ["ckey", "tag"], indices = [Index("tag")])
data class TagRow(val ckey: String, val tag: String, val source: Int = TAG_FROM_USER)

@Entity(tableName = "stories")
data class Story(@PrimaryKey val id: String, val name: String, val created: Long)

@Entity(tableName = "story_items", primaryKeys = ["storyId", "position"], indices = [Index("ckey")])
data class StoryItem(val storyId: String, val position: Int, val ckey: String)

/** value: 1 = liked, 2 = one of the best, -1 = show less like this */
@Entity(tableName = "reactions")
data class Reaction(@PrimaryKey val ckey: String, val value: Int, val ts: Long)

@Entity(tableName = "views")
data class ViewStat(
    @PrimaryKey val ckey: String,
    val count: Int = 0,
    val totalMs: Long = 0,
    val lastTs: Long = 0,
    val skips: Int = 0
)

@Entity(tableName = "folder_types")
data class FolderType(@PrimaryKey val path: String, val type: Int)

/** A shuffled order of photos in a folder, kept until another sorting is chosen. */
@Entity(tableName = "photo_order", primaryKeys = ["folder", "name"])
data class PhotoOrder(val folder: String, val name: String, val position: Int)

@Entity(tableName = "liked_tags")
data class LikedTag(@PrimaryKey val tag: String)

/** A tag of the agent that was accepted as one of the main ones. Tags given by hand are main without being listed here. */
@Entity(tableName = "main_tags")
data class MainTag(@PrimaryKey val tag: String)

/** What the model saw in a photo or comic: [features] for learning own tags, [guesses] as "tag number:percent;". Empty when unreadable. */
@Entity(tableName = "looks")
class Look(@PrimaryKey val ckey: String, val features: ByteArray, val guesses: String)

/** What the model saw in the middle of a photo only. Looked at when more than one character is found. */
@Entity(tableName = "middles")
class Middle(@PrimaryKey val ckey: String, val features: ByteArray, val guesses: String)

/** How much a photo looks like made by an image generator, see [AiDetector]. */
@Entity(tableName = "made_by_ai")
data class MadeByAi(@PrimaryKey val ckey: String, val sure: Float)

/** What happens in a comic, as the model has read it. */
@Entity(tableName = "plots")
data class Plot(
    @PrimaryKey val ckey: String, val text: String,
    /** Which [PlotModel.Kind] wrote it, empty for those from before it was remembered. */
    @ColumnInfo(defaultValue = "") val model: String = ""
)

/** What the model would call a comic. [state] is one of those in [ComicNames]. */
@Entity(tableName = "comic_names")
data class ComicName(@PrimaryKey val ckey: String, val name: String, val state: Int)

/** How much likelier it is that a tag fits the plot than that it does not, see [PlotReader.judge]. */
@Entity(tableName = "plot_odds", primaryKeys = ["ckey", "tag"])
data class PlotOdds(val ckey: String, val tag: String, val odds: Float)

/** A tag once refused on this photo that the agent was allowed to propose again. Only once: the second no is the last one. */
@Entity(tableName = "second_chances", primaryKeys = ["ckey", "tag"])
data class SecondChance(val ckey: String, val tag: String)

/** A tag taken off a photo never comes back from the agent, except for one [SecondChance]. ckey "*" stands for every photo. */
@Entity(tableName = "rejected_tags", primaryKeys = ["ckey", "tag"])
data class RejectedTag(val ckey: String, val tag: String)

/** How sure the agent was, from 0 to 1, of a guess that still waits for the owner. */
@Entity(tableName = "guess_scores", primaryKeys = ["ckey", "tag"], indices = [Index("tag")])
data class GuessScore(val ckey: String, val tag: String, val sure: Float)

/** A word of the agent itself that it has found on too few photos to be worth showing. It waits here, out of sight, until there are enough. */
@Entity(tableName = "held_tags", primaryKeys = ["ckey", "tag"], indices = [Index("tag")])
data class HeldTag(val ckey: String, val tag: String, val sure: Float)

/** Tags of the agent from before its last run, for undoing it. */
@Entity(tableName = "agent_before", primaryKeys = ["ckey", "tag"])
data class AgentBefore(val ckey: String, val tag: String)

/** A photo put into its folder with the help of the agent, checked by the owner. The best lesson about that folder. */
@Entity(tableName = "placed")
data class Placed(@PrimaryKey val ckey: String)

/** A tag the agent doubted, but the owner said it is right. */
@Entity(tableName = "confirmed_tags", primaryKeys = ["ckey", "tag"])
data class ConfirmedTag(val ckey: String, val tag: String)

/** A guess of the agent accepted together with many others. Unlike a tag given by hand it says nothing about the other tags of that photo. */
@Entity(tableName = "accepted_tags", primaryKeys = ["ckey", "tag"])
data class AcceptedTag(val ckey: String, val tag: String)

/** No photo with [tag] belongs into the folder [path] or below it. */
@Entity(tableName = "folder_bans", primaryKeys = ["path", "tag"])
data class FolderBan(val path: String, val tag: String)

const val PART_NEEDED = 0
const val PART_EITHER = 1
const val PART_BANNED = 2

/** One ingredient of [tag]: a photo has the tag with all needed parts, one of every group [grp] of "either" ones and none of the banned. */
@Entity(tableName = "recipes", primaryKeys = ["tag", "part"])
data class RecipePart(val tag: String, val part: String, val kind: Int, val grp: Int = 0)

/** A photo whose tags the owner has gone through and approved in [TagSessionActivity]. */
@Entity(tableName = "reviewed")
data class Reviewed(@PrimaryKey val ckey: String, val ts: Long)

/** What happened to a tag: on how many photos it appeared (or, below zero, disappeared) and why. Only for reading by the owner. */
@Entity(tableName = "tag_log")
data class TagChange(val time: Long, val tag: String, val change: Int, val reason: Int, @PrimaryKey(autoGenerate = true) val id: Long = 0)

const val CHANGED_BY_HAND = 0
const val CHANGED_BY_AGENT = 1
const val DELETED_EVERYWHERE = 2
const val RENAMED = 3
const val AGENT_UNDONE = 4
const val MARKED_BY_APP = 5
const val CLEARED = 6
const val ACCEPTED = 7

/** All that was accepted before the history began to remember it. */
const val ACCEPTED_BEFORE = 8

/**
 * The photos of one decision of the owner in the history, with the [source] the tag had on them before, so that it can be changed.
 * [ckey] "*" says that a deleted tag was an official one.
 */
class DecidedPath(val logId: Long, val ckey: String, val path: String)

@Entity(tableName = "tag_log_photos", primaryKeys = ["logId", "ckey"])
data class LogPhoto(val logId: Long, val ckey: String, val source: Int)

data class StoryPhoto(val storyId: String, val name: String, val ckey: String, val path: String)

data class TagCount(val tag: String, val cnt: Int)

@Dao
abstract class ExtrasDao {
    @Query("SELECT * FROM media_keys")
    abstract fun allKeys(): List<MediaKey>

    @Query("SELECT * FROM media_keys WHERE path = :path")
    abstract fun keyFor(path: String): MediaKey?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putKeys(rows: List<MediaKey>)

    @Query("DELETE FROM media_keys WHERE path = :path")
    abstract fun deleteKey(path: String)

    @Query("SELECT * FROM tags")
    abstract fun allTags(): List<TagRow>

    @Query("SELECT * FROM tags WHERE ckey = :key ORDER BY tag")
    abstract fun tagsFor(key: String): List<TagRow>

    @Query("SELECT tag, COUNT(*) AS cnt FROM tags GROUP BY tag ORDER BY cnt DESC, tag")
    abstract fun tagCounts(): List<TagCount>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putTags(rows: List<TagRow>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun addTags(rows: List<TagRow>)

    @Query("DELETE FROM tags WHERE ckey = :key AND tag = :tag")
    abstract fun deleteTag(key: String, tag: String)

    @Query("DELETE FROM tags WHERE tag = :tag")
    abstract fun deleteTagEverywhere(tag: String)

    @Query("SELECT * FROM tags WHERE tag = :tag")
    abstract fun rowsWithTag(tag: String): List<TagRow>

    @Query("SELECT tag FROM liked_tags")
    abstract fun likedTags(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun likeTags(tags: List<LikedTag>)

    @Query("DELETE FROM liked_tags WHERE tag = :tag")
    abstract fun unlikeTag(tag: String)

    @Query("SELECT tag FROM main_tags UNION SELECT DISTINCT tag FROM tags WHERE source <> 1")
    abstract fun mainTags(): List<String>

    /** Which of [tags] are on any photo. */
    @Query("SELECT DISTINCT tag FROM tags WHERE tag IN (:tags) AND ckey NOT LIKE 'comic:%'")
    abstract fun onPhotos(tags: List<String>): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun addMainTags(tags: List<MainTag>)

    @Query("DELETE FROM main_tags WHERE tag = :tag")
    abstract fun removeMainTag(tag: String)

    /** Renaming to a tag that already exists merges the two. */
    @Transaction
    open fun renameTag(old: String, new: String) {
        if (old == new) return
        // a name banned before gets a new meaning
        if (new in bannedTags() && new !in mainTags()) {
            deleteRecipe(new)
            allow(listOf("*"), new)
        }
        val rows = rowsWithTag(old)
        addTags(rows.map { it.copy(tag = new) })
        note(mapOf(new to rows.size), RENAMED)
        if (old in likedTags()) likeTags(listOf(LikedTag(new)))
        if (old in mainTags()) addMainTags(listOf(MainTag(new)))
        putRecipes(recipes().filter { it.tag == old || it.part == old }.map {
            RecipePart(if (it.tag == old) new else it.tag, if (it.part == old) new else it.part, it.kind, it.grp)
        }.filter { it.tag != it.part })
        forgetInRecipes(old)
        putFolderBans(folderBans().filter { it.tag == old }.map { it.copy(tag = new) })
        forgetInFolderBans(old)
        removeTag(old, RENAMED)
    }

    /** A banned word is only kept from the photos: tags made of it still need it, so there it stays. */
    @Transaction
    open fun removeTag(tag: String, reason: Int = DELETED_EVERYWHERE, keepsRecipe: Boolean = false) {
        val rows = rowsWithTag(tag)
        if (reason == DELETED_EVERYWHERE) {
            val official = if (tag in mainTags()) listOf(TagRow("*", tag, TAG_FROM_USER)) else emptyList()
            if (rows.isNotEmpty()) noteDecision(tag, -rows.size, reason, rows + official)
        } else {
            note(mapOf(tag to -rows.size), reason)
        }
        deleteTagEverywhere(tag)
        dropHeld(tag)
        unlikeTag(tag)
        removeMainTag(tag)
        if (!keepsRecipe && recipes().none { it.part == tag }) deleteRecipe(tag)
        reject(listOf(RejectedTag("*", tag)))
    }

    @Query("SELECT * FROM folder_types")
    abstract fun folderTypes(): List<FolderType>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putFolderTypes(rows: List<FolderType>)

    @Query("DELETE FROM folder_types WHERE path = :path")
    abstract fun deleteFolderType(path: String)

    @Query("SELECT * FROM folder_bans")
    abstract fun folderBans(): List<FolderBan>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun putFolderBans(rows: List<FolderBan>)

    @Query("DELETE FROM folder_bans WHERE path = :path")
    abstract fun clearFolderBans(path: String)

    @Query("DELETE FROM folder_bans WHERE tag = :tag")
    abstract fun forgetInFolderBans(tag: String)

    @Transaction
    open fun saveFolderBans(path: String, tags: Set<String>) {
        clearFolderBans(path)
        putFolderBans(tags.map { FolderBan(path, it) })
    }

    @Query("SELECT path FROM media_keys WHERE ckey = :ckey")
    abstract fun pathsOf(ckey: String): List<String>

    @Query("SELECT * FROM photo_order")
    abstract fun allPhotoOrders(): List<PhotoOrder>

    @Query("SELECT * FROM photo_order WHERE folder = :folder")
    abstract fun photoOrder(folder: String): List<PhotoOrder>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putPhotoOrder(rows: List<PhotoOrder>)

    @Query("DELETE FROM photo_order WHERE folder = :folder")
    abstract fun clearPhotoOrder(folder: String)

    @Transaction
    open fun savePhotoOrder(folder: String, names: List<String>) {
        clearPhotoOrder(folder)
        putPhotoOrder(names.mapIndexed { i, name -> PhotoOrder(folder, name, i) })
    }

    @Query("SELECT i.storyId AS storyId, s.name AS name, i.ckey AS ckey, k.path AS path FROM story_items i JOIN stories s ON s.id = i.storyId JOIN media_keys k ON k.ckey = i.ckey ORDER BY s.created, i.storyId, i.position, k.path")
    abstract fun storyPhotos(): List<StoryPhoto>

    @Query("SELECT * FROM stories ORDER BY name COLLATE NOCASE")
    abstract fun allStories(): List<Story>

    @Query("SELECT * FROM story_items ORDER BY storyId, position")
    abstract fun allStoryItems(): List<StoryItem>

    @Query("DELETE FROM story_items WHERE ckey IN (:keys)")
    abstract fun forgetInStories(keys: List<String>)

    @Query("SELECT * FROM story_items WHERE ckey = :key")
    abstract fun storyItemsWith(key: String): List<StoryItem>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putStory(story: Story)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putStoryItems(rows: List<StoryItem>)

    @Query("DELETE FROM story_items WHERE storyId = :id")
    abstract fun clearStoryItems(id: String)

    @Query("DELETE FROM stories WHERE id = :id")
    abstract fun deleteStoryRow(id: String)

    @Transaction
    open fun saveStory(story: Story, keys: List<String>) {
        putStory(story)
        clearStoryItems(story.id)
        putStoryItems(keys.mapIndexed { i, key -> StoryItem(story.id, i, key) })
    }

    @Transaction
    open fun deleteStory(id: String) {
        clearStoryItems(id)
        deleteStoryRow(id)
    }

    @Query("SELECT * FROM reactions")
    abstract fun allReactions(): List<Reaction>

    @Query("SELECT k.path FROM media_keys k JOIN reactions r ON r.ckey = k.ckey WHERE r.value = 2")
    abstract fun pathsOnFire(): List<String>

    @Query("SELECT * FROM reactions WHERE ckey = :key")
    abstract fun reactionFor(key: String): Reaction?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putReactions(rows: List<Reaction>)

    @Query("DELETE FROM reactions WHERE ckey = :key")
    abstract fun deleteReaction(key: String)

    @Query("SELECT * FROM views")
    abstract fun allViews(): List<ViewStat>

    @Query("SELECT * FROM views WHERE ckey = :key")
    abstract fun viewFor(key: String): ViewStat?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putViews(rows: List<ViewStat>)

    @Query("DELETE FROM views")
    abstract fun clearViews()

    /** An edited photo gets a new key. Its tags, reaction and stories follow it. */
    @Transaction
    open fun carryOver(oldKey: String, newKey: String) {
        addTags(tagsFor(oldKey).map { it.copy(ckey = newKey) })
        if (reactionFor(newKey) == null) reactionFor(oldKey)?.let { putReactions(listOf(it.copy(ckey = newKey))) }
        if (viewFor(newKey) == null) viewFor(oldKey)?.let { putViews(listOf(it.copy(ckey = newKey))) }
        putStoryItems(storyItemsWith(oldKey).map { it.copy(ckey = newKey) })
        reject(rejectedFor(oldKey).map { it.copy(ckey = newKey) })
        reviewOf(oldKey)?.let { putReviewed(listOf(it.copy(ckey = newKey))) }
    }

    // ---- the agent ----

    @Query("SELECT ckey FROM looks")
    abstract fun lookedAt(): List<String>

    @Query("SELECT * FROM looks LIMIT :count OFFSET :from")
    abstract fun looks(from: Int, count: Int): List<Look>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putLooks(rows: List<Look>)

    @Query("SELECT * FROM plots WHERE ckey IN (:keys)")
    abstract fun plotsOf(keys: List<String>): List<Plot>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putPlot(row: Plot)

    @Query("SELECT * FROM comic_names")
    abstract fun comicNames(): List<ComicName>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putComicName(row: ComicName)

    /** One already used stays, or the comic would be renamed again. */
    @Query("DELETE FROM comic_names WHERE ckey = :key AND state <> 1")
    abstract fun deleteComicName(key: String)

    @Query("DELETE FROM plots WHERE ckey = :key")
    abstract fun deletePlot(key: String)

    @Query("DELETE FROM plot_odds WHERE ckey = :key")
    abstract fun deletePlotOdds(key: String)

    @Query("SELECT * FROM plot_odds WHERE ckey IN (:keys)")
    abstract fun plotOdds(keys: List<String>): List<PlotOdds>

    @Query("SELECT * FROM plot_odds")
    abstract fun allPlotOdds(): List<PlotOdds>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putPlotOdds(rows: List<PlotOdds>)

    @Query("DELETE FROM plots")
    abstract fun deletePlots()

    @Query("DELETE FROM plot_odds")
    abstract fun deleteAllPlotOdds()

    @Query("DELETE FROM comic_names WHERE state <> 1")
    abstract fun deleteComicNames()

    @Query("DELETE FROM rejected_tags WHERE ckey LIKE 'comic:%'")
    abstract fun allowOnComics()

    @Query("DELETE FROM tags WHERE source = 1 AND ckey LIKE 'comic:%'")
    abstract fun dropGuessesOnComics()

    @Query("DELETE FROM agent_before WHERE ckey LIKE 'comic:%'")
    abstract fun forgetBeforeOnComics()

    /** As if no comic had ever been read. What the owner has given or accepted stays, and so do names already used. */
    @Transaction
    open fun resetComics() {
        deletePlots()
        deleteAllPlotOdds()
        deleteComicNames()
        allowOnComics()
        dropGuessesOnComics()
        forgetBeforeOnComics()
    }

    /** The next time it is read anew. */
    @Transaction
    open fun forgetPlot(key: String) {
        deletePlot(key)
        deletePlotOdds(key)
        deleteComicName(key)
    }

    @Query("SELECT * FROM made_by_ai")
    abstract fun madeByAi(): List<MadeByAi>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putMadeByAi(rows: List<MadeByAi>)

    @Query("SELECT * FROM second_chances")
    abstract fun secondChances(): List<SecondChance>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun putSecondChances(rows: List<SecondChance>)

    /** Chances the owner has not answered yet: the tag is neither his nor refused again. */
    fun openChances(): List<SecondChance> {
        val decided = rejected().mapTo(HashSet()) { it.ckey to it.tag }
        allTags().filter { it.source != TAG_FROM_AGENT }.mapTo(decided) { it.ckey to it.tag }
        return secondChances().filter { (it.ckey to it.tag) !in decided }
    }

    /** What was lost on the way without an answer, for example by undoing the agent, is refused like before. */
    @Transaction
    open fun closeLostChances() {
        val waiting = agentTags().mapTo(HashSet()) { it.ckey to it.tag }
        reject(openChances().filter { (it.ckey to it.tag) !in waiting }.map { RejectedTag(it.ckey, it.tag) })
    }

    /** The refusals of these guesses are taken back. They wait for the owner once more. */
    @Transaction
    open fun giveSecondChance(rows: List<GuessScore>) {
        putSecondChances(rows.map { SecondChance(it.ckey, it.tag) })
        rows.forEach { allow(listOf(it.ckey), it.tag) }
        addTags(rows.map { TagRow(it.ckey, it.tag, TAG_FROM_AGENT) })
        putScores(rows)
    }

    /** Photos on which [tag] was refused. */
    @Query("SELECT ckey FROM rejected_tags WHERE tag = :tag AND ckey <> '*'")
    abstract fun refusedOn(tag: String): List<String>

    /** As if the owner had never said no: the agent may propose [tag] there again. */
    @Transaction
    open fun forgetRefusals(tag: String, keys: List<String>) = keys.chunked(500).forEach {
        allow(it, tag)
        dropChances(it, tag)
    }

    @Query("DELETE FROM second_chances WHERE tag = :tag AND ckey IN (:keys)")
    abstract fun dropChances(keys: List<String>, tag: String)

    @Query("SELECT ckey FROM placed")
    abstract fun placed(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun putPlaced(rows: List<Placed>)

    @Query("DELETE FROM placed WHERE ckey = :key")
    abstract fun removePlaced(key: String)

    @Query("SELECT * FROM middles WHERE ckey IN (:keys)")
    abstract fun middlesOf(keys: List<String>): List<Middle>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putMiddles(rows: List<Middle>)

    @Query("SELECT * FROM looks WHERE ckey IN (:keys)")
    abstract fun looksFor(keys: List<String>): List<Look>

    @Query("UPDATE tags SET source = 0 WHERE tag = :tag AND source = 1 AND ckey IN (:keys)")
    abstract fun approveGuesses(tag: String, keys: List<String>)

    @Query("SELECT * FROM accepted_tags")
    abstract fun accepted(): List<AcceptedTag>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun putAccepted(rows: List<AcceptedTag>)

    @Query("DELETE FROM accepted_tags WHERE tag = :tag AND ckey IN (:keys)")
    abstract fun forgetAccepted(keys: List<String>, tag: String)

    /** The agent was right about [tag] on the photos with [keys], so these are examples from now on. */
    @Transaction
    open fun acceptGuesses(tag: String, keys: List<String>) {
        val wanted = keys.toHashSet()
        val guesses = rowsWithTag(tag).filter { it.source == TAG_FROM_AGENT && it.ckey in wanted }
        if (guesses.isEmpty()) return
        noteDecision(tag, guesses.size, ACCEPTED, guesses)
        guesses.map { it.ckey }.chunked(500).forEach { some ->
            approveGuesses(tag, some)
            putAccepted(some.map { AcceptedTag(it, tag) })
        }
        complete(tag, guesses.map { it.ckey })
    }

    /** The owner has gone through all tags of these photos, by key, and left on them the guesses that are right. */
    @Transaction
    open fun approve(photos: Map<String, Set<String>>) {
        photos.entries.flatMap { (key, tags) -> tags.map { it to key } }.groupBy({ it.first }, { it.second }).forEach(::acceptGuesses)
        val now = System.currentTimeMillis()
        putReviewed(photos.keys.map { Reviewed(it, now) })
    }

    @Query("SELECT * FROM tags WHERE ckey IN (:keys)")
    abstract fun rowsOn(keys: List<String>): List<TagRow>

    /**
     * What [tag] is made of goes to the same photos, except where the owner has taken it off. Like tags accepted in bulk it says
     * nothing about the other tags of a photo.
     */
    private fun complete(tag: String, keys: Collection<String>) {
        val companions = Companions(recipes())
        if (!companions.isAny(tag)) return
        // tags of a folder describe what belongs there, not what is on a photo
        val files = keys.filter { !it.startsWith(Folders.FOLDER_KEY) }.distinct()
        val rows = files.chunked(500).flatMap(::rowsOn).groupBy { it.ckey }
        val refused = rejected().mapTo(HashSet()) { it.ckey to it.tag }
        val missing = HashMap<String, ArrayList<TagRow>>()
        files.forEach { key ->
            val here = rows[key].orEmpty().associate { it.tag to it.source }
            companions.of(tag, here.keys).forEach { part ->
                val source = here[part]
                if ((source == null || source == TAG_FROM_AGENT) && (key to part) !in refused && ("*" to part) !in refused) {
                    missing.getOrPut(part) { ArrayList() }.add(TagRow(key, part, source ?: TAG_FROM_USER))
                }
            }
        }
        missing.forEach { (part, added) ->
            val (guessed, fresh) = added.partition { it.source == TAG_FROM_AGENT }
            if (guessed.isNotEmpty()) noteDecision(part, guessed.size, ACCEPTED, guessed)
            if (fresh.isNotEmpty()) noteDecision(part, fresh.size, CHANGED_BY_HAND, fresh)
            putTags(added.map { it.copy(source = TAG_FROM_USER) })
            putAccepted(added.map { AcceptedTag(it.ckey, part) })
        }
    }

    /** From now on one of the owner's tags. With [onPhotos] also the photos the agent gave it to are right. */
    @Transaction
    open fun acceptTag(tag: String, onPhotos: Boolean) {
        addMainTags(listOf(MainTag(tag)))
        allow(listOf("*"), tag)
        show(heldTags().filter { it.tag == tag })
        if (onPhotos) acceptGuesses(tag, rowsWithTag(tag).filter { it.source == TAG_FROM_AGENT }.map { it.ckey })
    }

    @Query("SELECT tag FROM rejected_tags WHERE ckey = '*' ORDER BY tag")
    abstract fun bannedTags(): List<String>

    @Query("SELECT * FROM recipes ORDER BY rowid")
    abstract fun recipes(): List<RecipePart>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putRecipes(rows: List<RecipePart>)

    @Query("DELETE FROM recipes WHERE tag = :tag")
    abstract fun deleteRecipe(tag: String)

    @Query("DELETE FROM recipes WHERE tag = :tag OR part = :tag")
    abstract fun forgetInRecipes(tag: String)

    @Query("DELETE FROM recipes WHERE part = :tag")
    abstract fun forgetAsPart(tag: String)

    @Transaction
    open fun saveRecipe(tag: String, parts: List<RecipePart>) {
        deleteRecipe(tag)
        if (parts.isEmpty()) return
        putRecipes(parts)
        addMainTags(listOf(MainTag(tag)))
        // deleted once, wanted again now
        allow(listOf("*"), tag)
    }

    @Query("SELECT * FROM reviewed")
    abstract fun reviewed(): List<Reviewed>

    @Query("SELECT * FROM reviewed WHERE ckey = :key")
    abstract fun reviewOf(key: String): Reviewed?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun putReviewed(rows: List<Reviewed>)

    @Query("SELECT * FROM confirmed_tags")
    abstract fun confirmed(): List<ConfirmedTag>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun confirm(rows: List<ConfirmedTag>)

    @Query("SELECT * FROM rejected_tags")
    abstract fun rejected(): List<RejectedTag>

    @Query("SELECT * FROM rejected_tags WHERE ckey = :key")
    abstract fun rejectedFor(key: String): List<RejectedTag>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun reject(rows: List<RejectedTag>)

    @Insert
    abstract fun putLog(rows: List<TagChange>)

    @Query("SELECT * FROM tag_log WHERE (:tag = '' OR tag = :tag) ORDER BY id DESC LIMIT 5000")
    abstract fun tagLog(tag: String): List<TagChange>

    @Query("DELETE FROM tag_log WHERE id <= (SELECT MAX(id) FROM tag_log) - 5000")
    abstract fun trimLogRows(): Int

    @Query("DELETE FROM tag_log_photos WHERE logId NOT IN (SELECT id FROM tag_log)")
    abstract fun trimLogPhotos()

    @Insert
    abstract fun putLogRow(row: TagChange): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun putLogPhotos(rows: List<LogPhoto>)

    @Query("SELECT * FROM tag_log WHERE id = :id")
    abstract fun decision(id: Long): TagChange?

    @Query("SELECT * FROM tag_log_photos WHERE logId = :id")
    abstract fun decisionPhotos(id: Long): List<LogPhoto>

    /** What the owner has decided about single photos, the oldest first. */
    @Query("SELECT p.ckey AS ckey, l.tag AS tag, l.reason AS reason, l.`change` AS `change`, p.source AS source FROM tag_log l JOIN tag_log_photos p ON p.logId = l.id WHERE l.reason IN (0, 7) ORDER BY l.id")
    abstract fun judgements(): List<Judgement>

    @Query("SELECT s.* FROM guess_scores s JOIN tags t ON t.ckey = s.ckey AND t.tag = s.tag WHERE t.source = 1")
    abstract fun scoresOfWaiting(): List<GuessScore>

    /** Every photo of every decision, with each place it lies in. */
    @Query("SELECT p.logId AS logId, p.ckey AS ckey, k.path AS path FROM tag_log_photos p JOIN media_keys k ON k.ckey = p.ckey ORDER BY p.rowid")
    abstract fun decidedPaths(): List<DecidedPath>

    @Query("SELECT DISTINCT logId FROM tag_log_photos")
    abstract fun changeable(): List<Long>

    @Query("DELETE FROM tag_log WHERE id = :id")
    abstract fun forgetDecision(id: Long)

    @Query("UPDATE tags SET source = 1 WHERE tag = :tag AND source = 0 AND ckey IN (:keys)")
    abstract fun returnToAgent(tag: String, keys: List<String>)

    private fun trimLog() {
        if (trimLogRows() > 0) trimLogPhotos()
    }

    /** A decision of the owner about [tag], with the rows as they were before it. */
    private fun noteDecision(tag: String, change: Int, reason: Int, before: List<TagRow>) {
        val id = putLogRow(TagChange(System.currentTimeMillis(), tag, change, reason))
        putLogPhotos(before.map { LogPhoto(id, it.ckey, it.source) })
        trimLog()
    }

    /** As if it had never been made. Photos decided about once more since then stay as they are. */
    @Transaction
    open fun undoDecision(id: Long) {
        val row = decision(id) ?: return
        val tag = row.tag
        val photos = decisionPhotos(id)
        val now = rowsWithTag(tag).associate { it.ckey to it.source }
        if (row.reason == ACCEPTED || row.reason == ACCEPTED_BEFORE) {
            val inBulk = accepted().filter { it.tag == tag }.mapTo(HashSet()) { it.ckey }
            photos.map { it.ckey }.filter { now[it] == TAG_FROM_USER && it in inBulk }.chunked(500).forEach {
                returnToAgent(tag, it)
                forgetAccepted(it, tag)
            }
            // without photos of its own it would no longer be official
            addMainTags(listOf(MainTag(tag)))
        } else if (row.change > 0) {
            photos.map { it.ckey }.filter { now[it] == TAG_FROM_USER }.chunked(500).forEach { deleteTagFrom(it, tag) }
        } else {
            val back = photos.filter { it.ckey != "*" && it.ckey !in now }
            addTags(back.map { TagRow(it.ckey, tag, it.source) })
            back.map { it.ckey }.chunked(500).forEach { allow(it, tag) }
            if (row.reason == DELETED_EVERYWHERE) {
                allow(listOf("*"), tag)
                if (photos.any { it.ckey == "*" }) addMainTags(listOf(MainTag(tag)))
            }
        }
        forgetDecision(id)
        trimLogPhotos()
    }

    /** Changes by tag, zeros are left out. */
    open fun note(changes: Map<String, Int>, reason: Int) {
        val time = System.currentTimeMillis()
        putLog(changes.filterValues { it != 0 }.map { (tag, change) -> TagChange(time, tag, change, reason) })
        trimLog()
    }

    /** What the agent added and took away, tag by tag. */
    private fun noteAgent(before: List<TagRow>, after: List<TagRow>, reason: Int) {
        val changes = HashMap<String, Int>()
        val old = before.mapTo(HashSet()) { it.ckey to it.tag }
        val new = after.mapTo(HashSet()) { it.ckey to it.tag }
        val added = (new - old).groupingBy { it.second }.eachCount()
        val removed = (old - new).groupingBy { it.second }.eachCount()
        changes.putAll(added)
        note(changes, reason)
        note(removed.mapValues { -it.value }, reason)
    }

    @Query("SELECT * FROM tags WHERE source <> 2 AND ckey IN (:keys)")
    abstract fun clearableTags(keys: List<String>): List<TagRow>

    @Query("DELETE FROM tags WHERE source <> 2 AND ckey IN (:keys)")
    abstract fun deleteClearableTags(keys: List<String>)

    @Query("DELETE FROM agent_before WHERE ckey IN (:keys)")
    abstract fun forgetAgentBefore(keys: List<String>)

    /** A clean start, not a judgement: unlike a tag taken off one by one, the agent may give these again. */
    @Transaction
    open fun clearTags(keys: List<String>) {
        val parts = keys.chunked(500)
        note(parts.flatMap(::clearableTags).groupingBy { it.tag }.eachCount().mapValues { -it.value }, CLEARED)
        parts.forEach {
            deleteClearableTags(it)
            // undoing the agent must not bring them back
            forgetAgentBefore(it)
        }
    }

    @Query("DELETE FROM rejected_tags WHERE tag IN (:tags)")
    abstract fun allowTags(tags: Set<String>)

    /**
     * The kind of file is a fact, so these are given even if a tag of the same name was once taken off or deleted by hand,
     * which had kept "video" away from all films.
     */
    @Transaction
    open fun markFiles(tagByKey: Map<String, String>) {
        allowTags(FILE_TAGS)
        val present = allTags().mapTo(HashSet()) { it.ckey to it.tag }
        val fresh = tagByKey.filter { (key, tag) -> (key to tag) !in present }
        if (fresh.isEmpty()) return
        addTags(fresh.map { TagRow(it.key, it.value, TAG_FROM_FILE) })
        note(fresh.values.groupingBy { it }.eachCount(), MARKED_BY_APP)
    }

    @Query("DELETE FROM looks WHERE ckey IN (:keys)")
    abstract fun forgetLooks(keys: List<String>)

    @Query("DELETE FROM rejected_tags WHERE tag = :tag AND ckey IN (:keys)")
    abstract fun allow(keys: List<String>, tag: String)

    @Query("SELECT ckey FROM tags WHERE tag = :tag AND ckey IN (:keys)")
    abstract fun keysWithTag(keys: List<String>, tag: String): List<String>

    @Query("DELETE FROM tags WHERE tag = :tag AND ckey IN (:keys)")
    abstract fun deleteTagFrom(keys: List<String>, tag: String)

    @Transaction
    open fun changeTags(keys: List<String>, add: Set<String>, remove: Set<String>) {
        val wanted = keys.toHashSet()
        add.forEach { tag ->
            val fresh = wanted - rowsWithTag(tag).mapTo(HashSet()) { it.ckey }
            if (fresh.isNotEmpty()) noteDecision(tag, fresh.size, CHANGED_BY_HAND, fresh.map { TagRow(it, tag, TAG_FROM_USER) })
        }
        remove.forEach { tag ->
            val gone = rowsWithTag(tag).filter { it.ckey in wanted }
            if (gone.isNotEmpty()) noteDecision(tag, -gone.size, CHANGED_BY_HAND, gone)
        }
        keys.chunked(500).forEach { change(it, add, remove) }
        add.forEach { complete(it, keys) }
    }

    private fun change(some: List<String>, add: Set<String>, remove: Set<String>) {
        add.forEach { tag ->
            putTags(some.map { TagRow(it, tag, TAG_FROM_USER) })
            forgetAccepted(some, tag)
            allow(some + "*", tag)
        }
        remove.forEach { tag ->
            // both a lesson for the agent and a promise that the tag will not come back
            reject(keysWithTag(some, tag).map { RejectedTag(it, tag) })
            deleteTagFrom(some, tag)
        }
    }

    @Query("SELECT * FROM tags WHERE source = 1")
    abstract fun agentTags(): List<TagRow>

    @Query("DELETE FROM tags WHERE source = 1")
    abstract fun clearAgentTags()

    @Query("DELETE FROM tags WHERE source = 1 AND ckey IN (:keys)")
    abstract fun clearAgentTagsOf(keys: List<String>)

    @Query("SELECT * FROM agent_before")
    abstract fun agentBefore(): List<AgentBefore>

    @Query("DELETE FROM agent_before")
    abstract fun clearAgentBefore()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putAgentBefore(rows: List<AgentBefore>)

    @Query("SELECT * FROM guess_scores WHERE tag = :tag")
    abstract fun scoresOf(tag: String): List<GuessScore>

    @Query("SELECT * FROM guess_scores WHERE ckey IN (:keys)")
    abstract fun scoresOn(keys: List<String>): List<GuessScore>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putScores(rows: List<GuessScore>)

    @Query("DELETE FROM guess_scores WHERE NOT EXISTS (SELECT 1 FROM tags WHERE tags.ckey = guess_scores.ckey AND tags.tag = guess_scores.tag AND tags.source = 1)")
    abstract fun trimScores()

    @Query("SELECT * FROM held_tags")
    abstract fun heldTags(): List<HeldTag>

    @Query("SELECT COUNT(DISTINCT tag) FROM held_tags")
    abstract fun heldCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun hold(rows: List<HeldTag>)

    @Query("DELETE FROM held_tags WHERE ckey IN (:keys)")
    abstract fun dropHeldOn(keys: List<String>)

    @Query("DELETE FROM held_tags WHERE tag = :tag")
    abstract fun dropHeld(tag: String)

    /** Out of hiding, as guesses like all others. */
    private fun show(rows: List<HeldTag>) {
        if (rows.isEmpty()) return
        val refused = rejected().toHashSet()
        val right = rows.filter { RejectedTag(it.ckey, it.tag) !in refused && RejectedTag("*", it.tag) !in refused }
        right.chunked(5000).forEach { some -> addTags(some.map { TagRow(it.ckey, it.tag, TAG_FROM_AGENT) }) }
        putScores(right.map { GuessScore(it.ckey, it.tag, it.sure) })
        rows.mapTo(HashSet()) { it.tag }.forEach(::dropHeld)
        trimScores()
    }

    /**
     * Words of the agent on fewer than [least] photos of the whole gallery go out of sight, and those that have reached it come back.
     * There are few comics, so those with the keys [always] show theirs.
     */
    @Transaction
    open fun holdRare(least: Int, always: Set<String> = emptySet()) {
        val main = mainTags().toHashSet()
        val shown = agentTags().filter { it.tag !in main && it.ckey !in always }.groupBy({ it.tag }, { it.ckey })
        val held = heldTags().groupBy { it.tag }
        val (enough, rare) = (shown.keys + held.keys).partition { tag ->
            tag in main || (shown[tag].orEmpty() + held[tag].orEmpty().map { it.ckey }).distinct().size >= least
        }
        show(enough.flatMap { held[it].orEmpty() })
        rare.forEach { tag ->
            val keys = shown[tag] ?: return@forEach
            val sure = scoresOf(tag).associate { it.ckey to it.sure }
            hold(keys.map { HeldTag(it, tag, sure[it] ?: 0f) })
            keys.chunked(500).forEach { clearGuesses(tag, it) }
        }
        trimScores()
    }

    private fun remember(sure: List<GuessScore>) {
        sure.chunked(5000).forEach(::putScores)
        trimScores()
    }

    /** Tags given by hand are never touched: the agent only replaces its own, and never writes over an existing one. */
    @Transaction
    open fun replaceAgentTags(keys: Collection<String>, rows: List<TagRow>, sure: List<GuessScore> = emptyList(), least: Int = 1, always: Set<String> = emptySet()) {
        val before = agentTags()
        clearAgentBefore()
        // the extra row tells that there is something to undo, even after the first run
        putAgentBefore(before.map { AgentBefore(it.ckey, it.tag) } + AgentBefore("*", "*"))
        keys.chunked(500).forEach {
            clearAgentTagsOf(it)
            dropHeldOn(it)
        }
        rows.chunked(5000).forEach(::addTags)
        remember(sure)
        holdRare(least, always)
        noteAgent(before, agentTags(), CHANGED_BY_AGENT)
    }

    @Query("DELETE FROM tags WHERE source = 1 AND tag = :tag AND ckey IN (:keys)")
    abstract fun clearGuesses(tag: String, keys: List<String>)

    /** The same for some tags only. */
    @Transaction
    open fun replaceAgentTagsOf(tags: List<String>, keys: Collection<String>, rows: List<TagRow>, sure: List<GuessScore> = emptyList()) {
        val before = agentTags()
        clearAgentBefore()
        putAgentBefore(before.map { AgentBefore(it.ckey, it.tag) } + AgentBefore("*", "*"))
        tags.forEach { tag -> keys.chunked(500).forEach { clearGuesses(tag, it) } }
        rows.chunked(5000).forEach(::addTags)
        noteAgent(before, agentTags(), CHANGED_BY_AGENT)
        remember(sure)
    }

    /** Takes off guesses without refusing them. Undoing the last tagging does not bring them back either. */
    @Transaction
    open fun dropGuesses(rows: List<TagRow>) {
        val before = agentTags()
        rows.groupBy({ it.tag }, { it.ckey }).forEach { (tag, keys) ->
            keys.chunked(500).forEach {
                clearGuesses(tag, it)
                forgetBefore(tag, it)
            }
        }
        noteAgent(before, agentTags(), AGENT_UNDONE)
    }

    @Query("DELETE FROM agent_before WHERE tag = :tag AND ckey IN (:keys)")
    abstract fun forgetBefore(tag: String, keys: List<String>)

    @Transaction
    open fun undoAgent() {
        // what was taken off by hand since then stays off
        val refused = rejected().toHashSet()
        val before = agentBefore().filter { it.ckey != "*" && RejectedTag(it.ckey, it.tag) !in refused && RejectedTag("*", it.tag) !in refused }
        val now = agentTags()
        clearAgentTags()
        addTags(before.map { TagRow(it.ckey, it.tag, TAG_FROM_AGENT) })
        noteAgent(now, agentTags(), AGENT_UNDONE)
        clearAgentBefore()
    }
}

/** Separate from gallery.db on purpose: that one is a cache which may be wiped on upgrades. */
@Database(
    entities = [MediaKey::class, TagRow::class, Story::class, StoryItem::class, Reaction::class, ViewStat::class,
        FolderType::class, PhotoOrder::class, LikedTag::class, MainTag::class,
        Look::class, RejectedTag::class, AgentBefore::class, Placed::class, TagChange::class, ConfirmedTag::class, Reviewed::class, RecipePart::class, AcceptedTag::class, FolderBan::class, LogPhoto::class, GuessScore::class, HeldTag::class, Middle::class, MadeByAi::class, SecondChance::class, Plot::class, PlotOdds::class, ComicName::class],
    version = 19,
    exportSchema = false
)
abstract class ExtrasDatabase : RoomDatabase() {
    abstract fun dao(): ExtrasDao

    companion object {
        @Volatile
        private var db: ExtrasDatabase? = null

        fun get(context: Context): ExtrasDatabase = db ?: synchronized(this) {
            db ?: Room.databaseBuilder(context.applicationContext, ExtrasDatabase::class.java, "extras.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19)
                .build().also { db = it }
        }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `folder_types` (`path` TEXT NOT NULL, `type` INTEGER NOT NULL, PRIMARY KEY(`path`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `photo_order` (`folder` TEXT NOT NULL, `name` TEXT NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`folder`, `name`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `liked_tags` (`tag` TEXT NOT NULL, PRIMARY KEY(`tag`))")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `main_tags` (`tag` TEXT NOT NULL, PRIMARY KEY(`tag`))")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `looks` (`ckey` TEXT NOT NULL, `features` BLOB NOT NULL, `guesses` TEXT NOT NULL, PRIMARY KEY(`ckey`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `rejected_tags` (`ckey` TEXT NOT NULL, `tag` TEXT NOT NULL, PRIMARY KEY(`ckey`, `tag`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `agent_before` (`ckey` TEXT NOT NULL, `tag` TEXT NOT NULL, PRIMARY KEY(`ckey`, `tag`))")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `placed` (`ckey` TEXT NOT NULL, PRIMARY KEY(`ckey`))")
            }
        }

        private val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `plots` ADD COLUMN `model` TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `comic_names` (`ckey` TEXT NOT NULL, `name` TEXT NOT NULL, `state` INTEGER NOT NULL, PRIMARY KEY(`ckey`))")
            }
        }

        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `plots` (`ckey` TEXT NOT NULL, `text` TEXT NOT NULL, PRIMARY KEY(`ckey`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `plot_odds` (`ckey` TEXT NOT NULL, `tag` TEXT NOT NULL, `odds` REAL NOT NULL, PRIMARY KEY(`ckey`, `tag`))")
            }
        }

        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `made_by_ai` (`ckey` TEXT NOT NULL, `sure` REAL NOT NULL, PRIMARY KEY(`ckey`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `second_chances` (`ckey` TEXT NOT NULL, `tag` TEXT NOT NULL, PRIMARY KEY(`ckey`, `tag`))")
            }
        }

        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `middles` (`ckey` TEXT NOT NULL, `features` BLOB NOT NULL, `guesses` TEXT NOT NULL, PRIMARY KEY(`ckey`))")
            }
        }

        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `held_tags` (`ckey` TEXT NOT NULL, `tag` TEXT NOT NULL, `sure` REAL NOT NULL, PRIMARY KEY(`ckey`, `tag`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_held_tags_tag` ON `held_tags` (`tag`)")
                // the same as holdRare, for what is there already
                db.execSQL("INSERT OR REPLACE INTO held_tags (ckey, tag, sure) SELECT t.ckey, t.tag, COALESCE((SELECT s.sure FROM guess_scores s WHERE s.ckey = t.ckey AND s.tag = t.tag), 0) " +
                    "FROM tags t WHERE t.source = 1 AND t.tag IN (SELECT tag FROM tags GROUP BY tag HAVING MIN(source) = 1 AND MAX(source) = 1 AND COUNT(*) < ${Agent.leastPhotos}) AND t.tag NOT IN (SELECT tag FROM main_tags)")
                db.execSQL("DELETE FROM tags WHERE source = 1 AND EXISTS (SELECT 1 FROM held_tags h WHERE h.ckey = tags.ckey AND h.tag = tags.tag)")
                db.execSQL("DELETE FROM guess_scores WHERE EXISTS (SELECT 1 FROM held_tags h WHERE h.ckey = guess_scores.ckey AND h.tag = guess_scores.tag)")
            }
        }

        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `guess_scores` (`ckey` TEXT NOT NULL, `tag` TEXT NOT NULL, `sure` REAL NOT NULL, PRIMARY KEY(`ckey`, `tag`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_guess_scores_tag` ON `guess_scores` (`tag`)")
            }
        }

        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `tag_log_photos` (`logId` INTEGER NOT NULL, `ckey` TEXT NOT NULL, `source` INTEGER NOT NULL, PRIMARY KEY(`logId`, `ckey`))")
                // what has been accepted so far can be changed as well
                db.execSQL("INSERT INTO tag_log (time, tag, `change`, reason) SELECT ${System.currentTimeMillis()}, tag, COUNT(*), $ACCEPTED_BEFORE FROM accepted_tags GROUP BY tag")
                db.execSQL("INSERT INTO tag_log_photos (logId, ckey, source) SELECT l.id, a.ckey, 1 FROM accepted_tags a JOIN tag_log l ON l.tag = a.tag AND l.reason = $ACCEPTED_BEFORE")
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `accepted_tags` (`ckey` TEXT NOT NULL, `tag` TEXT NOT NULL, PRIMARY KEY(`ckey`, `tag`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `folder_bans` (`path` TEXT NOT NULL, `tag` TEXT NOT NULL, PRIMARY KEY(`path`, `tag`))")
            }
        }

        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `recipes` ADD COLUMN `grp` INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `recipes` (`tag` TEXT NOT NULL, `part` TEXT NOT NULL, `kind` INTEGER NOT NULL, PRIMARY KEY(`tag`, `part`))")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `reviewed` (`ckey` TEXT NOT NULL, `ts` INTEGER NOT NULL, PRIMARY KEY(`ckey`))")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `confirmed_tags` (`ckey` TEXT NOT NULL, `tag` TEXT NOT NULL, PRIMARY KEY(`ckey`, `tag`))")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `tag_log` (`time` INTEGER NOT NULL, `tag` TEXT NOT NULL, `change` INTEGER NOT NULL, `reason` INTEGER NOT NULL, `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)")
            }
        }

        fun closeForTests() = synchronized(this) {
            db?.close()
            db = null
            Extras.forgetSeen()
        }
    }
}
