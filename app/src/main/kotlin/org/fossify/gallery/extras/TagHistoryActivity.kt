package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.text.bold
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.ChipGroup
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getParentPath
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.models.RadioItem
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.extensions.config
import java.io.File
import kotlin.math.abs

/**
 * When tags were added and taken off, on how many photos and by whom. Everything done at once is one card, a run of the agent too.
 * Decisions of the owner can be opened and changed.
 */
class TagHistoryActivity : ExtrasListActivity() {
    private class DayHolder(val text: MyTextView) : RecyclerView.ViewHolder(text)

    private class EventHolder(
        val card: LinearLayout, val icon: ImageView, val title: MyTextView, val time: MyTextView, val tags: MyTextView, val more: MyTextView, val change: MyTextView, val photos: LinearLayout, view: View
    ) : RecyclerView.ViewHolder(view)

    private var log = emptyList<TagChange>()

    /** A photo of one decision. A comic shows its first page. */
    private class Picture(val key: String, val path: String, val cover: String, val row: TagChange)

    /** By the row of the history. Nothing for what the agent did by itself. */
    private var pictures = emptyMap<Long, List<Picture>>()

    // names of days and events
    private var rows = emptyList<Any>()
    private var changeable = emptySet<Long>()
    private var filter = TagEventFilter.ALL

