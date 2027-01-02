package org.fossify.gallery.extras

/** How sure the model is of a tag, from what it saw in one photo ("tag number" to 0..1). */
typealias Meaning = (Map<Int, Float>) -> Float

/**
 * The owner's words for things the model calls differently ("male") or only knows by parts ("half human").
 * These are given from the first run on. Examples tagged by hand bend them, like any other tag the model knows.
 * The owner's own [recipes] put new words together from others.
 */
class Concepts(vocabulary: List<KnownTag>, recipes: List<RecipePart> = emptyList(), banned: Set<String> = emptySet()) {
    // a banned word that has one of the owner's tags among its parts is another name for it: seen, but the owner's tag is given
    private val otherNames = recipes.filter { it.kind == PART_NEEDED && it.tag in banned }.let { names ->
        names.map { it.part }.distinct().associateWith { (RecipeEditor.madeOf(it, names) - it).toList() }
    }

    // "dog girl" with "monster girl", which can be a dog girl or a cat girl: that says what comes along, not how to tell a dog girl
    private val recipeOf = run {
        val above = recipes.map { it.tag }.distinct().associateWith { tag ->
            RecipeEditor.madeOf(tag, recipes.filter { it.kind != PART_BANNED }) - RecipeEditor.madeOf(tag, recipes.filter { it.kind == PART_NEEDED })
        }
        recipes.filter { it.kind != PART_NEEDED || it.part !in above.getValue(it.tag) }.groupBy { it.tag }
    }

    // numbers of parts the owner has put on a photo by hand, below those of the model
    private val partNumbers = recipes.map { it.part }.distinct().withIndex().associate { it.value to -1 - it.index }
    private val byName = vocabulary.associate { it.name to it.index }
    private val characterNames = vocabulary.filter { it.isCharacter && it.name.isNotEmpty() }.mapTo(HashSet()) { it.name }

    private fun any(vararg names: String): Meaning = anyOf(names.mapNotNull(byName::get))

    private fun anyOf(indices: List<Int>): Meaning = { seen -> indices.maxOfOrNull { seen[it] ?: 0f } ?: 0f }

    private fun both(a: Meaning, b: Meaning): Meaning = { minOf(a(it), b(it)) }

    private val female = any("1girl", "2girls", "3girls", "4girls", "5girls", "6+girls", "multiple girls", "mature female", "old woman", "furry female", "monster girl")
    private val male = any("1boy", "2boys", "3boys", "4boys", "5boys", "6+boys", "multiple boys", "male focus", "mature male", "old man", "furry male", "monster boy")

    /** More than one person, judged by the model. */
    val crowd: Meaning = run {
        val many = any("2girls", "3girls", "4girls", "5girls", "6+girls", "multiple girls", "2boys", "3boys", "4boys", "5boys", "6+boys", "multiple boys")
        val alone = any("solo");
        { seen -> maxOf(many(seen), minOf(female(seen), male(seen))) * (1 - alone(seen)) }
    }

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

    // the detector knows drawings only, and takes every fifth photograph for a generated one
    private val madeByAi: Meaning = any("realistic", "photorealistic", "photo background").let { photo ->
        { seen -> if (photo(seen) >= 0.2f) 0f else seen[MADE_BY_AI_NUMBER] ?: 0f }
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
        MADE_BY_AI to madeByAi,
        LEAGUE to anyOf(vocabulary.filter { it.name.endsWith("($LEAGUE)") }.map { it.index })
    )

    /** Given even before the owner uses them. */
    val names get() = own.keys

    /** The model has learned this very character, maybe under another name. */
    private fun isNamed(tag: String) = (listOf(tag) + otherNames[tag].orEmpty()).any { it in characterNames || it.replace('-', ' ').replace('_', ' ') in characterNames }

    /** Whether the model can tell this character by a name, its own or that of a part. If not, only examples can show who it is. */
    fun knowsCharacter(tag: String): Boolean {
        val done = HashSet<String>()
        fun isKnown(one: String): Boolean = done.add(one) && (isNamed(one) || recipeOf[one].orEmpty().any { it.kind != PART_BANNED && isKnown(it.part) })
        return isKnown(tag)
    }

    /** Null for a word the model has never heard of, which it can only learn from examples. */
    fun meaningOf(tag: String): Meaning? = meaningOf(tag, emptySet())

    /**
     * Tags may forbid each other, or a special kind of themselves ("ronin" without "old ronin"). What was [asked] on the way is
     * left out then: a forbidden tag is on the photo when everything else about it is.
     */
    private fun meaningOf(tag: String, asked: Set<String>, isForbidden: Boolean = false): Meaning? {
        val alone = plainMeaning(tag)
        val parts = recipeOf[tag]?.takeIf { tag !in asked } ?: return alone
        val all = asked + tag
        val either: List<Meaning> = parts.filter { it.kind == PART_EITHER }.groupBy({ it.grp }, { it.part }).values
            .filter { group -> !isForbidden || group.none { it in all } }
            .map { group -> group.map { partMeaning(it, all, isForbidden) } }
            .map { group -> { seen -> group.maxOf { it(seen) } } }
        val needed = parts.filter { it.kind == PART_NEEDED && !(isForbidden && it.part in all) }.map { partMeaning(it.part, all, isForbidden) } + either
        val banned = parts.filter { it.kind == PART_BANNED && it.part !in all }.map { partMeaning(it.part, all, true) }
        if (needed.isEmpty() && alone == null) return null
        // many have fox ears: that comes along with a character the model knows by name, but does not tell who it is
        val isOnlyLooks = alone != null && isNamed(tag) && parts.none { it.kind != PART_BANNED && knowsCharacter(it.part) }
        return { seen ->
            // what the model itself knows about the word still counts
            val whole = if (needed.isEmpty() || isOnlyLooks) 0f else needed.minOf { it(seen) }
            minOf(maxOf(alone?.invoke(seen) ?: 0f, whole), 1 - (banned.maxOfOrNull { it(seen) } ?: 0f))
        }
    }

