package org.fossify.gallery.extras

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/** One lesson: [x] is what the model saw, [prior] how sure it was of this tag itself, [isYes] what the owner says. */
class Example(val x: FloatArray, val prior: Float, val isYes: Boolean, val weight: Float = 1f, val key: String = "")

/**
 * Recognises a single tag. For a tag the model knows, learning starts from the model's own opinion and only bends it.
 * For a made-up tag it starts from nothing, so it needs examples.
 */
class TagRule(private val w: FloatArray, private val trust: Float, private val bias: Float, val threshold: Float) {
    fun score(x: FloatArray, prior: Float) = dot(w, x) * SCALE + trust * prior + bias

    companion object {
        const val SCALE = 4f
        const val MIN_EXAMPLES = 5

        /** A tag the model sees no trace of. */
        val KNOWN_DOUBT get() = logit(0.05f) - logit(KNOWN_FROM)

        /** One character is easily taken for another, so a name has to be 75% sure. */
        val KNOWN_CHARACTER get() = logit(0.75f) - logit(KNOWN_FROM)

        /** The model's opinion alone. */
        fun known() = TagRule(FloatArray(0), 1f, -logit(KNOWN_FROM), 0f)
    }
}

private const val KNOWN_FROM = 0.35f
private const val STEPS = 150

fun logit(p: Float): Float = p.coerceIn(0.02f, 0.98f).let { ln(it / (1 - it)) }

fun dot(a: FloatArray, b: FloatArray): Float {
    // a processor adds several numbers at once, but only when they do not wait for each other
    var s0 = 0f
    var s1 = 0f
    var s2 = 0f
    var s3 = 0f
    val even = a.size and 3.inv()
    var i = 0
    while (i < even) {
        s0 += a[i] * b[i]
        s1 += a[i + 1] * b[i + 1]
        s2 += a[i + 2] * b[i + 2]
        s3 += a[i + 3] * b[i + 3]
        i += 4
    }
    var sum = s0 + s1 + (s2 + s3)
    while (i < a.size) {
        sum += a[i] * b[i]
        i++
    }
    return sum
}

/**
 * Examples with a weight below 1 come from photos nobody has tagged yet. Some of them do show the tag, so those that look
 * like the real examples are left out before the final lesson.
 */
fun learnTag(all: List<Example>, isKnown: Boolean): TagRule = studyTag(all, isKnown).rule

/**
 * [unseen] are the scores of all examples from rules that have not seen them. Below [doubt] a photo looks like
 * those without the tag, above [belongs] like those with it. Unlike the threshold of the rule, that one can be reached by a photo
 * the owner has already looked at.
 */
class TagStudy(val rule: TagRule, val unseen: FloatArray, val doubt: Float, val belongs: Float) {
    /** For characters: more than just enough, but not as much as three of four examples have, or many right photos would be left out. */
    val halfway get() = (rule.threshold + maxOf(rule.threshold, belongs)) / 2
}

/** [isStrict] for a tag that must not be mistaken for anything the owner has already said no to. */
fun studyTag(all: List<Example>, isKnown: Boolean, isStrict: Boolean = !isKnown): TagStudy {
    val first = unseenScores(all, isKnown)
    val typical = all.indices.filter { all[it].isYes }.map { first[it] }.sorted().let { it[it.size / 4] }
    val examples = all.filterIndexed { i, e -> e.weight >= 1f || first[i] < typical }
    val scores = if (examples.size == all.size) first else unseenScores(examples, isKnown)

    val yes = examples.count { it.isYes }
    val order = examples.indices.sortedByDescending { scores[it] }
    var right = 0f
    var wrong = 0f
    var best = -1f
    var threshold = Float.MAX_VALUE
    order.forEachIndexed { at, i ->
        if (examples[i].isYes) right++ else wrong += examples[i].weight
        val precision = right / (right + wrong + 1)
        val recall = right / yes
        // being right counts more than finding everything
        val value = 1.25f * precision * recall / (0.25f * precision + recall + 1e-6f)
        if (value > best) {
            best = value
            threshold = order.getOrNull(at + 1)?.let { (scores[i] + scores[it]) / 2 } ?: scores[i]
        }
    }
    val belongs = maxOf(threshold, typical)
    // a made-up tag has nothing but these examples behind it, so it must beat every sure counterexample
    if (isStrict) examples.indices.filter { !examples[it].isYes && examples[it].weight >= 1f }.maxOfOrNull { scores[it] }?.let { threshold = maxOf(threshold, it) }
    val without = all.indices.filter { !all[it].isYes }
    val looked = without.filter { all[it].weight >= 1f }.ifEmpty { without }.map { first[it] }.sorted()
    // where the tag is easy to tell, everything below nearly all of its photos is suspicious, not only what looks like most of the others
    val lowest = all.indices.filter { all[it].isYes }.map { first[it] }.sorted().let { it[it.size / 20] }
    val doubt = if (looked.size < 5) -Float.MAX_VALUE else maxOf(minOf(looked[looked.size * 3 / 4], threshold), minOf(looked[looked.size * 19 / 20], lowest))
    return TagStudy(fit(examples, isKnown, threshold), first, doubt, belongs)
}

