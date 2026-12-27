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
import org.fossify.commons.extensions.beInvisible
import org.fossify.commons.extensions.beVisible
import org.fossify.gallery.R
import java.io.File

/** A film played over its [cover] in the enlarged photo, over and over and without sound. When it cannot be played, the cover stays. */
class PeekFilm(activity: BaseSimpleActivity, private val page: FrameLayout, private val cover: View, path: String, private val width: Int, private val height: Int) {
    private val screen = TextureView(activity).apply {
        id = R.id.peek_film
        alpha = 0f
    }
    private val player = ExoPlayer.Builder(activity).build()

    val isPlaying get() = player.playWhenReady

    init {
        page.addView(screen, 0, FrameLayout.LayoutParams(width, height, Gravity.CENTER))
        player.setVideoTextureView(screen)
        player.volume = 0f
        player.repeatMode = Player.REPEAT_MODE_ONE
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width == 0 || size.height == 0) return
                val wide = size.width * size.pixelWidthHeightRatio
                val scale = minOf(width / wide, height.toFloat() / size.height)
                screen.layoutParams = FrameLayout.LayoutParams((wide * scale).toInt(), (size.height * scale).toInt(), Gravity.CENTER)
            }

            override fun onRenderedFirstFrame() {
                screen.alpha = 1f
                cover.beInvisible()
            }

            override fun onPlayerError(error: PlaybackException) {
                screen.alpha = 0f
                cover.beVisible()
            }
        })
        player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(File(path))))
        player.prepare()
        player.play()
    }

    fun play(isOn: Boolean) {
        player.playWhenReady = isOn
    }

    fun release() {
        player.release()
        page.removeView(screen)
        cover.beVisible()
    }
}
