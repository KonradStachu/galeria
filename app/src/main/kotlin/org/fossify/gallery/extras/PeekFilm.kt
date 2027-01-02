package org.fossify.gallery.extras

import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.gallery.R
import java.io.File

/**
 * A film played over its [cover], over and over unless [isLooping] says otherwise, then [ended] is called. When it cannot be
 * played, the cover stays and [failed] is called. When it [isFilling] the page, what does not fit is cut off. The cover is only made transparent, so that it still gets the touches.
 */
class PeekFilm(
    activity: BaseSimpleActivity, private val page: FrameLayout, private val cover: View, path: String, private var width: Int, private var height: Int,
    hasSound: Boolean = false, private val isFilling: Boolean = false, at: Int = -1, private val ended: () -> Unit = {}, private val failed: () -> Unit = {}
) {
    private val screen = TextureView(activity).apply {
        id = R.id.peek_film
        alpha = 0f
    }
    private val player = ExoPlayer.Builder(activity).build()

    private var ratio = 0f
    private var startedAt = android.os.SystemClock.elapsedRealtime()

    /** The phone does not go dark while the film is watched. One that goes round and round lets go after [LONG_ENOUGH], so a phone put away sleeps. */
    var keepsScreenOn = false
        set(value) {
            if (value && !field) startedAt = android.os.SystemClock.elapsedRealtime()
            field = value
            screen.keepScreenOn = value && player.playWhenReady
        }

    val isPlaying get() = player.playWhenReady
    val position get() = player.currentPosition
    val length get() = player.duration.coerceAtLeast(0)

    var isLooping = true
        set(value) {
            field = value
            player.repeatMode = if (value) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        }
    var hasSound = hasSound
        set(value) {
            field = value
            player.volume = if (value) 1f else 0f
        }

    init {
        page.addView(screen, at, FrameLayout.LayoutParams(width, height, Gravity.CENTER))
        player.setVideoTextureView(screen)
        player.volume = if (hasSound) 1f else 0f
        player.repeatMode = Player.REPEAT_MODE_ONE
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width == 0 || size.height == 0) return
                ratio = size.width * size.pixelWidthHeightRatio / size.height
                fit()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) ended()
            }

            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT && android.os.SystemClock.elapsedRealtime() - startedAt > LONG_ENOUGH) keepsScreenOn = false
            }

            override fun onRenderedFirstFrame() {
                screen.alpha = 1f
                cover.alpha = 0f
            }

            override fun onPlayerError(error: PlaybackException) {
                screen.alpha = 0f
                cover.alpha = 1f
                failed()
            }
        })
        player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(File(path))))
        player.prepare()
        player.play()
    }

    private fun fit() {
        if (ratio <= 0f) return
        val wide = if (isFilling) maxOf(width.toFloat(), height * ratio) else minOf(width.toFloat(), height * ratio)
        screen.layoutParams = FrameLayout.LayoutParams(wide.toInt(), (wide / ratio).toInt(), Gravity.CENTER)
    }

    fun resize(width: Int, height: Int) {
        this.width = width
        this.height = height
        fit()
    }

    fun goTo(ms: Long) = player.seekTo(ms)

    fun play(isOn: Boolean) {
        player.playWhenReady = isOn
        screen.keepScreenOn = isOn && keepsScreenOn
    }

    fun release() {
        player.release()
        page.removeView(screen)
        cover.alpha = 1f
    }

    private companion object {
        const val LONG_ENOUGH = 10 * 60_000L
    }
}
