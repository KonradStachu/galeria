package org.fossify.gallery.extras

import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.isVideoFast
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.activities.MediaActivity
import org.fossify.gallery.activities.ViewPagerActivity
import org.fossify.gallery.helpers.DIRECTORY
import org.fossify.gallery.helpers.PATH
import java.io.File

/** Tags the agent has doubts about. Nothing changes without a tap, and every answer teaches it something. */
class TagCheckActivity : ExtrasListActivity() {
    private class Row(var doubt: TagDoubt, var cover: String?, val tags: LinkedHashSet<String>) {
        val path get() = doubt.path
        val isComic get() = cover != path
    }

    private class Holder(val image: ImageView, val chips: ChipGroup, val done: MaterialButton, view: LinearLayout) : RecyclerView.ViewHolder(view)

    private var rows = ArrayList<Row>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.agent_check_tags)
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        binding.extrasHeader.addView(MyTextView(this).apply {
            setText(R.string.check_tags_help)
            setTextColor(getProperTextColor())
            alpha = 0.7f
            setPadding(margin, 0, margin, margin / 2)
        })
        binding.extrasPlaceholder.setText(R.string.check_tags_empty)
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = Adapter()
        load({
            val doubts = TagCheck.last(this).doubts
            val tags = Extras.tagsOf(this, doubts.map { it.path })
            doubts.map { doubt ->
                val cover = if (File(doubt.path).isDirectory) ComicOrder.pages(this, doubt.path).firstOrNull()?.path else doubt.path
                Row(doubt, cover, tags[doubt.path].orEmpty().mapTo(LinkedHashSet()) { it.tag })
            }
        }) {
            rows = ArrayList(it)
            binding.extrasList.adapter?.notifyDataSetChanged()
            showEmpty()
        }
    }

    private fun showEmpty() {
        binding.extrasPlaceholder.beVisibleIf(rows.isEmpty())
        binding.extrasHeader.beVisibleIf(rows.isNotEmpty())
    }

    private fun set(row: Row, tag: String, isOn: Boolean) {
        if (isOn) row.tags.add(tag) else row.tags.remove(tag)
        binding.extrasList.adapter?.notifyItemChanged(rows.indexOf(row), Unit)
        load({ Extras.changeTags(this, listOf(row.path), if (isOn) setOf(tag) else emptySet(), if (isOn) emptySet() else setOf(tag)) }) {}
    }

    private fun finishRow(row: Row) {
        val at = rows.indexOf(row)
        if (at == -1) return
        rows.removeAt(at)
        binding.extrasList.adapter?.notifyItemRemoved(at)
        showEmpty()
        val right = row.doubt.wrong.filter { it in row.tags }
        val notNeeded = row.doubt.missing.filter { it !in row.tags }
        load({ TagCheck.settle(this, row.path, right, notNeeded) }) {}
    }

    private fun showTags(row: Row, chips: ChipGroup) {
        chips.removeAllViews()
        fun add(label: String, look: ChipLook, action: (() -> Unit)?) = chips.addView(makeChip(label, look).apply {
            if (action != null) setOnClickListener { action() } else isClickable = false
        })
        row.doubt.wrong.forEach { tag ->
            if (tag in row.tags) add("$tag ?", ChipLook.SOME) { set(row, tag, false) } else add("✕ $tag", ChipLook.EXCLUDED) { set(row, tag, true) }
        }
        row.doubt.missing.forEach { tag ->
            if (tag in row.tags) add("✓ $tag", ChipLook.ON) { set(row, tag, false) } else add("+ $tag", ChipLook.AGENT) { set(row, tag, true) }
        }
        // the others are only there for comparison
        row.tags.filter { it !in row.doubt.wrong && it !in row.doubt.missing }.sorted().forEach { add(it, ChipLook.OFF, null) }
    }

    private fun open(row: Row) = when {
        row.isComic -> startActivity(Intent(this, MediaActivity::class.java).putExtra(DIRECTORY, row.path))
        row.path.isVideoFast() -> startActivity(Intent(this, ViewPagerActivity::class.java).putExtra(PATH, row.path))
        else -> PeekDialog(this, listOf(row.path), 0, canOpen = true, tagsTaken = { gone ->
            row.tags.removeAll(gone[row.path].orEmpty())
            binding.extrasList.adapter?.notifyItemChanged(rows.indexOf(row), Unit)
        }, moved = { old, new ->
            row.doubt = TagDoubt(new, row.doubt.wrong, row.doubt.missing)
            row.cover = new
            load({ TagCheck.moved(this, old, new) }) {}
        }).show()
    }

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        private val dp = resources.displayMetrics.density

        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val margin = (16 * dp).toInt()
            val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
            val image = ImageView(parent.context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            val chips = ChipGroup(parent.context)
            val done = MaterialButton(parent.context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                setText(R.string.check_tags_done_row)
                setTextColor(getProperTextColor())
            }
            val side = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                addView(chips)
                addView(done, LinearLayout.LayoutParams(wrap, wrap))
            }
            val view = LinearLayout(parent.context).apply {
                setPadding(margin, margin / 2, margin, margin / 2)
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap)
                addView(image, LinearLayout.LayoutParams((132 * dp).toInt(), (176 * dp).toInt()).apply { marginEnd = margin * 3 / 4 })
                addView(side, LinearLayout.LayoutParams(0, wrap, 1f))
            }
            return Holder(image, chips, done, view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = rows[position]
            holder.image.contentDescription = File(row.path).name
            holder.image.showPhoto(row.cover, 500)
            holder.image.setOnClickListener { open(row) }
            holder.done.setOnClickListener { finishRow(row) }
            showTags(row, holder.chips)
        }

        override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
            // only the tags have changed, the photo would blink
            if (payloads.isEmpty()) super.onBindViewHolder(holder, position, payloads) else showTags(rows[position], holder.chips)
        }

        override fun onViewRecycled(holder: Holder) = holder.image.showPhoto(null)
    }
}
