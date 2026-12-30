package org.fossify.gallery.extras

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.getParentPath
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.isExternalStorageManager
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.isRPlus
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.dialogs.GrantAllFilesDialog
import org.fossify.gallery.dialogs.PickDirectoryDialog

/** Folders proposed by the agent. Nothing moves before a button is pressed, and the last move can be undone. */
class FolderMatchActivity : ExtrasListActivity() {
    private class Header(val home: String?, val folder: String?, val photos: List<Match>)

    private class HeaderHolder(val title: MyTextView, val button: MaterialButton, val keep: MaterialButton, view: View) : RecyclerView.ViewHolder(view)

    private class PhotoHolder(val image: ImageView) : RecyclerView.ViewHolder(image)

    private var matches = ArrayList<Match>()
    private var right = 0
    private var checked = 0
    private var seen = -1
    private val isCheck get() = seen >= 0
    private var rows = emptyList<Any>()
    private lateinit var summary: MyTextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.sort_title)
        binding.extrasToolbar.menu.add(0, UNDO, 0, R.string.sort_undo)
        binding.extrasToolbar.setOnMenuItemClickListener {
            load({ FolderMatcher.undo(this) }) { count ->
                toast(getString(R.string.sort_undone, count))
                reload()
            }
            true
        }
        addCancel(binding.extrasToolbar) { if (FolderMatcher.canUndo(this)) reload() else finish() }
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        summary = MyTextView(this).apply {
            alpha = 0.7f
            setPadding(margin, 0, margin, margin / 2)
        }
        binding.extrasHeader.addView(summary)
        binding.extrasPlaceholder.setText(R.string.sort_empty)
        binding.extrasList.layoutManager = GridLayoutManager(this, COLUMNS).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if (rows[position] is Header) COLUMNS else 1
            }
        }
        binding.extrasList.adapter = Adapter()
        binding.extrasButton.setOnClickListener { move(matches.filter { it.folder != null }) }
        reload()
    }

    private fun reload() = load({ FolderMatcher.last(this) }) {
        matches = ArrayList(it?.matches.orEmpty())
        right = it?.right ?: 0
        checked = it?.checked ?: 0
        seen = it?.seen ?: -1
        binding.extrasToolbar.setTitle(if (isCheck) R.string.agent_check_folder else R.string.sort_title)
        binding.extrasPlaceholder.setText(if (isCheck) R.string.check_folder_empty else R.string.sort_empty)
        show()
    }

    private fun show() {
        // the biggest groups first, the unknown ones at the end
        val groups = matches.groupBy { (if (isCheck) it.path.getParentPath() else null) to it.folder }.entries.sortedWith(compareBy({ it.key.second == null }, { -it.value.size }))
        rows = groups.flatMap { (way, list) -> listOf(Header(way.first, way.second, list)) + list }
        binding.extrasList.adapter?.notifyDataSetChanged()
        val sure = matches.count { it.folder != null }
        binding.extrasButton.text = getString(R.string.sort_move_all, sure)
        binding.extrasButton.beVisibleIf(sure > 0)
        binding.extrasPlaceholder.beVisibleIf(matches.isEmpty())
        binding.extrasToolbar.menu.findItem(UNDO).isVisible = FolderMatcher.canUndo(this)
        summary.setTextColor(getProperTextColor())
        summary.text = listOfNotNull(getString(if (isCheck) R.string.check_folder_help else R.string.sort_help), if (checked > 0) getString(R.string.sort_checked, right, checked) else null).joinToString(" ")
        binding.extrasHeader.beVisibleIf(matches.isNotEmpty())
    }

    private fun changed() {
        val now = Matching(ArrayList(matches), right, checked, seen)
        load({ FolderMatcher.save(this, now) }) {}
        show()
    }

    private fun move(chosen: List<Match>) {
        if (chosen.isEmpty()) return
        if (isRPlus() && !isExternalStorageManager()) {
            GrantAllFilesDialog(this)
            return
        }
        binding.extrasButton.isEnabled = false
        load({ FolderMatcher.move(this, chosen) }) { done ->
            binding.extrasButton.isEnabled = true
            matches.removeAll(done.toSet())
            toast(getString(R.string.sort_moved, done.size))
            changed()
        }
    }

    /** Photos of a story stay together, whatever is chosen for one of them. */
    private fun together(match: Match) = if (match.group == null) listOf(match) else matches.filter { it.group == match.group }

    /** In a check this also tells the agent that the photos are where they belong. */
    private fun leave(list: List<Match>) {
        matches.removeAll(list.toSet())
        if (isCheck) load({ FolderMatcher.keep(this, list) }) {}
        changed()
    }

    private fun choose(list: List<Match>, folder: String) {
        list.forEach { it.folder = folder }
        changed()
    }

    private fun chooseOther(list: List<Match>) = PickDirectoryDialog(this, "", true, false, true, false) { choose(list, it) }

    private fun showMenu(view: View, match: Match) = PopupMenu(this, view).apply {
        match.options.filter { it != match.folder }.forEachIndexed { i, folder ->
            menu.add(0, i, i, shortPath(folder)).setOnMenuItemClickListener {
                choose(together(match), folder)
                true
            }
        }
        menu.add(0, 10, 10, R.string.sort_other).setOnMenuItemClickListener {
            chooseOther(together(match))
            true
        }
        menu.add(0, 11, 11, if (isCheck) R.string.check_folder_keep else R.string.sort_skip).setOnMenuItemClickListener {
            leave(together(match))
            true
        }
        menu.add(0, 12, 12, R.string.sort_show).setOnMenuItemClickListener {
            PeekDialog(this@FolderMatchActivity, listOf(match.path), 0, canOpen = true).show()
            true
        }
        show()
    }

    /** Two folders can have the same name, so the one above is shown too. */
    private fun shortPath(path: String) = "${path.getParentPath().getFilenameFromPath()} › ${path.getFilenameFromPath()}"

    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val dp = resources.displayMetrics.density

        override fun getItemCount() = rows.size

        override fun getItemViewType(position: Int) = if (rows[position] is Header) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            if (viewType == 1) {
                val gap = (1.5f * dp).toInt()
                return PhotoHolder(ImageView(parent.context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = GridLayoutManager.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (124 * dp).toInt()).apply { setMargins(gap, gap, gap, gap) }
                })
            }
            val margin = (16 * dp).toInt()
            val title = MyTextView(parent.context).apply { textSize = 17f }
            fun button() = MaterialButton(parent.context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            val move = button()
            val keep = button()
            val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
            val view = LinearLayout(parent.context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(margin, margin / 2, margin, 0)
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap)
                if (isCheck) {
                    // two folder names and two buttons do not fit next to each other
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.START
                    addView(title)
                    addView(LinearLayout(parent.context).apply {
                        addView(move, LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = margin / 2 })
                        addView(keep)
                    })
                } else {
                    addView(title, LinearLayout.LayoutParams(0, wrap, 1f))
                    addView(move)
                }
            }
            return HeaderHolder(title, move, keep, view)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val row = rows[position]
            if (holder is PhotoHolder && row is Match) {
                holder.image.contentDescription = row.path.getFilenameFromPath()
                holder.image.showPhoto(row.path, 300)
                holder.image.setOnClickListener { showMenu(it, row) }
            } else if (holder is HeaderHolder && row is Header) {
                val text = getProperTextColor()
                holder.title.setTextColor(text)
                val target = row.folder?.let(::shortPath) ?: getString(R.string.sort_unknown)
                holder.title.text = "${if (row.home == null) target else getString(R.string.check_folder_way, shortPath(row.home), target)}  ·  ${row.photos.size}"
                holder.keep.setText(R.string.check_folder_keep)
                holder.keep.setTextColor(text)
                holder.keep.setOnClickListener { leave(row.photos) }
                holder.button.setTextColor(text)
                holder.button.setText(if (row.folder == null) R.string.sort_choose else R.string.sort_move)
                holder.button.beVisible()
                holder.button.setOnClickListener {
                    if (row.folder == null) chooseOther(row.photos) else move(row.photos)
                }
            }
        }

        override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
            if (holder is PhotoHolder) holder.image.showPhoto(null)
        }
    }

    private companion object {
        const val COLUMNS = 4
        const val UNDO = 1
    }
}
