package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.formatSize
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.humanizePath
import org.fossify.commons.extensions.toast
import org.fossify.commons.models.FileDirItem
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ItemDuplicateBinding
import org.fossify.gallery.databinding.ThumbnailSectionBinding
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.handleMediaManagementPrompt
import java.io.File

/** Lists identical files and removes the extra copies after a confirmation. One copy always stays. */
class DuplicatesActivity : ExtrasListActivity() {
    private var groups = emptyList<List<File>>()
    private var rows = emptyList<Any>()
    private val checked = HashSet<String>()
    private val filesAdapter = FilesAdapter()

    @Volatile
    private var isCancelled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.duplicates)
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = filesAdapter
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        binding.extrasHeader.addView(MyTextView(this).apply {
            setText(R.string.duplicates_hint)
            setPadding(margin, margin / 2, margin, 0)
        })
        binding.extrasButton.setOnClickListener { askToDelete() }
        scan()
    }

    override fun onDestroy() {
        super.onDestroy()
        isCancelled = true
    }

    private fun scan() {
        binding.extrasPlaceholder.setText(R.string.duplicates_preparing)
        binding.extrasPlaceholder.beVisible()
        binding.extrasHeader.beGone()
        binding.extrasButton.beGone()
        val folder = intent.getStringExtra(SCOPE_FOLDER).orEmpty()
        load({
            val paths = Extras.visibleMedia(this, folder, withVideos = true).map { it.path }
            var shown = 0L
            findDuplicates(paths, { isCancelled }) { done, total ->
                val time = System.currentTimeMillis()
                if (time - shown > 200) {
                    shown = time
                    runOnUiThread { binding.extrasPlaceholder.text = getString(R.string.duplicates_scanning, done, total) }
                }
            }
        }) { found ->
            groups = found
            checked.clear()
            found.forEach { group -> group.drop(1).forEach { checked.add(it.path) } }
            rows = found.flatMap { listOf<Any>(it) + it }
            filesAdapter.notifyDataSetChanged()
            binding.extrasPlaceholder.setText(R.string.duplicates_none)
            binding.extrasPlaceholder.beVisibleIf(found.isEmpty())
            binding.extrasHeader.beVisibleIf(found.isNotEmpty())
            updateButton()
        }
    }

    private fun updateButton() {
        val size = groups.sumOf { group -> group.count { it.path in checked } * group[0].length() }
        binding.extrasButton.text = getString(R.string.duplicates_delete, checked.size, size.formatSize())
        binding.extrasButton.beVisibleIf(checked.isNotEmpty())
    }

    private fun toggle(file: File) {
        val group = groups.first { it.contains(file) }
        if (file.path !in checked && group.count { it.path !in checked } == 1) {
            toast(R.string.duplicates_keep_one)
            return
        }
        if (!checked.remove(file.path)) checked.add(file.path)
        filesAdapter.notifyDataSetChanged()
        updateButton()
    }

    private fun askToDelete() {
        val toBin = config.useRecycleBin
        val question = if (toBin) R.string.duplicates_confirm_bin else R.string.duplicates_confirm_forever
        ConfirmationDialog(this, getString(question, checked.size)) {
            handleMediaManagementPrompt { deleteChecked(toBin) }
        }
    }

    private fun deleteChecked(toBin: Boolean) {
        binding.extrasButton.isEnabled = false
        load({
            // things may have changed since the scan: the copy that stays must exist and still be identical
            groups.flatMap { group ->
                val keep = group.filter { it.path !in checked }.firstNotNullOfOrNull { fullHash(it) }
                if (keep == null) emptyList() else group.filter { it.path in checked && fullHash(it) == keep }
            }.map { FileDirItem(it.path, it.name, false, 0, it.length(), it.lastModified()) }
        }) { items ->
            removePhotos(ArrayList(items), toBin) { success ->
                if (!isDestroyed) {
                    binding.extrasButton.isEnabled = true
                    if (success) toast(getString(R.string.duplicates_removed, items.size))
                    scan()
                }
            }
        }
    }

    private class FileHolder(val views: ItemDuplicateBinding) : RecyclerView.ViewHolder(views.root)
    private class TitleHolder(val views: ThumbnailSectionBinding) : RecyclerView.ViewHolder(views.root)

    private inner class FilesAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = rows.size

        override fun getItemViewType(position: Int) = if (rows[position] is File) 1 else 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = if (viewType == 1) {
            FileHolder(ItemDuplicateBinding.inflate(layoutInflater, parent, false))
        } else {
            TitleHolder(ThumbnailSectionBinding.inflate(layoutInflater, parent, false))
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val row = rows[position]
            if (holder is FileHolder && row is File) {
                with(holder.views) {
                    duplicatePhoto.showPhoto(row.path)
                    duplicatePath.text = humanizePath(row.path)
                    duplicatePath.setTextColor(getProperTextColor())
                    duplicateCheck.setColors(getProperTextColor(), getProperPrimaryColor(), getProperBackgroundColor())
                    duplicateCheck.isChecked = row.path in checked
                    duplicateHolder.setOnClickListener { toggle(row) }
                }
            } else if (holder is TitleHolder && row is List<*>) {
                val size = (row.first() as File).length().formatSize()
                holder.views.thumbnailSection.text = getString(R.string.duplicates_group, row.size, size)
                holder.views.thumbnailSection.setTextColor(getProperTextColor())
            }
        }
    }

    companion object {
        fun start(context: Context, folder: String) =
            context.startActivity(Intent(context, DuplicatesActivity::class.java).putExtra(SCOPE_FOLDER, folder))
    }
}
