package org.fossify.gallery.extras

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.PopupMenu
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.views.MyEditText
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ItemTagBinding

/** Every tag with its number of photos, own ones before those of the agent. A liked tag comes first when shuffling and shows up more often in the feed. */
class TagManagerActivity : ExtrasListActivity() {
    private class Row(val tag: String, val count: Int, val isLiked: Boolean, val isMain: Boolean)

    private var rows = emptyList<Row>()
    private val tagsAdapter = TagsAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.menu.add(R.string.tag_history).setOnMenuItemClickListener {
            TagHistoryActivity.start(this)
            true
        }
        binding.extrasToolbar.setTitle(R.string.tags)
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = tagsAdapter
        binding.extrasPlaceholder.setText(R.string.tags_empty)
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() = load({
        val dao = Extras.dao(this)
        val liked = dao.likedTags().toSet()
        val main = dao.mainTags().toSet()
        // only what is on this phone, a tag may also belong to photos deleted long ago
        val paths = Extras.visibleMedia(this, withVideos = true).map { it.path } + Extras.comics(this).map { it.path }
        val counts = Extras.tagsOf(this, paths).values.flatten().groupingBy { it.tag }.eachCount()
        (dao.tagCounts().map { it.tag } + liked + main).distinct().map { Row(it, counts[it] ?: 0, it in liked, it in main) }
            .sortedWith(compareByDescending<Row> { it.isMain }.thenByDescending { it.isLiked }.thenByDescending { it.count }.thenBy { it.tag })
    }) {
        rows = it
        tagsAdapter.notifyDataSetChanged()
        binding.extrasPlaceholder.beVisibleIf(it.isEmpty())
    }

    private fun toggleLike(row: Row) = load({
        val dao = Extras.dao(this)
        if (row.isLiked) dao.unlikeTag(row.tag) else dao.likeTags(listOf(LikedTag(row.tag)))
    }) { reload() }

    private fun showMenu(view: View, row: Row) {
        PopupMenu(this, view).apply {
            if (!row.isMain) menu.add(0, 3, 0, R.string.tag_make_main)
            menu.add(0, 1, 1, org.fossify.commons.R.string.rename)
            menu.add(0, 4, 3, R.string.tag_history)
            menu.add(0, 2, 2, org.fossify.commons.R.string.delete)
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> rename(row)
                    4 -> TagHistoryActivity.start(this@TagManagerActivity, row.tag)
                    3 -> load({ Extras.dao(this@TagManagerActivity).addMainTags(listOf(MainTag(row.tag))) }) { reload() }
                    else -> ConfirmationDialog(this@TagManagerActivity, getString(R.string.tag_delete_question, row.tag, row.count)) {
                        load({ Extras.dao(this@TagManagerActivity).removeTag(row.tag) }) { reload() }
                    }
                }
                true
            }
        }.show()
    }

    private fun rename(row: Row) {
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.big_margin)
        val input = MyEditText(this).apply {
            setText(row.tag)
            setSingleLine()
        }
        val holder = FrameLayout(this).apply {
            setPadding(margin, margin / 2, margin, 0)
            addView(input)
        }
        getAlertDialogBuilder()
            .setPositiveButton(org.fossify.commons.R.string.ok) { _, _ ->
                val name = cleanTag(input.text.toString())
                if (name.isNotEmpty()) load({ Extras.dao(this).renameTag(row.tag, name) }) { reload() }
            }
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply { setupDialogStuff(holder, this, org.fossify.commons.R.string.rename) }
    }

    private class Holder(val views: ItemTagBinding) : RecyclerView.ViewHolder(views.root)

    private inner class TagsAdapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(ItemTagBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.views) {
            val row = rows[position]
            val color = getProperTextColor()
            tagName.text = row.tag
            tagName.setTextColor(color)
            tagCount.text = if (row.isMain) row.count.toString() else "${row.count}  ·  AI"
            tagCount.setTextColor(color.adjustAlpha(0.7f))
            tagLike.setImageResource(if (row.isLiked) R.drawable.ic_heart_filled_vector else R.drawable.ic_heart_outline_vector)
            tagLike.applyColorFilter(if (row.isLiked) RandomActivity.LIKED_COLOR else color)
            tagMenu.applyColorFilter(color)
            tagLike.setOnClickListener { toggleLike(row) }
            tagMenu.setOnClickListener { showMenu(it, row) }
            tagHolder.setOnClickListener { TagsActivity.start(this@TagManagerActivity, tag = row.tag) }
        }
    }
}
