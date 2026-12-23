package org.fossify.gallery.extras

/** Lowercase, single spaces, no commas: "  Red  Hood," becomes "red hood". */
fun cleanTag(raw: String) = raw.replace(',', ' ').trim().lowercase().replace(Regex("\\s+"), " ").take(40)

/** "miecz + kaptur, bez hełmu": has every [include] tag and none of [exclude]. */
fun matchesTags(tags: Set<String>, include: Set<String>, exclude: Set<String>) =
    tags.containsAll(include) && tags.none(exclude::contains)
