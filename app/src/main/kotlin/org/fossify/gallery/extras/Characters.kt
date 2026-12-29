package org.fossify.gallery.extras

import android.content.Context
import org.fossify.gallery.extensions.config

/**
 * Which tags are names of characters. The AI knows many of them. An own word is one too when it is made of a character, or when a
 * banned name of a character stands for it. The owner has the last word: [chosen] are characters and [refused] are not.
 */
class Characters(library: List<LibraryTag>, recipes: List<RecipePart>, banned: Set<String>, private val chosen: Set<String>, private val refused: Set<String>) {
    private val known = library.filter { it.isCharacter }.mapTo(HashSet()) { it.tag }
    private val words = library.filter { !it.isCharacter }.mapTo(HashSet()) { it.tag }
    private val own = recipes.filter { it.kind == PART_NEEDED }.groupBy({ it.tag }, { it.part }).flatMap { (tag, parts) ->
        val isOtherName = tag in banned && tag in known && parts.size == 1
        if (isOtherName) parts else if (parts.any { it in known }) listOf(tag) else emptyList()
    }.filterTo(HashSet()) { it !in words }

    operator fun contains(tag: String) = tag in chosen || tag !in refused && (tag in known || tag in own)

    companion object {
        fun of(context: Context): Characters {
            val dao = Extras.dao(context)
            return Characters(Library.read(context), dao.recipes(), dao.bannedTags().toSet(), context.config.characterTags, context.config.notCharacterTags)
        }

        private const val MOST_OFFERED = 8

        /**
         * Characters the AI knows that an own [tag] may stand for: "ahri" is "ahri (league of legends)" and "miku" is "hatsune miku".
         * None when the tag is tied to one already.
         */
        fun namedLike(tag: String, library: List<LibraryTag>, recipes: List<RecipePart>): List<String> {
            val known = library.filter { it.isCharacter }
            val names = known.mapTo(HashSet()) { it.tag }
            if (tag in names || recipes.any { it.kind != PART_BANNED && (it.tag == tag && it.part in names || it.part == tag && it.tag in names) }) return emptyList()
            // those that mean another tag of the owner already
            val taken = recipes.mapTo(HashSet()) { it.tag }
            val words = tag.split(' ').filter { it.isNotEmpty() }
            val (same, longer) = known.filter { it.tag !in taken && it.tag.split(' ', '(', ')').containsAll(words) }.partition { it.tag.substringBefore(" (") == tag }
            return (same.sortedByDescending { it.pictures } + longer.sortedByDescending { it.pictures }).take(MOST_OFFERED).map { it.tag }
        }

        /**
         * From now on the AI gives [tag] where it sees [character]. The long name goes away as a banned other name, unless the owner
         * uses it himself, then both stay.
         */
        fun tie(context: Context, tag: String, character: String) {
            val dao = Extras.dao(context)
            if (character in dao.mainTags()) {
                dao.saveRecipe(tag, dao.recipes().filter { it.tag == tag } + RecipePart(tag, character, PART_NEEDED))
            } else {
                dao.saveRecipe(character, listOf(RecipePart(character, tag, PART_NEEDED)))
                Extras.removeTag(context, character)
            }
        }
    }
}
