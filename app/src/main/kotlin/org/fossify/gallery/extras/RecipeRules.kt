package org.fossify.gallery.extras

/** "katana", "female/male" (one is enough) or "-knight" (must not be there). */
data class RecipeRule(val words: List<String>, val isBanned: Boolean = false) {
    val label get() = (if (isBanned) "\u2212 " else "") + words.joinToString(" / ")

    /** As it is typed. */
    val text get() = (if (isBanned) "-" else "") + words.joinToString("/")
}

fun parseRule(text: String): RecipeRule? {
    val raw = text.trim()
    val isBanned = raw.startsWith("-") || raw.startsWith("\u2212")
    val words = raw.trimStart('-', '\u2212', '+', ' ').split('/').map(::partName).filter { it.isNotEmpty() }.distinct()
    return if (words.isEmpty()) null else RecipeRule(words, isBanned)
}

/** The model knows only the American spelling. */
fun partName(raw: String) = cleanTag(raw).replace("armour", "armor").replace("coloured", "colored")

fun rulesOf(parts: List<RecipePart>): List<RecipeRule> =
    parts.filter { it.kind == PART_NEEDED }.map { RecipeRule(listOf(it.part)) } +
        parts.filter { it.kind == PART_EITHER }.groupBy { it.grp }.values.map { group -> RecipeRule(group.map { it.part }) } +
        parts.filter { it.kind == PART_BANNED }.map { RecipeRule(listOf(it.part), isBanned = true) }

fun partsOf(tag: String, rules: List<RecipeRule>): List<RecipePart> = rules.flatMapIndexed { i, rule ->
    rule.words.map { RecipePart(tag, it, if (rule.isBanned) PART_BANNED else if (rule.words.size > 1) PART_EITHER else PART_NEEDED, i) }
}

/**
 * Tags with a part that has a word beginning with [typed]. Not anywhere inside it, or "male" would bring everything made of
 * "female". Those where it must not be there come with [isBanned].
 */
fun tagsMadeWith(recipes: List<RecipePart>, typed: String, isBanned: Boolean = false): Set<String> =
    if (typed.isEmpty()) emptySet() else recipes.filter { (it.kind == PART_BANNED) == isBanned && (it.part.startsWith(typed) || " $typed" in it.part || "($typed" in it.part) }.mapTo(HashSet()) { it.tag }

/** What the tag [named] is made of, also what must not be there. */
fun partsOfTag(recipes: List<RecipePart>, named: String): Set<String> = recipes.filter { it.tag == named }.sortedBy { it.kind == PART_BANNED }.mapTo(LinkedHashSet()) { it.part }

/** "japanese armor + katana + female / male \u2212 knight" */
fun recipeText(parts: List<RecipePart>): String {
    val (banned, wanted) = rulesOf(parts).partition { it.isBanned }
    return (listOf(wanted.joinToString(" + ") { it.label }) + banned.map { it.label }).filter { it.isNotEmpty() }.joinToString(" ")
}
