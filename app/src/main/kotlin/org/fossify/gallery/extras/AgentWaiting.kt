package org.fossify.gallery.extras

import android.content.Context
import org.fossify.commons.extensions.getParentPath
import org.fossify.gallery.extensions.config
import java.io.File

/** What of one result of the agent still waits for the owner: [count] tags, photos or stories, on or made of [photos]. */
class AgentWaiting(val count: Int, val photos: List<String>) {
    companion object {
        /** By the id of the message. Those that failed or have nothing left are not there. */
        fun of(context: Context, notes: List<AgentNote>): Map<Long, AgentWaiting> {
            val dao = Extras.dao(context)
            val guesses by lazy { dao.agentTags().groupBy { it.ckey } }
            val keys by lazy { dao.allKeys().associate { it.path to it.ckey } }
            // the whole gallery, only for messages about tags looked for everywhere
            val everywhere by lazy { Extras.tagged(context).paths }

            /** Copies of a photo share its tags. */
            fun tagsOn(paths: List<String>, isWanted: (TagRow) -> Boolean): AgentWaiting {
                val rows = paths.mapNotNull { path -> keys[path]?.let { key -> guesses[key]?.count(isWanted)?.takeIf { it > 0 }?.let { Triple(path, key, it) } } }
                    .filter { File(it.first).exists() }.distinctBy { it.second }
                return AgentWaiting(rows.sumOf { it.third }, rows.map { it.first })
            }

            return notes.filterNot { it.isFailed }.associate { note ->
                note.id to when {
                    note.job.isAboutFolders -> FolderMatcher.last(context)?.matches.orEmpty().map { it.path }.let { AgentWaiting(it.size, it) }
                    note.job == Agent.Job.CHECK_TAGS -> TagCheck.last(context).doubts.map { it.path }.let { AgentWaiting(it.size, it) }
                    note.job == Agent.Job.STORIES -> StoryFinder.last(context).let { found -> AgentWaiting(found?.count ?: 0, found?.stories.orEmpty().flatten() + found?.more.orEmpty().flatMap { it.photos }) }
                    note.job == Agent.Job.NEW -> dao.lookedAt().toHashSet().let { seen ->
                        AgentNotes.photos(context, note.id).filter { path -> keys[path]?.let { it !in seen } == true }.let { AgentWaiting(it.size, it) }
                    }
                    note.job == Agent.Job.NAMES -> ComicNames.proposals(context).map { it.cover }.let { AgentWaiting(it.size, it) }
                    note.job == Agent.Job.EXPAND -> AgentNotes.lines(context, note.id).toSet().let { tags -> tagsOn(if (tags.isEmpty()) emptyList() else everywhere) { it.tag in tags } }
                    else -> tagsOn(AgentNotes.lines(context, note.id)) { true }
                }
            }.filterValues { it.count > 0 }
        }

        /** Those of [photos] that can be shown small on a message, not from locked folders. */
        fun previews(context: Context, photos: List<String>, count: Int): List<String> =
            photos.asSequence().filter { File(it).isFile && !context.config.isFolderProtected(it.getParentPath()) }.take(count).toList()
    }
}
