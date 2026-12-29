package org.fossify.gallery.extras

import android.content.Context
import java.util.BitSet

/** Rules for a tag worked out from the owner's photos: what those with the tag have in common and the others do not. */
object RecipeFinder {
    /** The rules fit [hits] of [examples] photos with the tag and [strangers] others. [isGuess] when the examples are the model's own. */
    class Found(val tag: String, val rules: List<RecipeRule>, val examples: Int, val hits: Int, val strangers: Int, val isGuess: Boolean)

    const val FEWEST = 5
    private const val SEEN_FROM = 0.35f
    private const val PAGE = 200

    /** Call it from a background thread. */
    fun find(context: Context, tags: List<String>): List<Found> {
        val dao = Extras.dao(context)
        val vocabulary = knownTags(context)
        val recipes = dao.recipes()
        val concepts = Concepts(vocabulary, recipes)
        val present = dao.allKeys().mapTo(HashSet()) { it.ckey }
        val own = dao.allTags().filter { it.source == TAG_FROM_USER && it.tag !in FILE_TAGS }.groupBy({ it.ckey }, { it.tag }).mapValues { it.value.toSet() }
        val refused = dao.rejected().groupBy({ it.ckey }, { it.tag }).mapValues { it.value.toSet() }

        // words the owner uses, and those of the model that say something about the picture
        val named = (dao.mainTags() + concepts.names).distinct().filter { it !in FILE_TAGS && !isOffLimits(it) }
        val seen = HashMap<String, BitSet>()
        val certain = tags.associateWith { BitSet() }
        val unlikely = tags.associateWith { BitSet() }
        val tagged = tags.associateWith { BitSet() }
        val denied = tags.associateWith { BitSet() }
        val lookedThrough = BitSet()
        val meanings = named.associateWith { concepts.meaningOf(it) }
        val asked = tags.associateWith { concepts.meaningOf(it) }
        var count = 0
        generateSequence(0) { it + PAGE }.map { dao.looks(it, PAGE) }.takeWhile { it.isNotEmpty() }.forEach { page ->
            page.filter { (it.ckey in present || it.ckey.startsWith("comic:")) && it.features.isNotEmpty() }.forEach { look ->
                val at = count++
                val here = own[look.ckey].orEmpty()
                val off = refused[look.ckey].orEmpty()
                val guesses = Agent.readGuesses(look.guesses)
                val all = concepts.withOwnTags(guesses, here, off)
                guesses.forEach { (index, sure) ->
                    val word = vocabulary.getOrNull(index)
                    if (word != null && sure >= SEEN_FROM && word.canPropose && !word.isCharacter && word.name !in off) seen.getOrPut(word.name) { BitSet() }.set(at)
                }
                named.forEach { name ->
                    if (name in here || (name !in off && (meanings[name]?.invoke(all) ?: 0f) >= SEEN_FROM)) seen.getOrPut(name) { BitSet() }.set(at)
                }
                if (here.isNotEmpty()) lookedThrough.set(at)
                tags.forEach { tag ->
                    val sure = asked[tag]?.invoke(all) ?: 0f
                    if (tag in here) tagged.getValue(tag).set(at)
                    if (tag in off) denied.getValue(tag).set(at)
                    if (sure >= 0.5f && tag !in off) certain.getValue(tag).set(at)
                    if (sure < 0.2f && tag !in here) unlikely.getValue(tag).set(at)
                }
            }
        }

        return tags.map { tag ->
            val byHand = tagged.getValue(tag)
            val isGuess = byHand.cardinality() < FEWEST
            val yes = if (isGuess) certain.getValue(tag) else byHand
            if (yes.cardinality() < FEWEST) return@map Found(tag, emptyList(), byHand.cardinality(), 0, 0, isGuess)
            val no = if (isGuess) unlikely.getValue(tag) else {
                // only the photos the owner went through are known not to have it
                val without = (lookedThrough.clone() as BitSet).apply { andNot(yes) }
                if (without.cardinality() >= 30) without else BitSet().apply { set(0, count); andNot(yes) }
            }
            no.or(denied.getValue(tag))
            no.andNot(yes)
            val closed = RecipeEditor.madeOf(tag, recipes)
            val words = seen.filterKeys { word -> word !in closed && tag !in word && !(word in tag && word in named) }
            combine(tag, yes, no, words, isGuess)
        }
    }

    /** Takes the rule that helps most, then the next one, as long as it is worth it. */
    internal fun combine(tag: String, yes: BitSet, no: BitSet, words: Map<String, BitSet>, isGuess: Boolean = false): Found {
        val total = yes.cardinality()
        var fits = (yes.clone() as BitSet).apply { or(no) }
        fun both(a: BitSet, b: BitSet) = (a.clone() as BitSet).apply { and(b) }
        fun without(a: BitSet, b: BitSet) = (a.clone() as BitSet).apply { andNot(b) }
        fun count(a: BitSet, b: BitSet) = both(a, b).cardinality()
        fun value(set: BitSet): Double {
            val hits = count(set, yes)
            return if (hits == 0) 0.0 else 2.0 * hits / (total + set.cardinality())
        }

        val inYes = words.mapValues { count(it.value, yes).toDouble() / total }
        val inNo = words.mapValues { count(it.value, no).toDouble() / maxOf(1, no.cardinality()) }
        val typical = words.keys.filter { inYes.getValue(it) >= 0.08 && inYes.getValue(it) >= 2 * inNo.getValue(it) }.sorted()
        val foreign = words.keys.filter { inYes.getValue(it) <= 0.02 && inNo.getValue(it) >= 0.02 }.sorted()
        val rules = ArrayList<RecipeRule>()
        while (rules.size < 6) {
            val used = rules.flatMap { it.words }.toSet()
            val tries = ArrayList<Pair<RecipeRule, BitSet>>()
            if (rules.count { !it.isBanned && it.words.size == 1 } < 3) {
                typical.filter { it !in used && inYes.getValue(it) >= 0.6 }.forEach { tries.add(RecipeRule(listOf(it)) to both(fits, words.getValue(it))) }
            }
            if (rules.count { it.words.size > 1 } < 2) {
                val group = ArrayList<String>()
                var union = BitSet()
                while (group.size < 4) {
                    val best = typical.filter { it !in used && it !in group }.map { it to (union.clone() as BitSet).apply { or(words.getValue(it)) } }
                        .maxByOrNull { value(both(fits, it.second)) } ?: break
                    if (value(both(fits, best.second)) < value(both(fits, union)) + 0.01) break
                    group.add(best.first)
                    union = best.second
                }
                if (group.size > 1) tries.add(RecipeRule(group) to both(fits, union))
            }
            if (rules.isNotEmpty() && rules.count { it.isBanned } < 3) {
                foreign.filter { it !in used }.forEach { tries.add(RecipeRule(listOf(it), true) to without(fits, words.getValue(it))) }
            }
            // a simpler rule wins unless the other one is clearly better, and most of the examples must stay
            val best = tries.filter { count(it.second, yes) >= total * 0.6 }.maxByOrNull { value(it.second) - 0.01 * it.first.words.size } ?: break
            if (value(best.second) < value(fits) + 0.01) break
            rules.add(best.first)
            fits = best.second
        }
        return Found(tag, rules, total, if (rules.isEmpty()) 0 else count(fits, yes), if (rules.isEmpty()) 0 else count(fits, no), isGuess)
    }
}
