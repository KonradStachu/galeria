package org.fossify.gallery.extras

import android.content.Context
import java.lang.ref.SoftReference

/** A word the agent knew before it saw any photo of the owner, learned from [pictures] others. Zero for those put together in the app. */
class LibraryTag(val tag: String, val pictures: Int, val isCharacter: Boolean)

/** All that the agent already knows, the most useful first. */
object Library {
    private var kept = SoftReference<List<LibraryTag>>(null)

    fun read(context: Context): List<LibraryTag> = kept.get() ?: load(context).also { kept = SoftReference(it) }

    private fun load(context: Context): List<LibraryTag> {
        val vocabulary = knownTags(context)
        val names = vocabulary.mapTo(HashSet()) { it.name }
        // words that say something about the picture before plain ones like "simple background"
        return Concepts(vocabulary).names.filter { it !in names }.map { LibraryTag(it, 0, false) } +
            vocabulary.drop(RecipeEditor.RATINGS).filter { it.name.isNotEmpty() }.sortedWith(compareByDescending<KnownTag> { it.canPropose }.thenByDescending { it.count })
                .map { LibraryTag(it.name, it.count, it.isCharacter) }
    }

    /** The word itself, then those that have it as a whole word, then those beginning with it, then those with a word beginning with it. */
    fun search(tags: List<LibraryTag>, typed: String): List<LibraryTag> {
        val whole = Regex("(^|[ (])" + Regex.escape(typed) + "($|[ )])")
        return tags.filter { it.tag.contains(typed) }.groupBy {
            when {
                it.tag == typed -> 0
                whole.containsMatchIn(it.tag) -> 1
                it.tag.startsWith(typed) -> 2
                " $typed" in it.tag || "($typed" in it.tag -> 3
                else -> 4
            }
        }.toSortedMap().values.flatten()
    }
}
