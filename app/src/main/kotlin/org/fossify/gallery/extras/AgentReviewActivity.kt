package org.fossify.gallery.extras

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
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import java.io.File

/**
 * Photos from the last run of the agent with their tags. One tap takes a wrong tag off, then the photos seen so far can be approved with
 * what is left on them. Both teach the agent. Approved photos are gone from here.
 */
class AgentReviewActivity : ExtrasListActivity() {
    private class Row(val key: String?, var path: String, var cover: String?, var tags: List<TagRow>, val sure: Map<String, Float>, val removed: LinkedHashSet<String> = LinkedHashSet())

    private class Holder(val image: ImageView, val chips: ChipGroup, view: LinearLayout) : RecyclerView.ViewHolder(view)

    private var rows = emptyList<Row>()
    private var seenCount = 0
    private var isBusy = false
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
        binding.extrasList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(list: RecyclerView, dx: Int, dy: Int) = showApprove()
        })
        binding.extrasButton.setOnClickListener { approve() }
        load({
            main = Extras.dao(this).mainTags().toSet()
            val paths = AgentNotes.photos(this, noteId)
            val tags = Extras.tagsOf(this, paths)
            val sure = tags.values.mapNotNull { it.firstOrNull()?.ckey }.distinct().chunked(500).flatMap(Extras.dao(this)::scoresOn).groupBy { it.ckey }
                .mapValues { entry -> entry.value.associate { it.tag to it.sure } }
            val keys = Extras.index(this, paths)
            val reviewed = Extras.dao(this).reviewed().mapTo(HashSet()) { it.ckey }
            // approved ones come back only with something new
            paths.filter { path -> keys[path] !in reviewed || tags[path].orEmpty().any { it.source == TAG_FROM_AGENT } }.map { path ->
                Row(keys[path], path, if (File(path).isDirectory) ComicOrder.pages(this, path).firstOrNull()?.path else path, tags[path].orEmpty(), tags[path]?.firstOrNull()?.let { sure[it.ckey] }.orEmpty())
            }.sortedByDescending { row -> row.sure.values.ifEmpty { listOf(0f) }.average() }
        }) {
            rows = it
            binding.extrasList.adapter?.notifyDataSetChanged()
            binding.extrasPlaceholder.beVisibleIf(it.isEmpty())
            binding.extrasList.post(::showApprove)
        }
    }

    /** With many tags a photo can be higher than the screen, so it counts as seen once its end has been. */
    private fun showApprove() {
        val list = binding.extrasList
        if (!list.hasPendingAdapterUpdates()) {
            val ended = (0 until list.childCount).map(list::getChildAt).filter { it.bottom <= list.height }.maxOfOrNull(list::getChildAdapterPosition) ?: -1
            seenCount = maxOf(seenCount, ended + 1)
        }
        binding.extrasButton.beVisibleIf(seenCount > 0 && rows.isNotEmpty())
        binding.extrasButton.text = getString(if (seenCount < rows.size) R.string.agent_approve_seen else R.string.agent_approve_all, seenCount)
    }

    private fun approve() {
        if (isBusy) return
        isBusy = true
        val seen = rows.take(seenCount)
        // the same photo can lie in two folders
        val photos = seen.filter { it.key != null }.groupBy { it.key!! }.mapValues { (_, same) ->
            val removed = same.flatMapTo(HashSet()) { it.removed }
            same.flatMap { it.tags }.filter { it.source == TAG_FROM_AGENT && it.tag !in removed }.mapTo(HashSet()) { it.tag }
        }
        load({ Extras.dao(this).approve(photos) }) {
            isBusy = false
            rows = rows.drop(seen.size)
            seenCount = 0
            binding.extrasList.adapter?.notifyDataSetChanged()
            binding.extrasList.scrollToPosition(0)
            toast(getString(R.string.agent_approved, seen.size))
            if (rows.isEmpty()) finish() else binding.extrasList.post(::showApprove)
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
            // there may be many, and the chips have space of their own
            val chips = ChipGroup(parent.context).apply { chipSpacingVertical = 0 }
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
                PeekDialog(this@AgentReviewActivity, rows.map { it.path }, rows.indexOf(row), canOpen = true, tagsTaken = ::taken, moved = { old, new ->
                    rows.firstOrNull { it.path == old }?.let {
                        it.path = new
                        it.cover = new
                    }
                }) { last ->
                    binding.extrasList.scrollToPosition(rows.indexOfFirst { it.path == last })
                }.show()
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
