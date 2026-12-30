package org.fossify.gallery.extras

import android.content.Context

/** Photos that look like a given one, by what the agent has written down about each of them. Nothing is looked at again. */
object Similar {
    private const val PAGE = 300
    const val MOST = 60

    /**
     * The most similar first, null when the agent cannot read the picture. A photo it has not seen yet is looked at now, by [see].
     * Copies of the photo itself are left out.
     */
    fun find(context: Context, path: String, see: (String) -> Look = { key -> Agent.lookAtOne(context, key, path) }): List<String>? {
        val dao = Extras.dao(context)
        val paths = Extras.visibleMedia(context, withVideos = true).map { it.path }
        val keys = Extras.index(context, (paths + path).distinct())
        val key = keys[path] ?: return null
        val look = dao.looksFor(listOf(key)).firstOrNull() ?: see(key)
        if (look.features.isEmpty()) return null

        // what all photos have in common says nothing about two of them
        val mean = FloatArray(look.features.size)
        var count = 0
        forEachLook(dao, mean.size) { other ->
            unpackFeatures(other.features).forEachIndexed { i, x -> mean[i] += x }
            count++
        }
        if (count > 0) for (i in mean.indices) mean[i] /= count
        val center = if (count > 1) mean else null
        val own = unpackFeatures(look.features, center)
        val places = paths.mapNotNull { file -> keys[file]?.let { it to file } }.reversed().toMap()
        val scores = ArrayList<Pair<Float, String>>()
        forEachLook(dao, mean.size) { other ->
            val place = places[other.ckey]
            if (place != null && other.ckey != key) scores.add(dot(own, unpackFeatures(other.features, center)) to place)
        }
        return scores.filter { it.first > 0f }.sortedByDescending { it.first }.take(MOST).map { it.second }
    }

    private fun forEachLook(dao: ExtrasDao, size: Int, work: (Look) -> Unit) =
        generateSequence(0) { it + PAGE }.map { dao.looks(it, PAGE) }.takeWhile { it.isNotEmpty() }.forEach { page -> page.filter { it.features.size == size }.forEach(work) }
}
