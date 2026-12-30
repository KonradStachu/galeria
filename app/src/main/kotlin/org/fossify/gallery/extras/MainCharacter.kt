package org.fossify.gallery.extras

import android.content.Context
import java.io.File

/** Which names of characters mean the same one, or one that belongs with it: a costume, another name, an own tag made of it. */
class Kin(private val characters: Characters, recipes: List<RecipePart>) {
    private val partsOf = recipes.filter { it.kind != PART_BANNED }.groupBy({ it.tag }, { it.part })
    private val families = HashMap<String, Set<String>>()

    private fun familyOf(tag: String) = families.getOrPut(tag) {
        val all = linkedSetOf(tag)
        val left = ArrayDeque(listOf(tag))
        while (left.isNotEmpty()) partsOf[left.removeFirst()].orEmpty().filter { it in characters && all.add(it) }.forEach(left::add)
        all
    }

    fun isSame(a: String, b: String): Boolean {
        if (a == b || familyOf(a).any(familyOf(b)::contains)) return true
        // "ahri (league of legends)" and "star guardian ahri"
        val (one, other) = listOf(a, b).map { it.substringBefore(" (").split(' ').toSet() }
        return one.containsAll(other) || other.containsAll(one)
    }
}

/**
 * The character a photo is about, under all its names, from how [sure] each one is. In a [isCrowd] also others, as long as they are
 * nearly as sure.
 */
fun mainCharacters(sure: Map<String, Float>, isCrowd: Boolean, isSame: (String, String) -> Boolean): Set<String> {
    val left = sure.keys.sortedByDescending(sure::getValue).toMutableList()
    val best = left.firstOrNull()?.let(sure::getValue) ?: return emptySet()
    val kept = LinkedHashSet<String>()
    while (left.isNotEmpty()) {
        val first = left.removeAt(0)
        if (kept.isNotEmpty() && (!isCrowd || sure.getValue(first) < best - EQUALS)) break
        val group = ArrayDeque(listOf(first))
        while (group.isNotEmpty()) {
            val now = group.removeFirst()
            kept.add(now)
            left.filter { isSame(now, it) }.forEach {
                left.remove(it)
                group.add(it)
            }
        }
    }
    return kept
}

private const val EQUALS = 0.1f

/**
 * Characters seen on a photo that is about another one. They may well be there, so a photo without such a tag must not teach that
 * they are not, even after the owner has approved it.
 */
object PassedOver {
    private fun file(context: Context) = File(context.filesDir, "agent_passed_over.txt")

    private fun read(context: Context) = file(context).takeIf { it.exists() }?.readLines().orEmpty().filter { '\t' in it }

    /** What was known about [keys], for all tags or [only] some, is replaced with [gone]. */
    @Synchronized
    fun replace(context: Context, keys: Set<String>, only: Set<String>?, gone: List<TagRow>) {
        val rest = read(context).filterNot { it.substringBefore('\t') in keys && (only == null || it.substringAfter('\t') in only) }
        file(context).writeText((rest + gone.map { "${it.ckey}\t${it.tag}" }).distinct().joinToString("\n"))
    }

    /** Keys of photos by tag. */
    @Synchronized
    fun all(context: Context): Map<String, Set<String>> = read(context).groupBy({ it.substringAfter('\t') }, { it.substringBefore('\t') }).mapValues { it.value.toSet() }
}
