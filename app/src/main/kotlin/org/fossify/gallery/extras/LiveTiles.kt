package org.fossify.gallery.extras

import android.graphics.drawable.Animatable
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.isVideoFast
import kotlin.math.abs

/**
 * Films and GIFs that move by themselves in a [list] of photos, without a sound. [tileOf] tells where the photo is in an item: a frame
 * with its picture at the bottom, shown with [show].
 */
class LiveTiles(private val activity: BaseSimpleActivity, private val list: RecyclerView, private val tileOf: (View) -> FrameLayout?) {
    private class Playing(val path: String, val width: Int, val height: Int, val film: PeekFilm)

    private val films = HashMap<FrameLayout, Playing>()
    private val broken = HashSet<String>()
    private var isWaiting = false

    init {
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(list: RecyclerView, dx: Int, dy: Int) {
                // also called after every layout, when nothing may be added yet
                if (dy == 0) playSoon() else if (abs(dy) < list.height / 15) play()
            }

            override fun onScrollStateChanged(list: RecyclerView, state: Int) {
                if (state == RecyclerView.SCROLL_STATE_IDLE) play()
            }
        })
        list.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) {
                gifIn(view)?.start()
            }

            override fun onChildViewDetachedFromWindow(view: View) {
                // out of sight it would go on drawing itself
                gifIn(view)?.stop()
                tileOf(view)?.let(::stop)
            }
        })
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onPause(owner: LifecycleOwner) = films.keys.toList().forEach(::stop)

            override fun onResume(owner: LifecycleOwner) = playSoon()
        })
    }

    // one made by Glide is looked after by Glide
    private fun gifIn(view: View): Animatable? = (tileOf(view)?.getChildAt(0) as? ImageView)?.drawable as? pl.droidsonroids.gif.GifDrawable

    /** Like [showPhoto], but a GIF moves. */
    fun show(image: ImageView, path: String?, size: Int) {
        drop(image)
        image.tag = path
        image.showPhoto(path, size)
        if (path == null || !canMove(path)) return
        activity.load({ movingPicture(path) }) {
            if (it == null) return@load
            if (image.tag != path) {
                (it as? pl.droidsonroids.gif.GifDrawable)?.recycle()
                return@load
            }
            image.showPhoto(null)
            image.setImageDrawable(it)
        }
    }

    /** Before the picture shows something else. */
    fun drop(image: ImageView) {
        (image.parent as? FrameLayout)?.let(::stop)
        image.tag = null
        image.dropMovingPicture()
        image.showPhoto(null)
    }

    private fun stop(tile: FrameLayout) {
        films.remove(tile)?.film?.release()
    }

    private fun playSoon() {
        if (isWaiting) return
        isWaiting = true
        list.post {
            isWaiting = false
            play()
        }
    }

    private fun play() {
        if (activity.isDestroyed || !activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        val near = (0 until list.childCount).mapNotNull { i ->
            val view = list.getChildAt(i)
            val tile = tileOf(view) ?: return@mapNotNull null
            val path = (tile.getChildAt(0).tag as? String)?.takeIf { it.isVideoFast() && it !in broken } ?: return@mapNotNull null
            if (tile.width == 0 || tile.height == 0) null else Triple(tile, path, abs(view.top + view.height / 2 - list.height / 2))
        }.sortedBy { it.third }.take(MOST)
        films.filter { (tile, now) -> near.none { it.first === tile && it.second == now.path } || tile.width != now.width || tile.height != now.height }.keys.toList().forEach(::stop)
        near.forEach { (tile, path, _) ->
            if (tile in films) return@forEach
            val image = tile.getChildAt(0) as ImageView
            films[tile] = Playing(path, tile.width, tile.height, PeekFilm(activity, tile, image, path, tile.width, tile.height, isFilling = image.scaleType == ImageView.ScaleType.CENTER_CROP, at = 1, failed = {
                broken.add(path)
                stop(tile)
            }))
        }
    }

    private companion object {
        // a phone can only decode so many at a time
        const val MOST = 6
    }
}