    /**
     * Whether something that must not be there is on the photo. It keeps the tag away also when the word itself was learned from
     * examples only. Null when nothing is forbidden.
     */
    fun vetoOf(tag: String): ((Map<Int, Float>) -> Boolean)? {
        val banned = recipeOf[tag].orEmpty().filter { it.kind == PART_BANNED }.map { partMeaning(it.part, setOf(tag), true) }
        return if (banned.isEmpty()) null else { seen -> banned.any { it(seen) >= 0.5f } }
    }

    private class Requirement(val parts: List<Pair<String, Meaning>>, val least: Float)

    private val requirements = java.util.concurrent.ConcurrentHashMap<String, List<Requirement>>()

    /**
     * Whether what the tag is made of is on the photo, and of each "one is enough" group at least one. However sure the agent is of
     * the tag itself, it is not given without that. [isThere] knows parts that have been found in another way, such as those
     * learned from examples only.
     */
    fun hasParts(tag: String, seen: Map<Int, Float>, isThere: (String) -> Boolean): Boolean = requirements.getOrPut(tag) {
        val parts = recipeOf[tag].orEmpty().filter { it.part != tag }
        fun of(part: String) = part to partMeaning(part, setOf(tag), false)
        // a character known by name can be seen from behind, and then the ears are not
        val needed = if (isNamed(tag)) emptyList() else parts.filter { it.kind == PART_NEEDED }.map { Requirement(listOf(of(it.part)), HARDLY) }
        needed + parts.filter { it.kind == PART_EITHER }.groupBy({ it.grp }, { it.part }).values.map { group -> Requirement(group.map(::of), SEEN) }
    }.all { one -> one.parts.any { (part, meaning) -> isThere(part) || meaning(seen) >= one.least } }

    /** Forbidden words that can only be learned from examples, so nothing in a single photo tells whether they are there. */
    fun strangersIn(tag: String) = recipeOf[tag].orEmpty().filter { it.kind == PART_BANNED && meaningOf(it.part) == null }.map { it.part }

    /** A part tagged by hand is certain, whatever the model sees. */
    private fun partMeaning(part: String, asked: Set<String>, isForbidden: Boolean): Meaning {
        val number = partNumbers.getValue(part)
        val meaning = meaningOf(part, asked, isForbidden)
        return { seen -> seen[number] ?: meaning?.invoke(seen) ?: 0f }
    }

    /** What the model saw, with the parts that the owner put on the photo or took off it. */
    fun withOwnTags(guesses: Map<Int, Float>, own: Set<String>, refused: Set<String>): Map<Int, Float> {
        val sure = partNumbers.filterKeys { it in own || it in refused }
        return if (sure.isEmpty()) guesses else guesses + sure.entries.associate { it.value to if (it.key in own) 1f else 0f }
    }

    private fun plainMeaning(tag: String): Meaning? {
        val all = (listOf(tag) + otherNames[tag].orEmpty()).mapNotNull(::meaningOfWord)
        return if (all.size < 2) all.firstOrNull() else { seen -> all.maxOf { it(seen) } }
    }

    private fun meaningOfWord(tag: String): Meaning? {
        val plain = tag.replace('-', ' ').replace('_', ' ')
        own[plain]?.let { return it }
        own[SAME[plain]]?.let { return it }
        return (byName[tag] ?: byName[tag.removeSuffix("s")])?.let { index -> { seen -> seen[index] ?: 0f } }
    }

    companion object {
        /** With everything the owner has said about the words. */
        fun of(vocabulary: List<KnownTag>, dao: ExtrasDao) = Concepts(vocabulary, dao.recipes(), dao.bannedTags().toSet())

        /** Without those of banned own words, whose recipes are only kept for later. */
        fun partsInUse(vocabulary: List<KnownTag>, recipes: List<RecipePart>, banned: Set<String>): Set<String> {
            val parts = recipes.mapTo(HashSet()) { it.part }
            val plain = Concepts(vocabulary)
            return recipes.filter { it.tag !in banned || it.tag in parts || plain.meaningOf(it.tag) != null }.mapTo(HashSet()) { it.part }
        }

        /** Another word for [MADE_BY_AI], or that one itself. */
        fun isMadeByAi(tag: String) = tag.replace('-', ' ').replace('_', ' ').let { it == MADE_BY_AI || SAME[it] == MADE_BY_AI }

        private const val SEEN = 0.35f

        // a part that has to be there together with others may be half hidden
        private const val HARDLY = 0.2f
        private const val LEAGUE = "league of legends"
        private val SAME = mapOf(
            "man" to "male", "woman" to "female", "human man" to "human male", "human woman" to "human female", "male human" to "human male", "female human" to "human female",
            "males" to "male", "females" to "female", "humans" to "human", "monsters" to "monster", "wolves" to "wolf", "elves" to "elf",
            "children" to "child", "kid" to "child", "kids" to "child", "half human man" to "half human male", "half human woman" to "half human female", "lol" to LEAGUE,
            "ai" to MADE_BY_AI, "ai art" to MADE_BY_AI, "ai generated image" to MADE_BY_AI, "made by ai" to MADE_BY_AI, "wygenerowane przez ai" to MADE_BY_AI
        )
    }
}
