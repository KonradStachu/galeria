package org.fossify.gallery.extras

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.ChipGroup
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.isVideoFast
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.activities.MediaActivity
import org.fossify.gallery.activities.ViewPagerActivity
import org.fossify.gallery.helpers.DIRECTORY
import org.fossify.gallery.helpers.PATH
import java.io.File

/** Photos from the last run of the agent with their tags. One tap takes a wrong tag off, and every change is a lesson. */
class AgentReviewActivity : ExtrasListActivity() {
    private class Row(var path: String, var cover: String?, var tags: List<TagRow>, val sure: Map<String, Float>, val removed: LinkedHashSet<String> = LinkedHashSet()) {
        val isComic get() = cover != path
    }

    private class Holder(val image: ImageView, val chips: ChipGroup, view: LinearLayout) : RecyclerView.ViewHolder(view)

    private var rows = emptyList<Row>()
    private var main = emptySet<String>()
    private val noteId by lazy { intent.getLongExtra(NOTE, 0) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.agent_review)
        // an older tagging was already replaced by the next one
        if (noteId == AgentNotes.lastTagging(this)) binding.extrasToolbar.menu.add(R.string.agent_undo).setOnMenuItemClickListener {
            ConfirmationDialog(this, getString(R.string.agent_undo_question)) {
                load({ Agent.undo(this) }) {
                    toast(R.string.agent_undone)
                    finish()
                }
            }
            true
        }
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        binding.extrasHeader.addView(MyTextView(this).apply {
            setText(R.string.agent_review_help)
            setTextColor(getProperTextColor())
            alpha = 0.7f
            setPadding(margin, 0, margin, margin / 2)
        })
        binding.extrasHeader.beVisible()
        binding.extrasPlaceholder.setText(R.string.agent_review_empty)
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = Adapter()
        load({
            main = Extras.dao(this).mainTags().toSet()
            val paths = AgentNotes.photos(this, noteId)
            val tags = Extras.tagsOf(this, paths)
            val sure = tags.values.mapNotNull { it.firstOrNull()?.ckey }.distinct().chunked(500).flatMap(Extras.dao(this)::scoresOn).groupBy { it.ckey }
                .mapValues { entry -> entry.value.associate { it.tag to it.sure } }
            paths.map { path ->
                Row(path, if (File(path).isDirectory) ComicOrder.pages(this, path).firstOrNull()?.path else path, tags[path].orEmpty(), tags[path]?.firstOrNull()?.let { sure[it.ckey] }.orEmpty())
            }.sortedByDescending { row -> row.sure.values.ifEmpty { listOf(0f) }.average() }
        }) {
            rows = it
            binding.extrasList.adapter?.notifyDataSetChanged()
            binding.extrasPlaceholder.beVisibleIf(it.isEmpty())
        }
    }

    private fun change(row: Row, add: Set<String>, remove: Set<String>) {
        row.removed.addAll(remove)
        row.removed.removeAll(add)
        load({
            Extras.changeTags(this, listOf(row.path), add, remove)
            Extras.tagsOf(this, listOf(row.path))[row.path].orEmpty()
        }) { update(row, it) }
    }

    private fun update(row: Row, tags: List<TagRow>) {
        row.tags = tags
        binding.extrasList.adapter?.notifyItemChanged(rows.indexOf(row), Unit)
    }

    private fun taken(gone: Map<String, Set<String>>) = load({ Extras.tagsOf(this, gone.keys.toList()) }) { now ->
        rows.filter { it.path in gone }.forEach { row ->
            row.removed.addAll(gone.getValue(row.path))
            update(row, now[row.path].orEmpty())
        }
    }

    private fun editAll(row: Row) = TagsDialog(this, listOf(row.path)) {
        load({ Extras.tagsOf(this, listOf(row.path))[row.path].orEmpty() }) { update(row, it) }
    }

    private fun showTags(row: Row, chips: ChipGroup) {
        chips.removeAllViews()
        val (own, guessed) = row.tags.sortedBy { it.tag }.partition { it.source != TAG_FROM_AGENT }
        own.forEach { tag -> chips.addView(makeChip(tag.tag, ChipLook.ON).apply { setOnClickListener { editAll(row) } }) }
        guessed.sortedByDescending { row.sure[it.tag] ?: 0f }.forEach { tag ->
            chips.addView(makeChip(tag.tag, lookOf(tag, main)).apply { setOnClickListener { change(row, emptySet(), setOf(tag.tag)) } })
        }
        row.removed.filter { name -> row.tags.none { it.tag == name } }.forEach { name ->
            chips.addView(makeChip("✕ $name", ChipLook.EXCLUDED).apply { setOnClickListener { change(row, setOf(name), emptySet()) } })
        }
        chips.addView(makeChip("+", ChipLook.OFF).apply {
            contentDescription = getString(R.string.tags)
            setOnClickListener { editAll(row) }
        })
    }

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        private val dp = resources.displayMetrics.density

        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val image = ImageView(parent.context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            val chips = ChipGroup(parent.context)
            val margin = (16 * dp).toInt()
            val view = LinearLayout(parent.context).apply {
                gravity = Gravity.TOP
                setPadding(margin, margin / 2, margin, margin / 2)
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                addView(image, LinearLayout.LayoutParams((112 * dp).toInt(), (148 * dp).toInt()).apply { marginEnd = margin * 3 / 4 })
                addView(chips, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            return Holder(image, chips, view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = rows[position]
            holder.image.contentDescription = File(row.path).name
            holder.image.showPhoto(row.cover, 400)
            holder.image.setOnClickListener {
                if (row.isComic) {
                    startActivity(Intent(this@AgentReviewActivity, MediaActivity::class.java).putExtra(DIRECTORY, row.path))
                } else if (row.path.isVideoFast()) {
                    startActivity(Intent(this@AgentReviewActivity, ViewPagerActivity::class.java).putExtra(PATH, row.path))
                } else {
                    val photos = rows.filter { !it.isComic && !it.path.isVideoFast() }.map { it.path }
                    PeekDialog(this@AgentReviewActivity, photos, photos.indexOf(row.path), canOpen = true, tagsTaken = ::taken, moved = { old, new ->
                        rows.firstOrNull { it.path == old }?.let {
                            it.path = new
                            it.cover = new
                        }
                    }) { last ->
                        binding.extrasList.scrollToPosition(rows.indexOfFirst { it.path == last })
                    }.show()
                }
            }
            showTags(row, holder.chips)
        }

        override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
            // only the tags have changed, the photo would blink
            if (payloads.isEmpty()) super.onBindViewHolder(holder, position, payloads) else showTags(rows[position], holder.chips)
        }

        override fun onViewRecycled(holder: Holder) = holder.image.showPhoto(null)
    }

    companion object {
        const val NOTE = "note"
    }
}
