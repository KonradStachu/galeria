package org.fossify.gallery.extras

import android.widget.FrameLayout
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
 * Photos from the last run of the agent with their tags. One tap takes a wrong tag off, one button on each photo accepts the rest. Both teach
 * the agent. A photo is done when nothing on it waits for an answer any more.
 */
class AgentReviewActivity : ExtrasListActivity() {
    private class Row(val key: String?, var path: String, var cover: String?, var tags: List<TagRow>, val sure: Map<String, Float>, val removed: LinkedHashSet<String> = LinkedHashSet()) {
        var isDone = false
        val isWaiting get() = tags.any { it.source == TAG_FROM_AGENT }
    }

    private class Holder(val image: ImageView, val chips: ChipGroup, view: LinearLayout) : RecyclerView.ViewHolder(view)

    private var rows = emptyList<Row>()
    private lateinit var tiles: LiveTiles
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
        addCancel(binding.extrasToolbar)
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
        tiles = LiveTiles(this, binding.extrasList) { (it as? ViewGroup)?.getChildAt(0) as? FrameLayout }
        binding.extrasList.adapter = Adapter()
        binding.extrasButton.setOnClickListener { hideDone() }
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
        }
    }

    /** Only photos where every guess has got its answer can go, being on the screen for a moment is not one. */
    private fun showDone() {
        val count = rows.count { it.isDone }
        binding.extrasButton.beVisibleIf(count > 0)
        binding.extrasButton.text = getString(if (count < rows.size) R.string.agent_hide_done else R.string.agent_finish, count)
    }

    /** Everything is saved already, this only clears the list. The photo that is being worked on stays where it is. */
    private fun hideDone() {
        val list = binding.extrasList
        val here = (0 until list.childCount).map(list::getChildAt).firstNotNullOfOrNull { view ->
            rows.getOrNull(list.getChildAdapterPosition(view))?.takeIf { !it.isDone }?.let { it to view.top }
        }
        rows = rows.filter { !it.isDone }
        if (rows.isEmpty()) return finish()
        list.adapter?.notifyDataSetChanged()
        here?.let { (row, top) -> (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(rows.indexOf(row), top - list.paddingTop) }
        showDone()
    }

    /** What is still waiting on this photo is right. */
    private fun acceptRest(row: Row) {
        val key = row.key ?: return
        // one that has just been tapped may still be on its way out
        val right = row.tags.filter { it.source == TAG_FROM_AGENT && it.tag !in row.removed }.mapTo(HashSet()) { it.tag }
        load({
            Extras.dao(this).approve(mapOf(key to right))
            Extras.tagsOf(this, listOf(row.path))[row.path].orEmpty()
        }) {
            row.isDone = true
            update(row, it)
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
        // the last guess has been answered one by one
        val isAnswered = !row.isDone && row.isWaiting && tags.none { it.source == TAG_FROM_AGENT }
        // the same photo can lie in two folders
        rows.filter { it === row || it.key != null && it.key == row.key }.forEach {
            it.tags = tags
            it.isDone = row.isDone || isAnswered
            it.removed.addAll(row.removed)
            it.removed.retainAll(row.removed)
            binding.extrasList.adapter?.notifyItemChanged(rows.indexOf(it), Unit)
        }
        showDone()
        if (isAnswered && row.key != null) load({ Extras.dao(this).approve(mapOf(row.key to emptySet())) }) {}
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
        if (row.key == null) return
        chips.addView(makeChip(getString(if (row.isDone) R.string.agent_photo_done else if (row.isWaiting) R.string.agent_accept_photo else R.string.agent_accept_nothing), if (row.isDone) ChipLook.OFF else ChipLook.WANTED).apply {
            id = R.id.agent_accept_photo
            if (!row.isDone) setOnClickListener { acceptRest(row) } else isEnabled = false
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
                val full = ViewGroup.LayoutParams.MATCH_PARENT
                addView(FrameLayout(parent.context).apply { addView(image, FrameLayout.LayoutParams(full, full)) }, LinearLayout.LayoutParams((112 * dp).toInt(), (148 * dp).toInt()).apply { marginEnd = margin * 3 / 4 })
                addView(chips, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            return Holder(image, chips, view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = rows[position]
            holder.image.contentDescription = File(row.path).name
            tiles.show(holder.image, row.cover, 400)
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

        override fun onViewRecycled(holder: Holder) = tiles.drop(holder.image)
    }

    companion object {
        const val NOTE = "note"
    }
}