/** Every example is judged by a rule that has not seen it, that shows how sure is sure enough. */
private fun unseenScores(examples: List<Example>, isKnown: Boolean): FloatArray {
    val folds = 5
    val seen = intArrayOf(0, 0)
    val fold = IntArray(examples.size) { seen[if (examples[it].isYes) 1 else 0]++ % folds }
    val rules = fitAll(examples, isKnown, 0f, fold, folds)
    return FloatArray(examples.size) { i -> rules[fold[i]].score(examples[i].x, examples[i].prior) }
}

/** The quick way, in C++. Not on every processor, and not in tests, where the slow one gives the same. */
internal object NativeLearner {
    val isThere = try {
        System.loadLibrary("learner")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic
    external fun fit(x: FloatArray, prior: FloatArray, weight: FloatArray, isYes: BooleanArray, fold: IntArray, count: Int, trust: Float, bias: Float, steps: Int, scale: Float): FloatArray?
}

/** [count] rules, each learned from all examples but those of its own [fold]. */
private fun fitAll(examples: List<Example>, isKnown: Boolean, threshold: Float, fold: IntArray, count: Int): List<TagRule> {
    val size = examples.first().x.size
    val all = if (!NativeLearner.isThere) null else {
        val x = FloatArray(examples.size * size)
        examples.forEachIndexed { i, e -> e.x.copyInto(x, i * size) }
        NativeLearner.fit(
            x, FloatArray(examples.size) { examples[it].prior }, FloatArray(examples.size) { examples[it].weight }, BooleanArray(examples.size) { examples[it].isYes }, fold, count,
            if (isKnown) 1f else 0f, if (isKnown) -logit(KNOWN_FROM) else -1f, STEPS, TagRule.SCALE
        )
    }
    if (all == null) return List(count) { k -> fitSlowly(examples.filterIndexed { i, _ -> fold[i] != k }, isKnown, threshold) }
    return List(count) { k -> (k * (size + 2)).let { from -> TagRule(all.copyOfRange(from, from + size), all[from + size], all[from + size + 1], threshold) } }
}

private fun fit(examples: List<Example>, isKnown: Boolean, threshold: Float) = fitAll(examples, isKnown, threshold, IntArray(examples.size) { -1 }, 1)[0]

/** Logistic regression, pulled towards the starting point. */
private fun fitSlowly(examples: List<Example>, isKnown: Boolean, threshold: Float): TagRule {
    val size = examples.first().x.size
    val w = FloatArray(size)
    val trust0 = if (isKnown) 1f else 0f
    val bias0 = if (isKnown) -logit(KNOWN_FROM) else -1f
    var trust = trust0
    var bias = bias0
    val yes = examples.filter { it.isYes }.sumOf { it.weight.toDouble() }.toFloat().coerceAtLeast(1e-6f)
    val no = examples.filter { !it.isYes }.sumOf { it.weight.toDouble() }.toFloat().coerceAtLeast(1e-6f)
    val slope = FloatArray(size)
    repeat(STEPS) {
        slope.fill(0f)
        var forTrust = 0f
        var forBias = 0f
        for (e in examples) {
            val p = 1 / (1 + exp(-(dot(w, e.x) * TagRule.SCALE + trust * e.prior + bias)))
            // few examples of a tag weigh as much as the many without it
            val error = (p - if (e.isYes) 1f else 0f) * e.weight * 0.5f / (if (e.isYes) yes else no)
            if (abs(error) < 1e-7f) continue
            for (i in 0 until size) slope[i] += error * e.x[i]
            forTrust += error * e.prior
            forBias += error
        }
        for (i in 0 until size) w[i] -= 6f * (slope[i] + 0.02f * w[i])
        trust -= 0.1f * (forTrust + 0.05f * (trust - trust0))
        bias -= 0.5f * (forBias + 0.05f * (bias - bias0))
    }
    return TagRule(w, trust, bias, threshold)
}

// ---- compact storing ----

fun packFeatures(x: FloatArray): ByteArray {
    val most = x.maxOf { abs(it) }.coerceAtLeast(1e-9f)
    return ByteArray(x.size) { Math.round(x[it] / most * 127).toByte() }
}

/** Only the direction matters, so length and scale are dropped. */
fun unpackFeatures(bytes: ByteArray, mean: FloatArray? = null): FloatArray {
    val x = FloatArray(bytes.size) { bytes[it].toFloat() }
    normalize(x)
    if (mean != null) {
        for (i in x.indices) x[i] -= mean[i]
        normalize(x)
    }
    return x
}

fun normalize(x: FloatArray) {
    val length = sqrt(dot(x, x)).coerceAtLeast(1e-9f)
    for (i in x.indices) x[i] /= length
}
