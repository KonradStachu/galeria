package org.fossify.gallery.extras

import android.content.Context

/** [right] of [judged] guesses of one tag were accepted by the owner. [sure] is what the agent says about those still waiting. */
class TagSkill(val tag: String, val right: Int, val judged: Int, val sure: Float?, val refused: Int = 0) {
    val percent get() = 100 * right / judged
}

/** A photo and a tag from one decision in the history. */
class Judgement(val ckey: String, val tag: String, val reason: Int, val change: Int, val source: Int)

/** How the agent is doing, from what the owner has decided about its guesses. */
class AgentStats(val seen: Int, val learned: Int, val waiting: Int, val sure: Float?, val right: Int, val judged: Int, val skills: List<TagSkill>, val held: Int = 0) {
    companion object {
        /** With fewer decisions a percentage says nothing. */
        const val ENOUGH = 5

        fun of(context: Context): AgentStats {
            val dao = Extras.dao(context)
            val verdicts = verdictsOf(dao.judgements())
            val waiting = dao.agentTags()
            val scores = dao.scoresOfWaiting()
            val sureOf = scores.groupBy { it.tag }.mapValues { entry -> entry.value.map { it.sure }.average().toFloat() }
            val banned = dao.bannedTags().toSet()
            val examples = dao.allTags().filter { it.source == TAG_FROM_USER && it.tag !in FILE_TAGS && it.tag !in banned }.groupingBy { it.tag }.eachCount()
            val refused = dao.rejected().filter { it.ckey != "*" }.groupingBy { it.tag }.eachCount()
            val skills = verdicts.entries.groupBy { it.key.second }.filterKeys { it !in banned }.map { (tag, all) -> TagSkill(tag, all.count { it.value }, all.size, sureOf[tag], refused[tag] ?: 0) }
            return AgentStats(
                dao.lookedAt().size, examples.count { it.value >= TagRule.MIN_EXAMPLES }, waiting.size, scores.map { it.sure }.average().toFloat().takeIf { !it.isNaN() },
                verdicts.count { it.value }, verdicts.size, skills.filter { it.judged >= ENOUGH }, dao.heldCount()
            )
        }

        /** By photo and tag, the last word of the owner about each guess. [all] has the oldest first. Own tags are no guesses. */
        fun verdictsOf(all: List<Judgement>): Map<Pair<String, String>, Boolean> {
            val verdicts = HashMap<Pair<String, String>, Boolean>()
            all.forEach {
                val guess = it.ckey to it.tag
                when {
                    it.reason == ACCEPTED -> verdicts[guess] = true
                    it.reason != CHANGED_BY_HAND -> Unit
                    it.change < 0 && (it.source == TAG_FROM_AGENT || guess in verdicts) -> verdicts[guess] = false
                    // taken off by mistake and given back
                    it.change > 0 && guess in verdicts -> verdicts[guess] = true
                }
            }
            return verdicts
        }
    }
}
