package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import com.google.android.material.chip.ChipGroup
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.deleteFiles
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.recycleBinPath
import org.fossify.commons.extensions.toast
import org.fossify.commons.models.FileDirItem
import org.fossify.commons.views.MyGridLayoutManager
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.adapters.MediaAdapter
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.deleteDBPath
import org.fossify.gallery.extensions.movePathsInRecycleBin
import org.fossify.gallery.interfaces.MediaOperationsListener
import org.fossify.gallery.models.Directory
import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailFolders
import org.fossify.gallery.models.ThumbnailItem
import org.fossify.commons.helpers.VIEW_TYPE_GRID

/** Every photo with the chosen tags, no matter which folder it is in. */
class TagsActivity : ExtrasListActivity(), MediaOperationsListener {
    private val include = LinkedHashSet<String>()
    private val exclude = LinkedHashSet<String>()
    private var folder = ""
    private var isLimitedToFolder = false
    private var media = emptyList<Medium>()
    private var tagsByPath = emptyMap<String, Set<String>>()
    private var results = emptyList<Medium>()
    private var comics = emptyList<Comic>()
    private var foundComics = emptyList<Comic>()
    private var areComicsExpanded = false
    private lateinit var chips: ChipGroup
    private lateinit var hint: MyTextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        folder = intent.getStringExtra(SCOPE_FOLDER).orEmpty()
        isLimitedToFolder = savedInstanceState?.getBoolean(LIMITED) ?: (folder.isNotEmpty() && intent.getStringExtra(TAG) == null)
        intent.getStringExtra(TAG)?.let(include::add)
        savedInstanceState?.getStringArrayList(INCLUDE)?.let(include::addAll)
        savedInstanceState?.getStringArrayList(EXCLUDE)?.let(exclude::addAll)

