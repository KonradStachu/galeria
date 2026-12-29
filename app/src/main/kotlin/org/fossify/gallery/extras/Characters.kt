package org.fossify.gallery.extras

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
}
