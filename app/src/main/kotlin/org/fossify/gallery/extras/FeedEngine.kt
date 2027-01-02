package org.fossify.gallery.extras

import kotlin.math.exp
import kotlin.random.Random

/** What the feed knows about one photo or story. */
data class FeedItem(
    val unit: PlayUnit,
    val folder: String,
    val tags: Set<String>,
    val liked: Boolean = false,
    val disliked: Boolean = false,
    val views: Int = 0,
    val skips: Int = 0,
    val lastSeen: Long = 0,
    val allLiked: Boolean = false,
    val allOnFire: Boolean = false,
    val madeByAi: Boolean = false
)

/**
 * Picks what to show next: mostly things similar to what was liked, things not seen for a while,
 * and a fixed share of pure chance so the feed never closes in on one topic.
 */
class FeedEngine(items: List<FeedItem>, private val now: Long, private val random: Random = Random.Default, private val likedTags: Set<String> = emptySet()) {
    private val left = items.filterNot { it.disliked }.toMutableList()
    private val tagTaste = taste(items) { it.tags }
    private val folderTaste = taste(items) { setOf(it.folder) }
    private val recentFolders = ArrayDeque<String>()

    private fun taste(items: List<FeedItem>, by: (FeedItem) -> Set<String>): Map<String, Double> {
        val sum = HashMap<String, Int>()
        val count = HashMap<String, Int>()
        items.forEach { item ->
            val vote = if (item.liked) 1 else if (item.disliked) -1 else 0
            by(item).forEach {
                sum[it] = (sum[it] ?: 0) + vote
                if (vote != 0) count[it] = (count[it] ?: 0) + 1
            }
        }
        // the +3 keeps a single like from deciding everything
        return sum.mapValues { (key, value) -> value / ((count[key] ?: 0) + 3.0) }
    }

    fun score(item: FeedItem): Double {
        val tags = item.tags.map { tagTaste[it] ?: 0.0 }
        var score = 2.0 * ((tags.maxOrNull() ?: 0.0) + (tags.minOrNull() ?: 0.0)) + (folderTaste[item.folder] ?: 0.0)
        if (item.liked) score += 0.4
        if (item.allOnFire) score += 0.4
        // a heart says more than how it was made
        if (item.madeByAi && !item.liked) score -= 0.8
        if (item.tags.any(likedTags::contains)) score += 0.8
        val days = (now - item.lastSeen) / 86_400_000.0
        score += when {
            item.views == 0 && item.skips == 0 -> 0.8
            days < 1 -> -1.5
            days < 7 -> -0.5
            days > 30 -> 0.6
            else -> 0.0
        }
        return score - 0.2 * item.skips.coerceAtMost(5)
    }

    fun next(): FeedItem? {
        if (left.isEmpty()) return null
        var pool = List(minOf(24, left.size)) { left[random.nextInt(left.size)] }.distinct()
        if (recentFolders.size == 2 && recentFolders[0] == recentFolders[1]) {
            pool = pool.filter { it.folder != recentFolders[0] }.ifEmpty { pool }
        }
        val pick = if (random.nextDouble() < 0.3) pool.random(random) else weighted(pool)
        left.remove(pick)
        recentFolders.addLast(pick.folder)
        if (recentFolders.size > 2) recentFolders.removeFirst()
        return pick
    }

    private fun weighted(pool: List<FeedItem>): FeedItem {
        val weights = pool.map { exp(1.6 * score(it)) }
        var at = random.nextDouble() * weights.sum()
        pool.forEachIndexed { i, item ->
            at -= weights[i]
            if (at <= 0) return item
        }
        return pool.last()
    }
}
