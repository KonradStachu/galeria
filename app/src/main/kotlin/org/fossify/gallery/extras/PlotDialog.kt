package org.fossify.gallery.extras

import android.content.res.ColorStateList
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getContrastColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import java.io.File

/** What the agent has understood of a comic. Its tags are only as good as this. */
fun BaseSimpleActivity.showPlot(comic: String) = load({
    val key = Extras.index(this, listOf(comic))[comic]
    key to key?.let { Extras.dao(this).plotsOf(listOf(it)) }?.firstOrNull()
}) { (key, plot) ->
    if (key == null || plot == null) toast(R.string.comic_plot_none, Toast.LENGTH_LONG) else PlotDialog(this, comic, key, plot)
}

private class PlotDialog(private val activity: BaseSimpleActivity, private val comic: String, private val key: String, plot: Plot) {
    private val margin = activity.resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
    private val ink = activity.getProperTextColor()
    private var close = {}

    init {
        val kind = PlotModel.Kind.entries.firstOrNull { it.name == plot.model }?.let { activity.getString(R.string.comic_plot_model, activity.getString(it.title)) }
        val about = text(listOfNotNull(activity.getString(R.string.comic_plot), kind).joinToString(" · "), 14f, 0.7f)
        val story = LinearLayout(activity).apply {
            id = R.id.plot_text
            orientation = LinearLayout.VERTICAL
            setPadding(margin, margin / 2, margin, margin)
            background = rounded(ink.adjustAlpha(0.07f), margin.toFloat())
            // a wall of text is hard to read
            plot.text.split('\n').map { it.replace("**", "").trim() }.filter { it.isNotEmpty() }.forEach { addView(text(it, 16f, 1f).apply { setPadding(0, margin / 2, 0, 0) }) }
        }
        val buttons = LinearLayout(activity).apply {
            listOf(
                button(R.id.plot_repeat, R.string.plot_repeat, org.fossify.commons.R.drawable.ic_reset_vector, ink, false, ::repeatReading),
                button(R.id.plot_delete, R.string.plot_delete, org.fossify.commons.R.drawable.ic_delete_vector, TagManagerActivity.BAN_COLOR, false, ::delete),
                button(R.id.plot_ok, org.fossify.commons.R.string.ok, org.fossify.commons.R.drawable.ic_check_vector, activity.getProperPrimaryColor(), true) { close() }
            ).forEachIndexed { i, one -> addView(one, LinearLayout.LayoutParams(0, margin * 7 / 2, 1f).apply { if (i > 0) marginStart = margin / 2 }) }
        }
        val full = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val view = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(margin, 0, margin, margin)
            addView(about, LinearLayout.LayoutParams(full, wrap).apply { bottomMargin = margin / 2 })
            addView(ScrollView(activity).apply { addView(story) }, LinearLayout.LayoutParams(full, wrap, 1f))
            addView(buttons, LinearLayout.LayoutParams(full, wrap).apply { topMargin = margin })
        }
        activity.getAlertDialogBuilder().apply { activity.setupDialogStuff(view, this, titleText = File(comic).name) { dialog -> close = { dialog.dismiss() } } }
    }

    private fun text(words: String, size: Float, strength: Float) = MyTextView(activity).apply {
        text = words
        textSize = size
        setTextColor(ink.adjustAlpha(strength))
        setLineSpacing(0f, 1.15f)
    }

    private fun button(itsId: Int, name: Int, picture: Int, color: Int, isFull: Boolean, work: () -> Unit) = MaterialButton(activity).apply {
        id = itsId
        setText(name)
        isAllCaps = false
        maxLines = 1
        textSize = 14f
        insetTop = 0
        insetBottom = 0
        setPadding(margin / 4, 0, margin / 4, 0)
        setIconResource(picture)
        iconSize = margin * 9 / 8
        iconPadding = margin / 4
        iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        cornerRadius = margin
        val inside = if (isFull) color.getContrastColor() else color
        backgroundTintList = ColorStateList.valueOf(if (isFull) color else color.adjustAlpha(0.14f))
        iconTint = ColorStateList.valueOf(inside)
        setTextColor(inside)
        stateListAnimator = null
        elevation = 0f
        setOnClickListener { work() }
    }

    /** At once if it can, or the next time comics are tagged. */
    private fun repeatReading() {
        if (Agent.state.isBusy) return activity.toast(R.string.agent_is_busy)
        activity.load({
            Extras.dao(activity).forgetPlot(key)
            PlotModel.ready(activity) != null
        }) { isReady ->
            close()
            if (isReady) Agent.startFor(activity, listOf(comic), Agent.Job.COMICS) { activity.toast(R.string.plot_repeating, Toast.LENGTH_LONG) }
            else activity.toast(R.string.comic_plot_forgotten, Toast.LENGTH_LONG)
        }
    }

    private fun delete() {
        ConfirmationDialog(activity, activity.getString(R.string.plot_delete_question), positive = R.string.plot_delete) {
            activity.load({ Extras.dao(activity).forgetPlot(key) }) {
                close()
                activity.toast(R.string.plot_deleted)
            }
        }
    }
}
