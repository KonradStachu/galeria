package org.fossify.gallery.extras

/** A tag made of others never comes alone: a "swordswoman" is always "female" with a "sword" too. */
class Companions(recipes: List<RecipePart>) {
    private val partsOf = recipes.filter { it.kind != PART_BANNED }.groupBy { it.tag }
    private val forbiddenBy = recipes.filter { it.kind == PART_BANNED }.groupBy({ it.tag }, { it.part })

    fun isAny(tag: String) = tag in partsOf

    /**
     * What a photo with [tag] should have as well, parts of parts included. Where one of a few is enough, one that is [here] already
     * will do, otherwise the one that is seen best, or none when nothing of it can be seen.
     */
    fun of(tag: String, here: Set<String>, sure: (String) -> Float = { 0f }): Set<String> {
        val result = LinkedHashSet<String>()
        val left = ArrayDeque(listOf(tag))
        val done = HashSet<String>()
        while (left.isNotEmpty()) {
            val now = left.removeFirst()
            if (!done.add(now)) continue
            val parts = partsOf[now].orEmpty()
            val chosen = parts.filter { it.kind == PART_NEEDED }.map { it.part } +
                parts.filter { it.kind == PART_EITHER }.groupBy({ it.grp }, { it.part }).values.flatMap { group ->
                    group.filter { it in here || it in result || it == tag }.ifEmpty { listOfNotNull(group.maxByOrNull(sure)?.takeIf { sure(it) >= SEEN }) }
                }
            chosen.filter { it != tag && it !in FILE_TAGS && forbiddenBy[it].orEmpty().none(here::contains) }.forEach {
                result.add(it)
                left.add(it)
            }
        }
        return result
    }

    private companion object {
        const val SEEN = 0.35f
    }
}
