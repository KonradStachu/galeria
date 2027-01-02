package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.isExternalStorageManager
import org.fossify.commons.extensions.rescanPaths
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.isRPlus
import org.fossify.commons.models.RadioItem
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.dialogs.GrantAllFilesDialog
import org.fossify.gallery.dialogs.PickDirectoryDialog
import org.fossify.gallery.extensions.mediaDB
import org.fossify.gallery.helpers.MediaFetcher
import java.io.File

/** Moves chosen photos into a new folder of a comic set, as pages numbered from 1. */
class AddComicActivity : StoryEditActivity() {
    override val nameHint: Int? = R.string.comic_name
    override val hintText = R.string.comic_hint
    override val buttonText = R.string.add_comic

    private var sets = emptyList<String>()
    private var set: String? = null
    private lateinit var setView: MyTextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.add_comic)
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        setView = MyTextView(this).apply {
            textSize = 16f
            setPadding(0, margin / 2, 0, margin / 2)
            setTextColor(getProperTextColor())
            setOnClickListener { chooseSet() }
        }
        binding.extrasHeader.addView(
            setView, 0,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(margin, 0, margin, 0) }
        )
        showSet()
        val restored = savedInstanceState?.getString(SET)
        load({ Folders.comicSets(this, MediaFetcher(this).getFoldersToScan()) }) {
            sets = it
            useSet(restored ?: it.lastOrNull(), keepName = restored != null)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SET, set)
    }

    override fun photosLoaded() = sortByName()

    private fun showSet() {
        setView.text = set?.let { getString(R.string.comic_put_into, File(it).name) } ?: getString(R.string.comic_choose_set)
    }

    private fun useSet(path: String?, keepName: Boolean = false) {
        set = path
        showSet()
        if (path != null && !keepName) {
            load({ File(path).list().orEmpty().toList() }) { existing -> name.setText(Folders.nextName(File(path).name, existing)) }
        }
    }

    private fun chooseSet() {
        val items = ArrayList(sets.mapIndexed { i, path -> RadioItem(i, File(path).name) })
        items.add(RadioItem(-1, getString(R.string.comic_other_folder)))
        RadioGroupDialog(this, items, sets.indexOf(set).takeIf { it >= 0 } ?: -2, R.string.type_comic_set) { choice ->
            if (choice as Int >= 0) {
                useSet(sets[choice])
            } else {
                PickDirectoryDialog(this, "", true, false, true, false) { path ->
                    // from now on it is a comic set
                    load({ Folders.setType(this, path, Folders.COMIC_SET) }) {
                        sets = (sets + path).distinct()
                        useSet(path)
                    }
                }
            }
        }
    }

    override fun save() {
        val parent = set
        val title = name.text.toString().trim()
        val pages = photos.mapNotNull { it.path }
        when {
            parent == null -> chooseSet()
            title.isEmpty() || title.contains('/') || title.startsWith(".") -> toast(R.string.comic_bad_name)
            pages.isEmpty() -> toast(R.string.nothing_to_shuffle)
            isRPlus() && !isExternalStorageManager() -> GrantAllFilesDialog(this)
            else -> {
                binding.extrasButton.isEnabled = false
                load({
                    val folder = File(parent, title)
                    if (folder.exists()) return@load null
                    val moved = moveAsPages(pages.map(::File), folder)
                    // the files were numbered in the order they were put here
                    ComicOrder.set(this, folder.path, ComicOrder.NAMES)
                    moved.forEach { (old, _) -> mediaDB.deleteMediumPath(old.path) }
                    rescanPaths(moved.flatMap { listOf(it.first.path, it.second.path) }) {}
                    moved.size
                }) { count ->
                    binding.extrasButton.isEnabled = true
                    when (count) {
                        null -> toast(R.string.comic_exists)
                        pages.size -> {
                            toast(getString(R.string.comic_added, title))
                            finish()
                        }
                        else -> {
                            toast(getString(R.string.comic_partly, count, pages.size))
                            finish()
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val SET = "comic_set"

        fun start(context: Context, paths: List<String>) =
            context.startActivity(Intent(context, AddComicActivity::class.java).putStringArrayListExtra(PATHS, ArrayList(paths)))
    }
}

/** Returns what was moved. A page is removed from its old place only when the new file is complete. */
fun moveAsPages(pages: List<File>, folder: File): List<Pair<File, File>> {
    if (!folder.mkdirs()) return emptyList()
    return pages.mapIndexedNotNull { i, page ->
        val target = File(folder, "${i + 1}.${page.extension.lowercase().ifEmpty { "jpg" }}")
        val size = page.length()
        val isMoved = !target.exists() && (page.renameTo(target) || try {
            page.copyTo(target)
            target.length() == size && page.delete()
        } catch (_: Exception) {
            false
        })
        if (isMoved) page to target else null
    }
}
