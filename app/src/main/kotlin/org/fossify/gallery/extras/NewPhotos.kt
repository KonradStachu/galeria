package org.fossify.gallery.extras

import android.content.Context
import org.fossify.gallery.extensions.config

/** When many photos have come that the agent has not seen, a message under the bell asks about tagging them. It never starts by itself. */
object NewPhotos {
    const val ENOUGH = 50

    private fun message(context: Context) = AgentNotes.all(context).firstOrNull { it.job == Agent.Job.NEW }

    fun check(context: Context) {
        // before the first analysis the whole gallery would be new
        if (!context.config.wasGalleryAnalyzed || Agent.state.isBusy) return
        val seen = Extras.dao(context).lookedAt().toHashSet()
        val paths = Extras.visibleMedia(context, withVideos = true).map { it.path }
        val keys = Extras.index(context, paths)
        val fresh = paths.filter { path -> keys[path]?.let { it !in seen } == true }.distinctBy { keys[it] }
        val old = message(context)
        if (fresh.size < ENOUGH) {
            old?.let { AgentNotes.remove(context, it.id) }
            context.config.remindFrom = ENOUGH
        } else if (old != null) {
            if (AgentNotes.lines(context, old.id) != fresh) AgentNotes.replaceLines(context, old.id, fresh)
        } else if (fresh.size >= context.config.remindFrom) {
            AgentNotes.remind(context, fresh)
        }
    }

    /** Not now: the next message comes only after as many more. */
    fun dismiss(context: Context) {
        val note = message(context) ?: return
        context.config.remindFrom = AgentNotes.lines(context, note.id).size + ENOUGH
        AgentNotes.remove(context, note.id)
    }
}
