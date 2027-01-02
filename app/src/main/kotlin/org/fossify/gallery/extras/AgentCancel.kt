package org.fossify.gallery.extras

import android.content.Context
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.extensions.toast
import org.fossify.gallery.R
import java.io.File

/**
 * Throws away what is left of one result of the agent. Nothing here is a judgement: the agent may propose the same again, and does
 * not take its guesses for wrong. What the owner has already accepted, moved or saved stays.
 */
object AgentCancel {
    private fun file(context: Context) = File(context.filesDir, "agent_cancelled.txt")

    /** How many tags, photos or stories are still waiting. */
    fun count(context: Context, note: AgentNote): Int = when {
        note.job.isAboutFolders -> FolderMatcher.last(context)?.matches.orEmpty().size
        note.job == Agent.Job.CHECK_TAGS -> TagCheck.last(context).doubts.size
        note.job == Agent.Job.STORIES -> StoryFinder.last(context)?.stories.orEmpty().size
        else -> guesses(context, note).size
    }

    private fun guesses(context: Context, note: AgentNote): List<TagRow> {
        val all = Extras.dao(context).agentTags()
        if (note.job == Agent.Job.EXPAND) {
            val tags = AgentNotes.lines(context, note.id).toSet()
            return all.filter { it.tag in tags }
        }
        val keys = Extras.index(context, AgentNotes.photos(context, note.id)).values.toHashSet()
        return all.filter { it.ckey in keys }
    }

    fun cancel(context: Context, note: AgentNote) {
        when {
            note.job.isAboutFolders -> FolderMatcher.last(context)?.let { FolderMatcher.save(context, Matching(emptyList(), 0, 0, it.seen)) }
            note.job == Agent.Job.CHECK_TAGS -> TagCheck.save(context, TagCheck(emptyList(), 0))
            note.job == Agent.Job.STORIES -> StoryFinder.save(context, StoryFinding(emptyList(), 0))
            else -> {
                val gone = guesses(context, note)
                remember(context, gone)
                Extras.dao(context).dropGuesses(gone)
                // those out of sight as well
                if (note.job != Agent.Job.EXPAND) Extras.index(context, AgentNotes.photos(context, note.id)).values.distinct().chunked(500).forEach(Extras.dao(context)::dropHeldOn)
            }
        }
        // photos that were moved can still be moved back from there
        if (!note.job.isAboutFolders || !FolderMatcher.canUndo(context)) AgentNotes.remove(context, note.id)
        Agent.forgetResult()
    }

    /** All guesses of one tag, wherever they came from. */
    fun cancel(context: Context, tag: String) {
        val gone = Extras.dao(context).agentTags().filter { it.tag == tag }
        remember(context, gone)
        Extras.dao(context).dropGuesses(gone)
        // a message about this tag would lead to nothing
        AgentNotes.all(context).filter { it.job == Agent.Job.EXPAND && !it.isFailed && tag in AgentNotes.lines(context, it.id) && count(context, it) == 0 }
            .forEach { AgentNotes.remove(context, it.id) }
        Agent.forgetResult()
    }

    /**
     * A photo with own tags counts as one that does not show the tags missing on it. Not here: those were cancelled, not refused,
     * so they teach nothing until the owner approves the photo without them.
     */
    @Synchronized
    private fun remember(context: Context, gone: List<TagRow>) {
        val lines = read(context).toMutableSet()
        gone.mapTo(lines) { "${it.ckey}\t${it.tag}" }
        val reviewed = Extras.dao(context).reviewed().mapTo(HashSet()) { it.ckey }
        file(context).writeText(lines.filter { it.substringBefore('\t') !in reviewed }.joinToString("\n"))
    }

    /** Without [tag] now, but not because it does not fit. */
    fun teachNothing(context: Context, tag: String, keys: Collection<String>) = remember(context, keys.map { TagRow(it, tag, TAG_FROM_AGENT) })

    private fun read(context: Context) = file(context).takeIf { it.exists() }?.readLines().orEmpty().filter { '\t' in it }

    /** Keys of photos by the tag that was cancelled on them. */
    @Synchronized
    fun undecided(context: Context, reviewed: Set<String>): Map<String, Set<String>> =
        read(context).map { it.substringBefore('\t') to it.substringAfter('\t') }.filter { it.first !in reviewed }.groupBy({ it.second }, { it.first }).mapValues { it.value.toSet() }
}

/** "Cancel" in the menu of a screen opened from a message under the bell. */
fun ExtrasListActivity.addCancel(toolbar: androidx.appcompat.widget.Toolbar, done: () -> Unit = ::finish) {
    val id = intent.getLongExtra(AgentNote.ID, 0)
    val note = AgentNotes.all(this).firstOrNull { it.id == id } ?: return
    toolbar.menu.add(0, R.id.agent_cancel, 100, org.fossify.commons.R.string.cancel).setOnMenuItemClickListener {
        load({ AgentCancel.count(this, note) }) { count ->
            if (count == 0) {
                toast(R.string.agent_cancel_nothing)
            } else {
                ConfirmationDialog(this, getString(R.string.agent_cancel_question, count)) {
                    load({ AgentCancel.cancel(this, note) }) {
                        toast(R.string.agent_cancelled)
                        done()
                    }
                }
            }
        }
        true
    }
}
