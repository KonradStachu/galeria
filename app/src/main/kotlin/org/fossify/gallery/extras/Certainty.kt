package org.fossify.gallery.extras

import android.content.Context

/** How sure the agent was of its guesses, so that the owner goes through them from the surest to the weakest. */
object Certainty {
    /** By photo, for those of [keys] that something is known about. */
    fun of(context: Context, tag: String, keys: Collection<String>): Map<String, Float> {
        val dao = Extras.dao(context)
        val wanted = keys.toHashSet()
        val result = HashMap<String, Float>()
        dao.scoresOf(tag).forEach { if (it.ckey in wanted) result[it.ckey] = it.sure }
        // guesses made before this was remembered: what the model itself thinks is close enough
        val left = wanted - result.keys
        if (left.isEmpty()) return result
        val meaning = Concepts.of(knownTags(context), dao).meaningOf(tag) ?: return result
        val madeByAi = if (Concepts.isMadeByAi(tag)) dao.madeByAi().associate { it.ckey to it.sure } else emptyMap()
        left.chunked(500).flatMap(dao::looksFor).forEach { if (it.guesses.isNotEmpty()) result[it.ckey] = meaning(Agent.readGuesses(it.guesses) + (MADE_BY_AI_NUMBER to (madeByAi[it.ckey] ?: 0f))) }
        return result
    }
}
