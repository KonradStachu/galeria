package org.fossify.gallery.extras

import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beInvisible
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyEditText
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ItemTagBinding
import java.io.File

/** Names proposed for comics. One can be changed before it is used, and what was just used can be taken back. */
class ComicNamesActivity : ExtrasListActivity() {
    private class Row(val key: String, var path: String, var cover: String, var name: String) {
        /** What it was called before, null until the new name is used. */
        var before: String? = null
    }

    private class Holder(val views: ItemTagBinding) : RecyclerView.ViewHolder(views.root)

    private var rows = ArrayList<Row>()
    private val waiting get() = rows.filter { it.before == null }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.comic_names)
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        binding.extrasHeader.addView(MyTextView(this).apply {
            setText(R.string.comic_names_help)
            alpha = 0.7f
            setPadding(margin, 0, margin, margin / 2)
        })
        binding.extrasHeader.beVisible()
        binding.extrasPlaceholder.setText(R.string.comic_names_none)
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = Adapter()
        binding.extrasButton.setOnClickListener {
            ConfirmationDialog(this, getString(R.string.comic_names_all_question, waiting.size), positive = R.string.comic_name_use) { use(waiting) }
        }
        load({ ComicNames.proposals(this) }) { found ->
            rows = found.mapTo(ArrayList()) { Row(it.key, it.path, it.cover, it.name) }
            show()
        }
    }

    private fun show() {
        binding.extrasList.adapter?.notifyDataSetChanged()
        binding.extrasPlaceholder.beVisibleIf(rows.isEmpty())
        binding.extrasButton.beVisibleIf(waiting.isNotEmpty())
        binding.extrasButton.text = getString(R.string.comic_names_all, waiting.size)
    }

    private fun use(chosen: List<Row>) {
        binding.extrasButton.isEnabled = false
        load({ chosen.map { it to ComicNames.use(this, it.path, it.key, it.name) } }) { done ->
            binding.extrasButton.isEnabled = true
            done.forEach { (row, path) -> if (path != null) row.goTo(path, File(row.path).name) }
            val failed = done.count { it.second == null }
            if (failed > 0) toast(getString(R.string.comic_names_failed, failed), android.widget.Toast.LENGTH_LONG)
            show()
        }
    }

    private fun Row.goTo(new: String, old: String?) {
        cover = new + cover.drop(path.length)
        path = new
        before = old
    }

    private fun takeBack(row: Row) = load({
        ComicMove.rename(this, row.path, row.before!!)?.also { Extras.dao(this).putComicName(ComicName(row.key, row.name, ComicNames.PROPOSED)) }
    }) { path ->
        if (path != null) row.goTo(path, null) else toast(getString(R.string.comic_names_failed, 1), android.widget.Toast.LENGTH_LONG)
        show()
    }

    private fun refuse(row: Row) = load({ Extras.dao(this).putComicName(ComicName(row.key, row.name, ComicNames.REFUSED)) }) {
        rows.remove(row)
        show()
    }

    private fun change(row: Row) {
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.big_margin)
        val input = MyEditText(this).apply {
            id = R.id.comic_name_field
            setText(row.name)
            setSingleLine()
        }
        val holder = FrameLayout(this).apply {
            setPadding(margin, margin / 2, margin, 0)
            addView(input)
        }
        getAlertDialogBuilder()
            .setPositiveButton(R.string.comic_name_use) { _, _ ->
                val name = ComicNames.clean(input.text.toString()) ?: return@setPositiveButton toast(R.string.comic_name_wrong)
                row.name = name
                use(listOf(row))
            }
            .setNeutralButton(R.string.comic_plot) { _, _ -> showPlot(row.path) }
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply { setupDialogStuff(holder, this, titleText = File(row.path).name) }
    }

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(ItemTagBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.views) {
            val row = rows[position]
            val color = getProperTextColor()
            val before = row.before
            tagCover.background = rounded(color.adjustAlpha(0.08f), 12 * resources.displayMetrics.density)
            tagCover.clipToOutline = true
            tagCover.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            tagCover.showPhoto(row.cover, tagCover.layoutParams.width)
            tagName.text = if (before != null) File(row.path).name else row.name
            tagName.setTextColor(color)
            tagRecipe.text = getString(if (before != null) R.string.comic_name_before else R.string.comic_name_now, before ?: File(row.path).name)
            tagRecipe.setTextColor(color.adjustAlpha(0.7f))
            tagRecipe.beVisible()
            tagCount.beGone()
            if (before != null) {
                tagLike.setImageResource(org.fossify.commons.R.drawable.ic_reset_vector)
                tagLike.contentDescription = getString(R.string.comic_name_undo)
                tagLike.applyColorFilter(color)
                tagLike.setOnClickListener { takeBack(row) }
                tagMenu.beInvisible()
                tagHolder.setOnClickListener { showPlot(row.path) }
                return@with
            }
            tagLike.setImageResource(org.fossify.commons.R.drawable.ic_check_vector)
            tagLike.contentDescription = getString(R.string.comic_name_use)
            tagLike.applyColorFilter(TagManagerActivity.ACCEPT_COLOR)
            tagLike.setOnClickListener { use(listOf(row)) }
            tagMenu.beVisible()
            tagMenu.setImageResource(org.fossify.commons.R.drawable.ic_cross_vector)
            tagMenu.contentDescription = getString(R.string.comic_name_refuse)
            tagMenu.applyColorFilter(TagManagerActivity.BAN_COLOR)
            tagMenu.setOnClickListener { refuse(row) }
            tagHolder.setOnClickListener { change(row) }
        }
    }
}
