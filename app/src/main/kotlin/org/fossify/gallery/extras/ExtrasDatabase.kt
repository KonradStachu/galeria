package org.fossify.gallery.extras

import android.content.Context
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

const val TAG_FROM_USER = 0
const val TAG_FROM_AGENT = 1

/** Maps a file on this phone to its content key. Rebuilt whenever a file moves, so nothing else stores paths. */
@Entity(tableName = "media_keys", indices = [Index("ckey")])
data class MediaKey(@PrimaryKey val path: String, val ckey: String, val size: Long, val modified: Long)

@Entity(tableName = "tags", primaryKeys = ["ckey", "tag"], indices = [Index("tag")])
data class TagRow(val ckey: String, val tag: String, val source: Int = TAG_FROM_USER)

@Entity(tableName = "stories")
data class Story(@PrimaryKey val id: String, val name: String, val created: Long)

@Entity(tableName = "story_items", primaryKeys = ["storyId", "position"], indices = [Index("ckey")])
data class StoryItem(val storyId: String, val position: Int, val ckey: String)

/** value: 1 = liked, -1 = show less like this */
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

    @Query("SELECT * FROM stories ORDER BY name COLLATE NOCASE")
    abstract fun allStories(): List<Story>

    @Query("SELECT * FROM story_items ORDER BY storyId, position")
    abstract fun allStoryItems(): List<StoryItem>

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
    }
}

/** Separate from gallery.db on purpose: that one is a cache which may be wiped on upgrades. */
@Database(
    entities = [MediaKey::class, TagRow::class, Story::class, StoryItem::class, Reaction::class, ViewStat::class],
    version = 1,
    exportSchema = false
)
abstract class ExtrasDatabase : RoomDatabase() {
    abstract fun dao(): ExtrasDao

    companion object {
        @Volatile
        private var db: ExtrasDatabase? = null

        fun get(context: Context): ExtrasDatabase = db ?: synchronized(this) {
            db ?: Room.databaseBuilder(context.applicationContext, ExtrasDatabase::class.java, "extras.db")
                .build().also { db = it }
        }

        fun closeForTests() = synchronized(this) {
            db?.close()
            db = null
        }
    }
}
