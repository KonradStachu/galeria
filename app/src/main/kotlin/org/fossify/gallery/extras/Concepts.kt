package org.fossify.gallery.extras

/** How sure the model is of a tag, from what it saw in one photo ("tag number" to 0..1). */
typealias Meaning = (Map<Int, Float>) -> Float

/**
 * The owner's words for things the model calls differently ("male") or only knows by parts ("half human").
 * These are given from the first run on. Examples tagged by hand bend them, like any other tag the model knows.
 * The owner's own [recipes] put new words together from others.
 */
class Concepts(vocabulary: List<KnownTag>, recipes: List<RecipePart> = emptyList()) {
    private val recipeOf = recipes.groupBy { it.tag }

    // numbers of parts the owner has put on a photo by hand, below those of the model
    private val partNumbers = recipes.map { it.part }.distinct().withIndex().associate { it.value to -1 - it.index }
    private val byName = vocabulary.associate { it.name to it.index }

    private fun any(vararg names: String): Meaning = anyOf(names.mapNotNull(byName::get))

    private fun anyOf(indices: List<Int>): Meaning = { seen -> indices.maxOfOrNull { seen[it] ?: 0f } ?: 0f }

    private fun both(a: Meaning, b: Meaning): Meaning = { minOf(a(it), b(it)) }

    private val female = any("1girl", "2girls", "3girls", "4girls", "5girls", "6+girls", "multiple girls", "mature female", "old woman", "furry female", "monster girl")
    private val male = any("1boy", "2boys", "3boys", "4boys", "5boys", "6+boys", "multiple boys", "male focus", "mature male", "old man", "furry male", "monster boy")

    private val halfAnimal: Meaning = run {
        val ears = any("animal ears", "cat ears", "dog ears", "fox ears", "wolf ears", "rabbit ears")
        val fake = any("fake animal ears")
        val whole = any(
            "centaur", "taur", "lamia", "harpy", "arachne", "mermaid", "merman", "minotaur", "werewolf", "scylla", "kitsune",
            "monster girl", "monster boy", "furry", "furry male", "furry female", "body fur", "snout",
            *listOf("cat", "dog", "fox", "wolf", "horse", "cow", "rabbit", "tiger", "bear", "sheep", "goat", "bird", "bat", "fish", "shark", "spider", "moth", "dragon")
                .flatMap { listOf("$it girl", "$it boy") }.toTypedArray()
        );
        { seen -> maxOf(whole(seen), ears(seen) * (1 - fake(seen))) }
    }
    private val notHuman: Meaning = any(
        "elf", "dark elf", "goblin", "orc", "monster", "demon", "demon girl", "demon boy", "robot", "humanoid robot", "skeleton", "zombie", "angel", "fairy", "slime girl", "cyclops"
    ).let { others -> { seen -> maxOf(others(seen), halfAnimal(seen)) } }
    private val human: Meaning = run {
        val alone = any("solo")
        val furry = any("furry")
        val pair = any("furry with furry")
        // rare, so the model is seldom sure of it
        val mixed = any("furry with non-furry")
        val onlyFurry: Meaning = { maxOf(pair(it), furry(it) * (1 - minOf(1f, 3 * mixed(it)))) }
        val person: Meaning = { maxOf(male(it), female(it)) };
        // next to a monster there may well stand a human, but somebody alone is either one or the other
        { seen -> person(seen) * (1 - maxOf(notHuman(seen) * alone(seen), onlyFurry(seen))) }
    }

    private val own: Map<String, Meaning> = mapOf(
        "male" to male,
        "female" to female,
        "human" to human,
        "human male" to both(human, male),
        "human female" to both(human, female),
        "half human" to halfAnimal,
        "half human male" to both(halfAnimal, male),
        "half human female" to both(halfAnimal, female),
        "monster" to any("monster", "eldritch abomination", "goblin", "orc", "minotaur", "werewolf", "demon", "zombie", "cyclops", "giant monster"),
        "wolf" to any("wolf"),
        "dog" to any("dog", "puppy"),
        "elf" to any("elf", "dark elf"),
        "child" to any("child", "baby"),
        "centaur" to any("centaur"),
        "goblin" to any("goblin"),
        LEAGUE to anyOf(vocabulary.filter { it.name.endsWith("($LEAGUE)") }.map { it.index })
    )

    /** Given even before the owner uses them. */
    val names get() = own.keys

    /** Null for a word the model has never heard of, which it can only learn from examples. */
    fun meaningOf(tag: String): Meaning? = meaningOf(tag, emptySet())

    private fun meaningOf(tag: String, asked: Set<String>): Meaning? {
        val alone = plainMeaning(tag)
        val parts = recipeOf[tag]?.takeIf { tag !in asked } ?: return alone
        fun of(kind: Int) = parts.filter { it.kind == kind }.map { partMeaning(it.part, asked + tag) }
        val either: List<Meaning> = parts.filter { it.kind == PART_EITHER }.groupBy({ it.grp }, { partMeaning(it.part, asked + tag) }).values
            .map { group -> { seen -> group.maxOf { it(seen) } } }
        val needed = of(PART_NEEDED) + either
        val banned = of(PART_BANNED)
        if (needed.isEmpty() && alone == null) return null
        return { seen ->
            // what the model itself knows about the word still counts
            val whole = if (needed.isEmpty()) 0f else needed.minOf { it(seen) }
            minOf(maxOf(alone?.invoke(seen) ?: 0f, whole), 1 - (banned.maxOfOrNull { it(seen) } ?: 0f))
        }
    }

    /** A part tagged by hand is certain, whatever the model sees. */
    private fun partMeaning(part: String, asked: Set<String>): Meaning {
        val number = partNumbers.getValue(part)
        val meaning = meaningOf(part, asked)
        return { seen -> seen[number] ?: meaning?.invoke(seen) ?: 0f }
    }

    /** What the model saw, with the parts that the owner put on the photo or took off it. */
    fun withOwnTags(guesses: Map<Int, Float>, own: Set<String>, refused: Set<String>): Map<Int, Float> {
        val sure = partNumbers.filterKeys { it in own || it in refused }
        return if (sure.isEmpty()) guesses else guesses + sure.entries.associate { it.value to if (it.key in own) 1f else 0f }
    }

    private fun plainMeaning(tag: String): Meaning? {
        val plain = tag.replace('-', ' ').replace('_', ' ')
        own[plain]?.let { return it }
        own[SAME[plain]]?.let { return it }
        return (byName[tag] ?: byName[tag.removeSuffix("s")])?.let { index -> { seen -> seen[index] ?: 0f } }
    }

    private companion object {
        const val LEAGUE = "league of legends"
        val SAME = mapOf(
            "man" to "male", "woman" to "female", "human man" to "human male", "human woman" to "human female", "male human" to "human male", "female human" to "human female",
            "males" to "male", "females" to "female", "humans" to "human", "monsters" to "monster", "wolves" to "wolf", "elves" to "elf",
            "children" to "child", "kid" to "child", "kids" to "child", "half human man" to "half human male", "half human woman" to "half human female", "lol" to LEAGUE
        )
    }
}
