package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import org.fossify.gallery.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A message from the agent, shown under the bell. */
class AgentNote(val id: Long, val job: Agent.Job, val isFailed: Boolean, val text: String, val isSeen: Boolean) {
    /** Where a tap leads, null when there is nothing to look through. */
    fun screen(context: Context): Intent? = target(context)?.putExtra(ID, id)

    private fun target(context: Context): Intent? = when {
        isFailed || job == Agent.Job.NEW -> null
        job == Agent.Job.NAMES -> Intent(context, ComicNamesActivity::class.java)
        job.isAboutFolders -> Intent(context, FolderMatchActivity::class.java)
        job == Agent.Job.CHECK_TAGS -> Intent(context, TagCheckActivity::class.java)
        job == Agent.Job.STORIES -> Intent(context, StoryProposalsActivity::class.java)
        job == Agent.Job.EXPAND -> AgentNotes.lines(context, id).let { tags ->
            if (tags.isEmpty()) null else if (tags.size == 1) TagPhotosActivity.waiting(context, tags[0]) else TagManagerActivity.toAccept(context, tags)
        }
        else -> Intent(context, AgentReviewActivity::class.java).putExtra(AgentReviewActivity.NOTE, id)
    }

    companion object {
        const val ID = "note_id"
    }
}

object AgentNotes {
    private var loaded: List<AgentNote>? = null

    private fun file(context: Context) = File(context.filesDir, "agent_notes.json")

    private fun photosFile(context: Context, id: Long) = File(context.filesDir, "agent_note_$id.txt")

    @Synchronized
    fun all(context: Context): List<AgentNote> = loaded ?: read(context).also { loaded = it }

    private fun read(context: Context): List<AgentNote> = try {
        val rows = JSONArray(file(context).readText())
        (0 until rows.length()).map(rows::getJSONObject).map {
            AgentNote(it.getLong("id"), Agent.Job.valueOf(it.getString("job")), it.getBoolean("failed"), it.getString("text"), it.getBoolean("seen"))
        }
    } catch (_: Exception) {
        emptyList()
    }

    @Synchronized
    private fun save(context: Context, notes: List<AgentNote>) {
        all(context).filter { old -> notes.none { it.id == old.id } }.forEach { photosFile(context, it.id).delete() }
        val rows = JSONArray()
        notes.forEach { rows.put(JSONObject().put("id", it.id).put("job", it.job.name).put("failed", it.isFailed).put("text", it.text).put("seen", it.isSeen)) }
        file(context).writeText(rows.toString())
        loaded = notes
        Agent.changed()
    }

    fun unseen(context: Context) = all(context).count { !it.isSeen }

    fun add(context: Context, job: Agent.Job, state: Agent.State, photos: List<String>) {
        val id = maxOf(System.currentTimeMillis(), (all(context).maxOfOrNull { it.id } ?: 0) + 1)
        photosFile(context, id).writeText(photos.joinToString("\n"))
        val report = state.report
        val text = listOfNotNull(
            describe(context, state),
            state.copies.takeIf { it > 0 }?.let { context.getString(R.string.agent_stories_copies, it) },
            report?.learned?.takeIf { it.isNotEmpty() }?.let { context.getString(R.string.agent_learned, it.joinToString(", ")) },
            report?.waiting?.takeIf { it.isNotEmpty() }?.let { list ->
                context.getString(R.string.agent_waiting, TagRule.MIN_EXAMPLES, list.take(10).joinToString(", ") { "${it.tag} (${it.cnt})" })
            }
        ).joinToString("\n")
        val isFailed = state.phase == Agent.Phase.FAILED
        // only the newest result about folders and the newest check of tags are kept, older messages would lead to them too
        fun isReplaced(old: AgentNote) = !isFailed && !old.isFailed &&
            (job.isAboutFolders && old.job.isAboutFolders || (job == Agent.Job.CHECK_TAGS || job == Agent.Job.STORIES) && old.job == job)

        val rest = all(context).filterNot(::isReplaced)
        save(context, listOf(AgentNote(id, job, isFailed, text, false)) + rest.take(29))
    }

    /** Photos the agent has not seen, see [NewPhotos]. */
    fun remind(context: Context, photos: List<String>) {
        val id = maxOf(System.currentTimeMillis(), (all(context).maxOfOrNull { it.id } ?: 0) + 1)
        photosFile(context, id).writeText(photos.joinToString("\n"))
        save(context, listOf(AgentNote(id, Agent.Job.NEW, false, context.getString(R.string.new_photos), false)) + all(context).filter { it.job != Agent.Job.NEW }.take(29))
    }

    /** Names of comics that wait, in one message. It is new again only when there are more of them. */
    fun remindOfNames(context: Context) {
        val count = ComicNames.proposals(context).size
        val before = all(context).firstOrNull { it.job == Agent.Job.NAMES }
        if (count == 0 || before != null && lines(context, before.id).size >= count) return
        val id = maxOf(System.currentTimeMillis(), (all(context).maxOfOrNull { it.id } ?: 0) + 1)
        photosFile(context, id).writeText(ComicNames.proposals(context).joinToString("\n") { it.key })
        save(context, listOf(AgentNote(id, Agent.Job.NAMES, false, context.getString(R.string.comic_names_help), false)) + all(context).filter { it.job != Agent.Job.NAMES }.take(29))
    }

    fun replaceLines(context: Context, id: Long, lines: List<String>) = photosFile(context, id).writeText(lines.joinToString("\n"))

    fun markSeen(context: Context) {
        if (unseen(context) > 0) save(context, all(context).map { AgentNote(it.id, it.job, it.isFailed, it.text, true) })
    }

    fun remove(context: Context, id: Long) = save(context, all(context).filter { it.id != id })

    fun clear(context: Context) = save(context, emptyList())

    /** The latest message about tags, the only one whose tagging can still be undone. */
    fun lastTagging(context: Context) = all(context).firstOrNull { (it.job == Agent.Job.TAGS || it.job == Agent.Job.ANALYZE || it.job == Agent.Job.EXPAND) && !it.isFailed }?.id

    fun photos(context: Context, id: Long): List<String> = lines(context, id).filter { File(it).exists() }

    /** Paths of photos, or the tags of [Agent.Job.EXPAND]. */
    fun lines(context: Context, id: Long): List<String> = photosFile(context, id).takeIf { it.exists() }?.readLines().orEmpty().filter { it.isNotEmpty() }

    fun forgetForTests() {
        loaded = null
    }
}
