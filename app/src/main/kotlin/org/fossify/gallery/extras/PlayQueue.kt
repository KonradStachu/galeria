package org.fossify.gallery.extras

import kotlin.random.Random

/** One thing that can be drawn: a single photo, or a whole story shown in order. */
data class PlayUnit(val id: String, val title: String?, val paths: List<String>) {
    val isStory get() = title != null
}

data class ResolvedStory(val story: Story, val keys: List<String>, val paths: List<String>)

/**
 * Photos that belong to a story are only shown as part of it. A story is drawn when at least one
 * of its photos is in [scope], and is then shown whole.
 */
fun buildUnits(scope: List<String>, stories: List<ResolvedStory>): List<PlayUnit> {
    val inScope = scope.toHashSet()
    val playable = stories.filter { it.paths.isNotEmpty() && it.paths.any(inScope::contains) }
    val taken = playable.flatMap { it.paths }.toHashSet()
    return playable.map { PlayUnit("s:${it.story.id}", it.story.name, it.paths) } +
        scope.distinct().filterNot(taken::contains).map { PlayUnit("p:$it", null, listOf(it)) }
}

/** A stable random order: the same [seed] always puts the same photo in the same place, also after others are deleted. */
fun shuffleKey(path: String, seed: Long): Long {
    var x = path.hashCode().toLong() * -0x61c8864680b583ebL + seed
    x = (x xor (x ushr 30)) * -0x40a7b892e31b1a47L
    x = (x xor (x ushr 27)) * -0x6b2fb644ecceee15L
    return x xor (x ushr 31)
}

/** Draws every unit once before anything repeats, and never the same one twice in a row. */
class RandomBag(private val units: List<PlayUnit>, private val random: Random = Random.Default) {
    private val left = ArrayList<PlayUnit>()
    private var last: String? = null

    fun next(): PlayUnit? {
        if (units.isEmpty()) return null
        if (left.isEmpty()) left.addAll(units.shuffled(random))
        var index = left.lastIndex
        if (left.size > 1 && left[index].id == last) index = 0
        return left.removeAt(index).also { last = it.id }
    }
}
