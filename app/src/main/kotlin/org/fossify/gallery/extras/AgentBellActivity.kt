package org.fossify.gallery.extras

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.text.bold
import androidx.core.text.buildSpannedString
import androidx.core.text.scale
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R

/** What the agent has done: first what still waits for a decision, then what is settled. */
class AgentBellActivity : ExtrasListActivity() {
    private class TitleHolder(val text: MyTextView) : RecyclerView.ViewHolder(text)

    /** A result with something to look through. */
    private class CardHolder(
        val icon: ImageView, val dot: View, val title: MyTextView, val time: MyTextView, val headline: MyTextView, val photos: LinearLayout, val details: MyTextView,
        val more: MyTextView, val open: MyTextView, view: View
    ) : RecyclerView.ViewHolder(view)

    private class RowHolder(val icon: ImageView, val dot: View, val title: MyTextView, val time: MyTextView, val text: MyTextView, val open: MyTextView, view: View) :
        RecyclerView.ViewHolder(view)

    private class Waits(val count: Int, val photos: Int, val previews: List<String>)

    private var notes = emptyList<AgentNote>()
    private var waiting = emptyMap<Long, Waits>()
    private var oneTag = emptyMap<Long, String>()

    // titles and messages
    private var rows = emptyList<Any>()
    private val unfolded = HashSet<Long>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.agent_bell)
        binding.extrasToolbar.menu.add(R.string.agent_bell_clear).setOnMenuItemClickListener {
            NewPhotos.dismiss(this)
            AgentNotes.clear(this)
            notes = emptyList()
            show()
            true
        }
        binding.extrasPlaceholder.setText(R.string.agent_bell_empty)
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = Adapter()
    }

    override fun onResume() {
        super.onResume()
        // new ones keep their dot for as long as this screen is open
        val now = AgentNotes.all(this).map { note -> notes.firstOrNull { it.id == note.id } ?: note }
        AgentNotes.markSeen(this)
        load({
            val found = AgentWaiting.of(this, now).mapValues { (_, it) ->
                Waits(it.count, it.photos.size, AgentWaiting.previews(this, it.photos, PREVIEWS))
            }
            found to now.filter { it.job == Agent.Job.EXPAND }.mapNotNull { note -> AgentNotes.lines(this, note.id).singleOrNull()?.let { note.id to it } }.toMap()
        }) { (found, tags) ->
            // cleared in the meantime
            val left = AgentNotes.all(this).mapTo(HashSet()) { it.id }
            // new photos that have been tagged since are no news
            notes = now.filter { it.id in left && (it.job != Agent.Job.NEW || it.id in found) }
            waiting = found
            oneTag = tags
            show()
        }
    }

    private fun show() {
        val (open, settled) = notes.partition { it.id in waiting }
        rows = (if (open.isEmpty()) emptyList() else listOf(getString(R.string.bell_waiting)) + open) + (if (settled.isEmpty()) emptyList() else listOf(getString(R.string.bell_settled)) + settled)
        binding.extrasList.adapter?.notifyDataSetChanged()
        binding.extrasPlaceholder.beVisibleIf(notes.isEmpty())
        binding.extrasToolbar.menu.getItem(0).isVisible = notes.isNotEmpty()
    }

    private fun titleOf(note: AgentNote): String {
        val name = getString(
            when (note.job) {
                Agent.Job.TAGS -> R.string.agent_assign_tags
                Agent.Job.SORT -> R.string.agent_assign_folder
                Agent.Job.ANALYZE -> R.string.agent_analyze
                Agent.Job.CHECK_TAGS -> R.string.agent_check_tags
                Agent.Job.CHECK_FOLDER -> R.string.agent_check_folder
                Agent.Job.STORIES -> R.string.agent_stories
                Agent.Job.EXPAND -> R.string.agent_expand
                Agent.Job.COMICS -> R.string.agent_comics
                Agent.Job.NEW -> R.string.new_photos
                Agent.Job.NAMES -> R.string.comic_names
            }
        )
        return oneTag[note.id]?.let { "$name: $it" } ?: name
    }

    private fun iconOf(job: Agent.Job) = when (job) {
        Agent.Job.TAGS -> R.drawable.ic_tag_vector
        Agent.Job.SORT -> R.drawable.ic_folders_vector
        Agent.Job.ANALYZE -> R.drawable.ic_agent_plain_vector
        Agent.Job.CHECK_TAGS -> R.drawable.ic_tag_check_vector
        Agent.Job.CHECK_FOLDER -> R.drawable.ic_folder_check_vector
        Agent.Job.STORIES -> R.drawable.ic_story_vector
        Agent.Job.EXPAND -> R.drawable.ic_tag_search_vector
        Agent.Job.COMICS -> R.drawable.ic_comic_vector
        Agent.Job.NEW -> R.drawable.ic_agent_plain_vector
        Agent.Job.NAMES -> R.drawable.ic_comic_vector
    }

    private fun headlineOf(note: AgentNote, waits: Waits): CharSequence {
        fun number(plural: Int, count: Int) = resources.getQuantityString(plural, count, count)
        val (what, rest) = when (note.job) {
            Agent.Job.TAGS, Agent.Job.ANALYZE -> number(R.plurals.bell_tags, waits.count) to number(R.plurals.bell_on_photos, waits.photos)
            Agent.Job.COMICS -> number(R.plurals.bell_tags, waits.count) to number(R.plurals.bell_on_comics, waits.photos)
            Agent.Job.STORIES -> number(R.plurals.bell_stories, waits.count) to getString(R.string.bell_to_check)
            Agent.Job.SORT -> number(R.plurals.bell_photos, waits.count) to getString(R.string.bell_to_move)
            Agent.Job.CHECK_FOLDER -> number(R.plurals.bell_photos, waits.count) to getString(R.string.bell_wrong_folder)
            Agent.Job.CHECK_TAGS -> number(R.plurals.bell_photos, waits.count) to getString(R.string.bell_wrong_tags)
            Agent.Job.EXPAND -> number(R.plurals.bell_photos, waits.photos) to getString(R.string.bell_to_check)
            Agent.Job.NEW -> number(R.plurals.bell_photos, waits.count) to getString(R.string.new_photos_unseen)
            Agent.Job.NAMES -> number(R.plurals.bell_names, waits.count) to getString(R.string.bell_to_check)
        }
        return buildSpannedString {
            bold { scale(1.4f) { append(what) } }
            append(if (rest.startsWith(",")) rest else " $rest")
        }
    }

    private fun timeOf(note: AgentNote): String {
        val today = dayOf(System.currentTimeMillis())
        return when (dayOf(note.id)) {
            today -> DateUtils.formatDateTime(this, note.id, DateUtils.FORMAT_SHOW_TIME)
            dayOf(today - 1) -> getString(R.string.history_yesterday)
            else -> DateUtils.formatDateTime(this, note.id, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
        }
    }

    private fun open(note: AgentNote) {
        note.screen(this)?.let(::startActivity)
    }

    private fun tagNew(note: AgentNote) = load({ AgentNotes.photos(this, note.id) }) { photos ->
        Agent.startFor(this, photos, Agent.Job.TAGS) {
            AgentNotes.remove(this, note.id)
            drop(note)
            toast(R.string.new_photos_started)
        }
    }

    private fun drop(note: AgentNote) {
        notes = notes.filter { it.id != note.id }
        show()
    }

    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        private val full = ViewGroup.LayoutParams.MATCH_PARENT

        override fun getItemCount() = rows.size

        override fun getItemViewType(position: Int) = rows[position].let { if (it !is AgentNote) TITLE else if (it.id in waiting) CARD else ROW }

        private fun text(size: Float, isBold: Boolean = false) = MyTextView(this@AgentBellActivity).apply {
            textSize = size
            if (isBold) setTypeface(typeface, Typeface.BOLD)
        }

        private fun action(actionId: Int, isBold: Boolean = false) = text(15f, isBold).apply {
            id = actionId
            gravity = Gravity.CENTER_VERTICAL
            minHeight = margin * 11 / 4
        }

        private fun dot() = View(this@AgentBellActivity).apply {
            id = R.id.bell_dot
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFE53935.toInt())
            }
        }

        private fun dotSize() = LinearLayout.LayoutParams(margin / 2, margin / 2).apply { marginStart = margin / 2 }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder = when (viewType) {
            TITLE -> TitleHolder(text(14f).apply {
                layoutParams = RecyclerView.LayoutParams(full, wrap)
                alpha = 0.7f
                setPadding(margin, margin, margin, margin / 2)
            })

            CARD -> card()
            else -> row()
        }

        private fun card(): CardHolder {
            val context = this@AgentBellActivity
            val icon = ImageView(context)
            val title = text(16f, isBold = true)
            val dot = dot()
            val time = text(14f).apply { alpha = 0.7f }
            val top = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(icon, LinearLayout.LayoutParams(margin * 3 / 2, margin * 3 / 2).apply { marginEnd = margin * 2 / 3 })
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(title)
                    addView(dot, dotSize())
                }, LinearLayout.LayoutParams(0, wrap, 1f))
                addView(time, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = margin / 2 })
            }
            val headline = text(15f).apply {
                id = R.id.bell_headline
                setPadding(0, margin / 2, 0, 0)
            }
            val photos = LinearLayout(context).apply { id = R.id.bell_photos }
            val details = text(14f).apply {
                id = R.id.bell_details
                setPadding(0, margin / 2, 0, 0)
            }
            val more = action(R.id.bell_more)
            val open = action(R.id.bell_open, isBold = true)
            val view = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(margin, margin * 3 / 4, margin, margin / 4)
                addView(top)
                addView(headline)
                addView(photos, LinearLayout.LayoutParams(full, margin * 4).apply { topMargin = margin * 2 / 3 })
                addView(details)
                addView(LinearLayout(context).apply {
                    addView(more, LinearLayout.LayoutParams(wrap, wrap))
                    addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                    addView(open, LinearLayout.LayoutParams(wrap, wrap))
                })
                layoutParams = RecyclerView.LayoutParams(full, wrap).apply { setMargins(margin, 0, margin, margin * 2 / 3) }
            }
            return CardHolder(icon, dot, title, time, headline, photos, details, more, open, view)
        }

        private fun row(): RowHolder {
            val context = this@AgentBellActivity
            val icon = ImageView(context)
            val title = text(16f)
            val dot = dot()
            val time = text(14f).apply { alpha = 0.7f }
            val text = text(14f).apply {
                id = R.id.bell_details
                alpha = 0.7f
            }
            val open = action(R.id.bell_open, isBold = true)
            val view = LinearLayout(context).apply {
                minimumHeight = margin * 7 / 2
                setPadding(margin, margin / 2, margin, margin / 2)
                layoutParams = RecyclerView.LayoutParams(full, wrap)
                addView(icon, LinearLayout.LayoutParams(margin * 5 / 4, margin * 5 / 4).apply { marginEnd = margin * 3 / 4 })
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(title)
                        addView(dot, dotSize())
                    })
                    addView(text)
                    addView(open)
                }, LinearLayout.LayoutParams(0, wrap, 1f))
                addView(time, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = margin / 2 })
            }
            return RowHolder(icon, dot, title, time, text, open, view)
        }

        private fun toggle(note: AgentNote, holder: RecyclerView.ViewHolder) {
            if (!unfolded.remove(note.id)) unfolded.add(note.id)
            holder.bindingAdapterPosition.takeIf { it >= 0 }?.let(::notifyItemChanged)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val ink = getProperTextColor()
            val item = rows[position]
            if (holder is TitleHolder) {
                holder.text.setTextColor(ink)
                holder.text.text = item as String
            } else if (holder is CardHolder) {
                bindCard(holder, item as AgentNote, ink)
            } else if (holder is RowHolder) {
                bindRow(holder, item as AgentNote, ink)
            }
        }

        private fun bindCard(holder: CardHolder, note: AgentNote, ink: Int) {
            val waits = waiting.getValue(note.id)
            holder.itemView.background = GradientDrawable().apply {
                cornerRadius = 16 * resources.displayMetrics.density
                setColor(ink.adjustAlpha(0.08f))
            }
            listOf(holder.title, holder.time, holder.headline, holder.details, holder.more).forEach { it.setTextColor(ink) }
            holder.icon.setImageResource(iconOf(note.job))
            holder.icon.applyColorFilter(TagHistoryActivity.AGENT_COLOR)
            holder.title.text = titleOf(note)
            holder.dot.beVisibleIf(!note.isSeen)
            holder.time.text = timeOf(note)
            holder.headline.text = headlineOf(note, waits)
            drawPhotos(holder.photos, waits, ink)
            val isOpen = note.id in unfolded
            holder.details.text = note.text
            holder.details.beVisibleIf(isOpen)
            holder.more.setText(if (isOpen) R.string.history_less else R.string.bell_details)
            holder.more.setOnClickListener { toggle(note, holder) }
            holder.open.setText(R.string.bell_look)
            holder.open.setTextColor(TagHistoryActivity.AGENT_COLOR)
            holder.open.setOnClickListener { open(note) }
            holder.itemView.setOnClickListener { open(note) }
            if (note.job == Agent.Job.NEW) {
                holder.details.beVisibleIf(false)
                holder.more.setText(R.string.new_photos_later)
                holder.more.setOnClickListener {
                    NewPhotos.dismiss(this@AgentBellActivity)
                    drop(note)
                }
                holder.open.setText(R.string.new_photos_tag)
                holder.open.setOnClickListener { tagNew(note) }
                // the agent starts only with its button, not with a stray tap
                holder.itemView.setOnClickListener(null)
                holder.itemView.isClickable = false
            }
        }

        /** As many as fit, and in the last place how many more there are. */
        private fun drawPhotos(strip: LinearLayout, waits: Waits, ink: Int) {
            strip.removeAllViews()
            strip.beVisibleIf(waits.previews.isNotEmpty())
            val shown = if (waits.photos > PREVIEWS) waits.previews.take(PREVIEWS - 1) else waits.previews
            val left = waits.photos - shown.size
            fun cell(view: View, isLast: Boolean) = strip.addView(view.apply {
                background = GradientDrawable().apply {
                    cornerRadius = 8 * resources.displayMetrics.density
                    setColor(ink.adjustAlpha(0.12f))
                }
                clipToOutline = true
            }, LinearLayout.LayoutParams(0, full, 1f).apply { if (!isLast) marginEnd = margin / 3 })
            shown.forEachIndexed { i, path ->
                cell(ImageView(this@AgentBellActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    showPhoto(path, margin * 5)
                }, i == PREVIEWS - 1)
            }
            // a few photos keep the size they have in a full strip
            repeat(PREVIEWS - shown.size) { i ->
                val isLast = i == PREVIEWS - shown.size - 1
                if (i == 0 && left > 0) {
                    cell(FrameLayout(this@AgentBellActivity).apply {
                        addView(text(15f).apply {
                            text = getString(R.string.bell_more_photos, left)
                            setTextColor(ink)
                        }, FrameLayout.LayoutParams(wrap, wrap, Gravity.CENTER))
                    }, isLast)
                } else {
                    strip.addView(View(this@AgentBellActivity), LinearLayout.LayoutParams(0, full, 1f).apply { if (!isLast) marginEnd = margin / 3 })
                }
            }
        }

        private fun bindRow(holder: RowHolder, note: AgentNote, ink: Int) {
            listOf(holder.title, holder.time, holder.text).forEach { it.setTextColor(ink) }
            holder.icon.setImageResource(if (note.isFailed) org.fossify.commons.R.drawable.ic_cross_vector else org.fossify.commons.R.drawable.ic_check_vector)
            holder.icon.applyColorFilter(if (note.isFailed) TagManagerActivity.BAN_COLOR else TagManagerActivity.ACCEPT_COLOR)
            holder.title.text = titleOf(note)
            holder.dot.beVisibleIf(!note.isSeen)
            holder.time.text = timeOf(note)
            val isOpen = note.id in unfolded
            holder.text.text = if (isOpen) note.text else note.text.substringBefore('\n')
            holder.text.maxLines = if (isOpen) Int.MAX_VALUE else 2
            holder.text.ellipsize = TextUtils.TruncateAt.END
            holder.open.setText(R.string.bell_open_again)
            holder.open.setTextColor(TagHistoryActivity.AGENT_COLOR)
            holder.open.beVisibleIf(isOpen && note.screen(this@AgentBellActivity) != null)
            holder.open.setOnClickListener { open(note) }
            holder.itemView.setOnClickListener { toggle(note, holder) }
        }
    }

    companion object {
        private const val TITLE = 0
        private const val CARD = 1
        private const val ROW = 2
        private const val PREVIEWS = 5
    }
}