    // by the newest row, which stays the same when others are added
    private val unfolded = HashSet<Long>()
    private lateinit var filters: ChipGroup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tag = intent.getStringExtra(TAG).orEmpty()
        binding.extrasToolbar.title = listOf(getString(R.string.tag_history), tag).filter { it.isNotEmpty() }.joinToString(": ")
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        filters = ChipGroup(this).apply {
            id = R.id.history_filters
            setPadding(margin, 0, margin, 0)
        }
        binding.extrasHeader.addView(filters)
        binding.extrasHeader.beVisible()
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = Adapter()
        drawFilters()
    }

    override fun onResume() {
        super.onResume()
        // one of them may have just been changed
        load({
            val dao = Extras.dao(this)
            val all = dao.tagLog(intent.getStringExtra(TAG).orEmpty())
            Triple(all, dao.changeable().toSet(), findPictures(all))
        }) { (all, open, found) ->
            pictures = found
            log = all
            changeable = open
            show()
        }
    }

    /** Photos from locked folders stay out of sight, those deleted are gone. */
    private fun findPictures(all: List<TagChange>): Map<Long, List<Picture>> {
        val byRow = Extras.dao(this).decidedPaths().groupBy { it.logId }
        if (byRow.isEmpty()) return emptyMap()
        val isOpen = HashMap<String, Boolean>()
        fun canBeSeen(path: String) = isOpen.getOrPut(path.getParentPath()) {
            generateSequence(path) { it.getParentPath() }.takeWhile { it.length > 1 }.none(config::isFolderProtected)
        }
        return all.filter { it.id in byRow }.associate { row ->
            row.id to byRow.getValue(row.id).filter { canBeSeen(it.path) && File(it.path).exists() }.distinctBy { it.ckey }.map {
                val cover = if (File(it.path).isDirectory) ComicOrder.pages(this, it.path).firstOrNull()?.path ?: it.path else it.path
                Picture(it.ckey, it.path, cover, row)
            }
        }
    }

    /**
     * A row of [places] squares, the last one says how many more there are. A tap opens the decision about that very photo,
     * and holding it shows the photo larger.
     */
    private fun stripOf(all: List<Picture>, places: Int, side: Int, tap: (Picture) -> Unit) = LinearLayout(this).apply {
        val gap = (3 * resources.displayMetrics.density).toInt()
        all.take(places).forEachIndexed { i, picture ->
            val page = FrameLayout(context)
            addView(page, LinearLayout.LayoutParams(side, side).apply { if (i > 0) marginStart = 2 * gap })
            fun rounded(color: Int) = GradientDrawable().apply {
                cornerRadius = 10 * resources.displayMetrics.density
                setColor(color)
            }
            page.addView(ImageView(context).apply {
                id = R.id.history_photo
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(getProperTextColor().adjustAlpha(0.1f))
                clipToOutline = true
                outlineProvider = ViewOutlineProvider.BACKGROUND
                contentDescription = File(picture.path).name
                showPhoto(picture.cover, side)
                setOnClickListener { tap(picture) }
                setOnLongClickListener {
                    PeekDialog(this@TagHistoryActivity, all.map { it.path }, i, canChangeTags = false, canOpen = true).show()
                    true
                }
            })
            if (i == places - 1 && all.size > places) page.addView(MyTextView(context).apply {
                text = "+${all.size - places}"
                textSize = 16f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(0xFFFFFFFF.toInt())
                gravity = Gravity.CENTER
                background = rounded(0x99000000.toInt())
            })
        }
    }

    /** True when every tag got a line of its own, with its photos at the end. Tags given to the same photos share one row of them. */
    private fun drawPhotos(holder: LinearLayout, event: TagEvent, shown: List<Pair<String, Int>>): Boolean {
        holder.removeAllViews()
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        val groups = event.rows.groupBy { it.tag to (it.change > 0) }.mapValues { (_, rows) -> rows.flatMap { pictures[it.id].orEmpty() }.distinctBy { it.key } }
        val any = groups.values.firstOrNull { it.isNotEmpty() }
        holder.beVisibleIf(any != null)
        if (any == null) return false
        if (groups.values.map { list -> list.mapTo(HashSet()) { it.key } }.distinct().size == 1) {
            val side = (resources.displayMetrics.widthPixels - 4 * margin - (18 * resources.displayMetrics.density).toInt()) / PHOTOS
            holder.addView(stripOf(any, PHOTOS, side) { if (groups.size == 1) TagPhotosActivity.startDecision(this, it.row) else change(event.rows.filter { row -> row.id in changeable }) })
            return false
        }
        shown.forEach { one ->
            val list = groups[one.first to (one.second > 0)].orEmpty()
            holder.addView(LinearLayout(this).apply {
                id = R.id.history_line
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, margin / 4, 0, margin / 4)
                addView(MyTextView(context).apply {
                    textSize = 15f
                    setTextColor(getProperTextColor())
                    text = textOf(event, listOf(one))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = margin / 2 })
                addView(stripOf(list, IN_LINE, (56 * resources.displayMetrics.density).toInt()) { TagPhotosActivity.startDecision(this@TagHistoryActivity, it.row) })
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        return true
    }

    private fun drawFilters() {
        filters.removeAllViews()
        TagEventFilter.entries.forEach { one ->
            filters.addView(makeChip(getString(one.title), if (one == filter) ChipLook.ON else ChipLook.OFF).apply {
                setOnClickListener {
                    filter = one
                    drawFilters()
                    show()
                    binding.extrasList.scrollToPosition(0)
                }
            })
        }
    }

    private fun show() {
        val events = eventsOf(log.filter(filter::shows))
        val today = dayOf(System.currentTimeMillis())
        rows = events.groupBy { if (it.reason == ACCEPTED_BEFORE) null else dayOf(it.time) }.flatMap { (day, list) -> listOf(nameOf(day, today)) + list }
        binding.extrasList.adapter?.notifyDataSetChanged()
        binding.extrasPlaceholder.setText(if (log.isEmpty()) R.string.tag_history_empty else R.string.history_none_here)
        binding.extrasPlaceholder.beVisibleIf(rows.isEmpty())
    }

    private fun nameOf(day: Long?, today: Long): String = when {
        day == null -> getString(R.string.history_earlier)
        day == today -> getString(R.string.history_today)
        // a moment before today, as days with a change of the clock are not 24 hours long
        day == dayOf(today - 1) -> getString(R.string.history_yesterday)
        else -> DateUtils.formatDateTime(this, day, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY)
    }

    private fun titleOf(event: TagEvent) = getString(
        when (event.reason) {
            CHANGED_BY_AGENT -> R.string.tag_by_agent
            DELETED_EVERYWHERE -> R.string.tag_by_delete
            RENAMED -> R.string.tag_by_rename
            AGENT_UNDONE -> R.string.tag_by_undo
            CLEARED -> R.string.tag_by_clear
            ACCEPTED -> R.string.history_accepted
            ACCEPTED_BEFORE -> R.string.tag_by_earlier
            MARKED_BY_APP -> R.string.tag_by_app
            else -> R.string.tag_by_hand
        }
    ).replaceFirstChar { it.uppercase() }

    private fun iconOf(event: TagEvent) = when (event.reason) {
        CHANGED_BY_AGENT -> R.drawable.ic_agent_plain_vector to AGENT_COLOR
        ACCEPTED, ACCEPTED_BEFORE -> org.fossify.commons.R.drawable.ic_check_vector to TagManagerActivity.ACCEPT_COLOR
        DELETED_EVERYWHERE, CLEARED -> org.fossify.commons.R.drawable.ic_delete_vector to TagManagerActivity.BAN_COLOR
        RENAMED -> R.drawable.ic_swap_vector to getProperTextColor()
        AGENT_UNDONE -> R.drawable.ic_undo_vector to getProperTextColor()
        MARKED_BY_APP -> R.drawable.ic_tag_vector to getProperTextColor()
        else -> org.fossify.commons.R.drawable.ic_edit_vector to HAND_COLOR
    }

    private fun countOf(reason: Int, change: Int) = if (reason == ACCEPTED || reason == ACCEPTED_BEFORE) "✓$change" else if (change > 0) "+$change" else "−${abs(change)}"

    /** A tag is never torn from its number at the end of a line. */
    private fun textOf(event: TagEvent, changes: List<Pair<String, Int>>) = buildSpannedString {
        changes.forEachIndexed { i, (tag, change) ->
            if (i > 0) append("    ")
            append(tag.replace(' ', '\u00A0') + "\u00A0")
            bold { color(if (change > 0) TagManagerActivity.ACCEPT_COLOR else TagManagerActivity.BAN_COLOR) { append(countOf(event.reason, change)) } }
        }
    }

    private fun change(decisions: List<TagChange>) {
        if (decisions.size == 1) return TagPhotosActivity.startDecision(this, decisions[0])
        val items = decisions.mapIndexed { i, row -> RadioItem(i, "${row.tag}  ${countOf(row.reason, row.change)}") }
        RadioGroupDialog(this, ArrayList(items), -1, R.string.tag_decision_change) { TagPhotosActivity.startDecision(this, decisions[it as Int]) }
    }

    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)

        override fun getItemCount() = rows.size

        override fun getItemViewType(position: Int) = if (rows[position] is TagEvent) 1 else 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val context = parent.context
            val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
            val full = ViewGroup.LayoutParams.MATCH_PARENT
            if (viewType == 0) return DayHolder(MyTextView(context).apply {
                layoutParams = RecyclerView.LayoutParams(full, wrap)
                alpha = 0.7f
                setPadding(margin, margin, margin, margin / 2)
            })
            val icon = ImageView(context)
            val title = MyTextView(context).apply {
                textSize = 16f
                setTypeface(typeface, Typeface.BOLD)
            }
            val time = MyTextView(context).apply { alpha = 0.7f }
            val top = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(icon, LinearLayout.LayoutParams(margin * 5 / 4, margin * 5 / 4).apply { marginEnd = margin * 2 / 3 })
                addView(title, LinearLayout.LayoutParams(0, wrap, 1f))
                addView(time, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = margin / 2 })
            }
            val tags = MyTextView(context).apply {
                id = R.id.history_tags
                textSize = 15f
                setLineSpacing(0f, 1.3f)
                setPadding(0, margin / 2, 0, 0)
            }
            val photos = LinearLayout(context).apply { id = R.id.history_photos }
            fun action(actionId: Int) = MyTextView(context).apply {
                id = actionId
                textSize = 15f
                gravity = Gravity.CENTER_VERTICAL
                minHeight = margin * 11 / 4
            }
            val more = action(R.id.history_more)
            val change = action(R.id.history_change).apply { setTypeface(typeface, Typeface.BOLD) }
            val actions = LinearLayout(context).apply {
                addView(more, LinearLayout.LayoutParams(0, wrap, 1f))
                addView(change, LinearLayout.LayoutParams(wrap, wrap))
            }
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(margin, margin * 3 / 4, margin, margin * 3 / 4)
                addView(top)
                addView(tags)
                addView(photos, LinearLayout.LayoutParams(full, wrap).apply { topMargin = margin * 2 / 3 })
                addView(actions, LinearLayout.LayoutParams(full, wrap))
                layoutParams = RecyclerView.LayoutParams(full, wrap).apply { setMargins(margin, 0, margin, margin * 2 / 3) }
            }
            return EventHolder(card, icon, title, time, tags, more, change, photos, card)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val ink = getProperTextColor()
            val row = rows[position]
            if (holder is DayHolder) {
                holder.text.setTextColor(ink)
                holder.text.text = row as String
                return
            }
            holder as EventHolder
            val event = row as TagEvent
            holder.card.background = GradientDrawable().apply {
                cornerRadius = 16 * resources.displayMetrics.density
                setColor(ink.adjustAlpha(0.08f))
            }
            listOf(holder.title, holder.time, holder.tags, holder.more).forEach { it.setTextColor(ink) }
            val (picture, color) = iconOf(event)
            holder.icon.setImageResource(picture)
            holder.icon.applyColorFilter(color)
            holder.title.text = titleOf(event)
            holder.time.text = if (event.reason == ACCEPTED_BEFORE) "" else DateUtils.formatDateTime(this@TagHistoryActivity, event.time, DateUtils.FORMAT_SHOW_TIME)

            val key = event.rows.last().id
            val isLong = event.changes.size > SHORT + 1
            val isWhole = !isLong || key in unfolded
            val shown = if (isWhole) event.changes else event.changes.take(SHORT)
            holder.tags.text = textOf(event, shown)
            holder.tags.beVisibleIf(!drawPhotos(holder.photos, event, shown))
            holder.more.text = if (!isLong) "" else if (isWhole) getString(R.string.history_less) else getString(R.string.history_more, event.changes.size - SHORT)
            holder.more.visibility = if (isLong) View.VISIBLE else View.INVISIBLE
            holder.more.setOnClickListener {
                if (!unfolded.remove(key)) unfolded.add(key)
                notifyItemChanged(holder.bindingAdapterPosition)
            }
            val decisions = event.rows.filter { it.id in changeable }
            holder.change.setText(R.string.tag_decision_change)
            holder.change.setTextColor(AGENT_COLOR)
            holder.change.beVisibleIf(decisions.isNotEmpty())
            holder.change.setOnClickListener { change(decisions) }
            (holder.more.parent as View).beVisibleIf(isLong || decisions.isNotEmpty())
        }
    }

    companion object {
        private const val TAG = "tag"
        private const val SHORT = 8

        // on one card
        private const val PHOTOS = 4
        private const val IN_LINE = 3
        const val AGENT_COLOR = 0xFFE58A3A.toInt()
        private const val HAND_COLOR = 0xFF6BA8F0.toInt()

        fun start(context: Context, tag: String = "") = context.startActivity(Intent(context, TagHistoryActivity::class.java).putExtra(TAG, tag))
    }
}
