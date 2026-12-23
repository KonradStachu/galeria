package org.fossify.gallery.extras

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fossify.gallery.adapters.MediaAdapter
import org.fossify.gallery.models.Medium

/** Draws one outline around the neighbouring photos of a story, with its name in the first of them. */
class StoryFrames(private val context: Context) : RecyclerView.ItemDecoration() {
    private val dp = context.resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3 * dp
        strokeCap = Paint.Cap.SQUARE
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * context.resources.displayMetrics.scaledDensity }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private var owner = emptyMap<String, Int>()
    private var groups = emptyList<Folders.StoryGroup>()

    fun update(paths: List<String>, stories: List<Folders.StoryGroup>) {
        groups = stories
        owner = Folders.claim(paths, stories.map { it.paths })
    }

    override fun onDrawOver(canvas: Canvas, list: RecyclerView, state: RecyclerView.State) {
        if (owner.isEmpty()) return
        val items = (list.adapter as? MediaAdapter)?.media ?: return
        val span = (list.layoutManager as? GridLayoutManager)?.spanCount ?: return
        val storyAt = { position: Int -> (items.getOrNull(position) as? Medium)?.let { owner[it.path] } }
        val color = STORY_COLOR
        line.color = color

        for (i in 0 until list.childCount) {
            val view = list.getChildAt(i)
            val position = list.getChildAdapterPosition(view)
            val story = storyAt(position) ?: continue
            // rows start after the last full width item: the folders, or a date title
            var first = position
            while (first > 0 && items[first - 1] is Medium) first--
            val inset = line.strokeWidth / 2 + dp
            val left = view.left + inset
            val right = view.right - inset
            val top = view.top + inset
            val bottom = view.bottom - inset
            // at the end of a row the outline stays open, the story goes on in the next one
            val isLeft = storyAt(position - 1) == story
            val isRight = storyAt(position + 1) == story
            val isUp = position - span >= first && storyAt(position - span) == story
            val isDown = storyAt(position + span) == story && items.getOrNull(position + span) is Medium
            // where the story continues, the line runs to the very edge to meet the next photo
            val x1 = if (isLeft) view.left.toFloat() - dp else left
            val x2 = if (isRight) view.right.toFloat() + dp else right
            val y1 = if (isUp) view.top.toFloat() - dp else top
            val y2 = if (isDown) view.bottom.toFloat() + dp else bottom
            if (!isUp) canvas.drawLine(x1, top, x2, top, line)
            if (!isDown) canvas.drawLine(x1, bottom, x2, bottom, line)
            if (!isLeft) canvas.drawLine(left, y1, left, y2, line)
            if (!isRight) canvas.drawLine(right, y1, right, y2, line)

            if (position == 0 || storyAt(position - 1) != story) drawName(canvas, groups[story].name, left, top, right - left, color)
        }
    }

    private fun drawName(canvas: Canvas, name: String, x: Float, y: Float, width: Float, color: Int) {
        val pad = 6 * dp
        val length = label.breakText(name, true, width - 2 * pad, null)
        val text = if (length < name.length) name.take((length - 1).coerceAtLeast(1)) + "…" else name
        val height = label.textSize + pad
        fill.color = color
        canvas.drawRect(RectF(x, y, x + label.measureText(text) + 2 * pad, y + height), fill)
        label.color = if (android.graphics.Color.luminance(color) > 0.5f) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
        canvas.drawText(text, x + pad, y + height - pad * 0.8f, label)
    }

    private companion object {
        const val STORY_COLOR = 0xFF9B4DFF.toInt()
    }
}
