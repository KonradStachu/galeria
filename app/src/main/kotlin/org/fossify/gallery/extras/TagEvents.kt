package org.fossify.gallery.extras

import java.util.Calendar

/** One thing that happened to tags, like a run of the agent, with all [rows] of the history it left behind. The newest is first. */
class TagEvent(val rows: List<TagChange>) {
    val reason get() = rows[0].reason
    val time get() = rows[0].time

    /** By tag, the biggest first. What was added and what was taken off stay apart, so nothing disappears in a sum. */
    val changes: List<Pair<String, Int>> = rows.groupBy { it.tag to (it.change > 0) }.map { (key, list) -> key.first to list.sumOf { it.change } }
        .sortedWith(compareByDescending<Pair<String, Int>> { kotlin.math.abs(it.second) }.thenBy { it.first })
}

enum class TagEventFilter(val title: Int) {
    ALL(org.fossify.gallery.R.string.history_all), MINE(org.fossify.gallery.R.string.history_mine), AGENT(org.fossify.gallery.R.string.history_agent);

    fun shows(row: TagChange) = when (this) {
        ALL -> true
        MINE -> row.reason != CHANGED_BY_AGENT && row.reason != AGENT_UNDONE && row.reason != MARKED_BY_APP
        AGENT -> row.reason == CHANGED_BY_AGENT || row.reason == AGENT_UNDONE
    }
}

private const val SAME_EVENT = 60_000L

/** A run of the agent is written tag by tag within a moment, while two runs can follow each other closely. */
private const val SAME_RUN = 3_000L

/** [log] has the newest first. Rows next to each other belong together when they have the same reason, day and almost the same time. */
fun eventsOf(log: List<TagChange>): List<TagEvent> {
    val events = ArrayList<ArrayList<TagChange>>()
    log.forEach { row ->
        val last = events.lastOrNull()?.last()
        val gap = if (row.reason == CHANGED_BY_AGENT || row.reason == AGENT_UNDONE) SAME_RUN else SAME_EVENT
        val isSame = last != null && last.reason == row.reason && (row.reason == ACCEPTED_BEFORE || last.time - row.time in 0..gap && dayOf(last.time) == dayOf(row.time))
        if (isSame) events.last().add(row) else events.add(arrayListOf(row))
    }
    return events.map(::TagEvent)
}

/** The first moment of that day. */
fun dayOf(time: Long): Long = Calendar.getInstance().run {
    timeInMillis = time
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
    timeInMillis
}