        binding.extrasToolbar.setTitle(R.string.tags_filter)
        binding.extrasToolbar.inflateMenu(R.menu.menu_tag_results)
        binding.extrasToolbar.setOnMenuItemClickListener {
            if (it.itemId == R.id.shuffle) {
                if (results.isEmpty()) {
                    toast(R.string.nothing_to_shuffle)
                } else {
                    RandomActivity.startTags(this, if (isLimitedToFolder) folder else "", include, exclude)
                }
            } else {
                include.clear()
                exclude.clear()
                show()
            }
            true
        }

        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        hint = MyTextView(this).apply { setText(R.string.tags_hint) }
        chips = ChipGroup(this)
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.setMargins(margin, 0, margin, margin / 2)
        binding.extrasHeader.addView(hint, params)
        // a long list of tags scrolls inside a third of the screen, photos keep the rest
        val scroll = object : android.widget.ScrollView(this) {
            override fun onMeasure(width: Int, height: Int) =
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(resources.displayMetrics.heightPixels / 3, MeasureSpec.AT_MOST))
        }
        scroll.addView(chips)
        binding.extrasHeader.addView(scroll, LinearLayout.LayoutParams(params))
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(LIMITED, isLimitedToFolder)
        outState.putStringArrayList(INCLUDE, ArrayList(include))
        outState.putStringArrayList(EXCLUDE, ArrayList(exclude))
    }

    private fun reload() = load({
        val found = (Extras.visibleMedia(this, withVideos = true) + if (folder.isEmpty()) emptyList() else Extras.visibleMedia(this, folder, true))
            .distinctBy { it.path }
        val withComics = Extras.comics(this)
        val tagged = Extras.tagsOf(this, found.map { it.path } + withComics.map { it.path })
        Triple(found, withComics, tagged.mapValues { entry -> entry.value.map { it.tag }.toSet() })
    }) { (found, withComics, tags) ->
        comics = withComics
        media = found.sortedByDescending { it.modified }
        tagsByPath = tags
        show()
    }

    private fun show() {
        val inFolder = media.filter { !isLimitedToFolder || with(FolderTree) { it.path.isInside(folder) } }
        val counts = HashMap<String, Int>()
        val comicsHere = comics.filter { !isLimitedToFolder || with(FolderTree) { it.path.isInside(folder) } }
        (inFolder.map { it.path } + comicsHere.map { it.path }).forEach { path ->
            tagsByPath[path].orEmpty().forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        // a chosen tag whose last photo is gone must stay visible, otherwise it could not be turned off
        (include + exclude).forEach { counts.putIfAbsent(it, 0) }

        chips.removeAllViews()
        if (folder.isNotEmpty()) {
            val label = if (isLimitedToFolder) getString(R.string.tags_scope_here, folder.getFilenameFromPath()) else getString(R.string.tags_scope_all)
            chips.addView(makeChip(label, ChipLook.AGENT).apply {
                setOnClickListener {
                    isLimitedToFolder = !isLimitedToFolder
                    show()
                }
            })
        }
        counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).forEach { (tag, count) ->
            val look = if (tag in include) ChipLook.ON else if (tag in exclude) ChipLook.EXCLUDED else ChipLook.OFF
            val label = if (tag in exclude) "✕ $tag" else "$tag  $count"
            chips.addView(makeChip(label, look).apply {
                setOnClickListener {
                    when (tag) {
                        in include -> { include.remove(tag); exclude.add(tag) }
                        in exclude -> exclude.remove(tag)
                        else -> include.add(tag)
                    }
                    show()
                }
            })
        }

        val hasTags = counts.isNotEmpty()
        binding.extrasHeader.beVisibleIf(hasTags || folder.isNotEmpty())
        hint.beVisibleIf(hasTags)
        results = if (include.isEmpty() && exclude.isEmpty()) {
            inFolder.filter { tagsByPath[it.path].orEmpty().isNotEmpty() }
        } else {
            inFolder.filter { matchesTags(tagsByPath[it.path].orEmpty(), include, exclude) }
        }
        foundComics = comicsHere.filter {
            val tags = tagsByPath[it.path].orEmpty()
            tags.isNotEmpty() && matchesTags(tags, include, exclude)
        }
        binding.extrasPlaceholder.setText(if (hasTags) R.string.tags_no_results else R.string.tags_empty)
        binding.extrasPlaceholder.beVisibleIf(results.isEmpty() && foundComics.isEmpty())
        showGrid()
    }

    private fun showGrid() {
        val items = ArrayList<ThumbnailItem>()
        if (foundComics.isNotEmpty()) {
            // a comic is one cover here, its pages are not mixed with photos
            items.add(ThumbnailFolders(foundComics.map { comic ->
                Directory(null, comic.path, comic.pages[0].path, comic.name, comic.pages.size, 0, 0, 0, 0, 0, "")
            }, areComicsExpanded))
        }
        items.addAll(results)
        val current = binding.extrasList.adapter as? MediaAdapter
        if (current != null) {
            current.updateMedia(items)
            return
        }

        val isGrid = config.getFolderViewType("") == VIEW_TYPE_GRID
        val adapter = MediaAdapter(this, items, this, false, false, "", binding.extrasList) { item ->
            if (item is Medium) openItem(item)
        }
        adapter.onFolderClick = {
            startActivity(
                Intent(this, org.fossify.gallery.activities.MediaActivity::class.java).putExtra(org.fossify.gallery.helpers.DIRECTORY, it.path)
            )
        }
        adapter.onFoldersToggle = {
            areComicsExpanded = !areComicsExpanded
            showGrid()
        }
        val columns = if (isGrid) config.mediaColumnCnt else 1
        binding.extrasList.layoutManager = MyGridLayoutManager(this, columns).apply {
            spanSizeLookup = object : androidx.recyclerview.widget.GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if (adapter.isFullWidth(position)) columns else 1
            }
        }
        binding.extrasList.adapter = adapter
    }

    private fun openItem(item: Medium) {
        if (item.isVideo()) {
            startActivity(
                Intent(this, org.fossify.gallery.activities.ViewPagerActivity::class.java)
                    .putExtra(org.fossify.gallery.helpers.PATH, item.path)
            )
            return
        }
        val photos = results.filter { !it.isVideo() }.map { it.path }
        RandomActivity.startList(this, photos, photos.indexOf(item.path).coerceAtLeast(0))
    }

    override fun refreshItems() {
        reload()
    }

    override fun tryDeleteFiles(fileDirItems: ArrayList<FileDirItem>, skipRecycleBin: Boolean) {
        removePhotos(fileDirItems, config.useRecycleBin && !skipRecycleBin) { reload() }
    }

    override fun selectedPaths(paths: ArrayList<String>) {}

    override fun updateMediaGridDecoration(media: ArrayList<ThumbnailItem>) {}

    companion object {
        private const val TAG = "tag"
        private const val LIMITED = "limited"
        private const val INCLUDE = "include"
        private const val EXCLUDE = "exclude"

        fun start(context: Context, folder: String = "", tag: String? = null) =
            context.startActivity(Intent(context, TagsActivity::class.java).putExtra(SCOPE_FOLDER, folder).putExtra(TAG, tag))
    }
}

/** Same steps as in the folder view: copy to the bin first, delete only when every copy is there. */
fun org.fossify.commons.activities.BaseSimpleActivity.removePhotos(items: ArrayList<FileDirItem>, toBin: Boolean, done: (Boolean) -> Unit) {
    if (items.isEmpty()) return done(true)
    val delete = {
        deleteFiles(items) { success ->
            org.fossify.commons.helpers.ensureBackgroundThread {
                items.filter { !java.io.File(it.path).exists() && (!toBin || it.path.startsWith(recycleBinPath)) }.forEach { deleteDBPath(it.path) }
                runOnUiThread {
                    if (!success) toast(org.fossify.commons.R.string.unknown_error_occurred)
                    done(success)
                }
            }
        }
    }
    if (toBin) {
        movePathsInRecycleBin(items.map { it.path } as ArrayList<String>) { success ->
            if (success) {
                delete()
            } else {
                toast(org.fossify.commons.R.string.unknown_error_occurred)
                runOnUiThread { done(false) }
            }
        }
    } else {
        delete()
    }
}
