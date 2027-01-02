package org.fossify.gallery.extras

import android.content.Context
import android.graphics.Color
import android.widget.ImageView
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.helpers.FAVORITES
import org.fossify.gallery.R
import org.fossify.gallery.extensions.getFavoritePaths

/** The folder of photos with a fire. Like the favorites it is only a view of files that lie elsewhere. */
const val BEST = "best_photos"

/** A reaction to a photo. Fire is a stronger heart, so there is no fire without one, and taking the heart takes the fire too. */
const val LIKED = 1
const val ON_FIRE = 2

const val FIRE_COLOR = 0xFFFF7A1A.toInt()

fun isFavoritesOrBest(path: String) = path == FAVORITES || path == BEST

/** One file for each photo on fire, the same one that is among the favorites. */
fun bestPaths(context: Context): List<String> {
    val best = Extras.dao(context).pathsOnFire().toHashSet()
    return if (best.isEmpty()) emptyList() else context.getFavoritePaths().filter(best::contains)
}

/** Lit: on fire and with a heart. Put out: the heart stays. */
fun setFire(context: Context, paths: List<String>, isOn: Boolean) = paths.forEach { path ->
    if (isOn) Extras.setReaction(context, path, ON_FIRE) else if (Extras.reactionOf(context, path) == ON_FIRE) Extras.putOutFire(context, path)
}

fun ImageView.showFire(isOn: Boolean, usual: Int = Color.WHITE) {
    setImageResource(if (isOn) R.drawable.ic_fire_filled_vector else R.drawable.ic_fire_outline_vector)
    applyColorFilter(if (isOn) FIRE_COLOR else usual)
}
