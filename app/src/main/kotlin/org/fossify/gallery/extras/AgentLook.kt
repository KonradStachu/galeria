package org.fossify.gallery.extras

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.content.res.AppCompatResources
import com.google.android.material.shape.MaterialShapeDrawable
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.gallery.R
import org.fossify.gallery.extensions.config

/** While the agent works the whole app is slightly violet. */
object AgentLook {
    const val VIOLET = 0xFF1A1030.toInt()

    /** Sets the background for the current state. Also puts it right after the app was closed in the middle of work. */
    fun sync(context: Context) {
        val config = context.config
        if (Agent.state.isBusy) {
            if (config.backgroundColor != VIOLET) {
                config.restingBackground = config.backgroundColor
                config.backgroundColor = VIOLET
            }
        } else if (config.backgroundColor == VIOLET) {
            config.backgroundColor = config.restingBackground
        }
    }

    /** Changes only what has the old background, so the place in a list and open menus stay. */
    fun repaint(view: View, old: Int, new: Int) {
        when (val background = view.background) {
            is ColorDrawable -> if (background.color == old) view.setBackgroundColor(new)
            is MaterialShapeDrawable -> if (background.fillColor?.defaultColor == old) background.fillColor = ColorStateList.valueOf(new)
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) repaint(view.getChildAt(i), old, new)
    }
}

/** A bell with the number of new messages in a red circle. Bars paint all their icons in one color, this one takes no paint. */
class BellDrawable(context: Context, private val count: Int) : Drawable() {
    private val density = context.resources.displayMetrics.density
    private val bell = AppCompatResources.getDrawable(context, R.drawable.ic_bell_plain_vector)!!.mutate().apply { setTint(context.getProperTextColor()) }
    private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE53935.toInt() }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 9.5f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    override fun draw(canvas: Canvas) {
        bell.bounds = bounds
        bell.draw(canvas)
        if (count == 0) return
        val radius = 7.5f * density
        val x = bounds.right - radius * 0.7f
        val y = bounds.top + radius * 0.7f
        canvas.drawCircle(x, y, radius, red)
        canvas.drawText(if (count > 9) "9+" else count.toString(), x, y - (white.ascent() + white.descent()) / 2, white)
    }

    override fun getIntrinsicWidth() = (24 * density).toInt()

    override fun getIntrinsicHeight() = (24 * density).toInt()

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(filter: ColorFilter?) = Unit

    override fun setTintList(tint: ColorStateList?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

fun Menu.showBell(activity: Activity) {
    val item = findItem(R.id.agent_bell) ?: add(Menu.NONE, R.id.agent_bell, Menu.NONE, R.string.agent_bell).apply {
        setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        setOnMenuItemClickListener {
            activity.startActivity(Intent(activity, AgentBellActivity::class.java))
            true
        }
    }
    item.icon = BellDrawable(activity, AgentNotes.unseen(activity))
}
