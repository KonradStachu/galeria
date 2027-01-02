package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.OnBackPressedCallback
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.deleteFiles
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.recycleBinPath
import org.fossify.commons.extensions.toast
import org.fossify.commons.models.FileDirItem
import org.fossify.commons.views.MyEditText
import org.fossify.commons.views.MyGridLayoutManager
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.activities.MediaActivity
import org.fossify.gallery.adapters.MediaAdapter
import org.fossify.gallery.databinding.GalleryBottomBarBinding
import org.fossify.gallery.databinding.TagsGridBinding
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.deleteDBPath
import org.fossify.gallery.extensions.movePathsInRecycleBin
import org.fossify.gallery.helpers.DIRECTORY
import org.fossify.gallery.helpers.GridSpacingItemDecoration
import org.fossify.gallery.interfaces.MediaOperationsListener
import org.fossify.gallery.models.Directory
import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailFolders
import org.fossify.gallery.models.ThumbnailItem

/** All photos from every folder, narrowed down with tags. The other face of the gallery next to the folders. */
class TagsActivity : ExtrasListActivity(), MediaOperationsListener {
    private val include = LinkedHashSet<String>()
    private val exclude = LinkedHashSet<String>()
    private var seed = 0L
    private var isExpanded = false
    private var isFromFeed = false

    private var media = emptyList<Medium>()
    private var tagsByPath = emptyMap<String, Set<String>>()
    private var groups = emptyList<Folders.StoryGroup>()
    private var mainTags = emptySet<String>()
    private var recipes = emptyList<RecipePart>()
    private var comics = emptyList<Comic>()
    private var results = emptyList<Medium>()
    private var areComicsExpanded = false
    private var isLoaded = false

    private val gridBinding by lazy { TagsGridBinding.inflate(layoutInflater) }
    private val grid get() = gridBinding.tagsGrid
    private val frames by lazy { StoryFrames(this) }
    private lateinit var input: MyEditText
    private lateinit var arrow: ImageView
    private lateinit var count: MyTextView
    private lateinit var chosen: ChipGroup
    private lateinit var panel: ScrollView
    private lateinit var panelContent: LinearLayout

    private val collapseOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = expand(false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isFromFeed = intent.getStringExtra(TAG) != null
        intent.getStringExtra(TAG)?.takeIf { savedInstanceState == null }?.let(include::add)
        if (include.isNotEmpty()) seed = newSeed()
        savedInstanceState?.getStringArrayList(INCLUDE)?.let(include::addAll)
        savedInstanceState?.getStringArrayList(EXCLUDE)?.let(exclude::addAll)
        savedInstanceState?.getLong(SEED)?.let { seed = it }

        binding.extrasToolbar.inflateMenu(R.menu.menu_tag_results)
        bellMenu = binding.extrasToolbar.menu
        binding.extrasToolbar.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.play_results -> play()
                R.id.shuffle -> reorder(newSeed())
                R.id.order_newest -> reorder(0L)
                else -> {
                    include.clear()
                    exclude.clear()
                    seed = 0L
                    show()
                }
            }
            true
        }

        setupPanel()
        // set before the list is on the screen, both the list and its scroll bar count on it
        val columns = config.mediaColumnCnt
        grid.layoutManager = MyGridLayoutManager(this, columns).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if ((grid.adapter as? MediaAdapter)?.isFullWidth(position) == true) (grid.layoutManager as GridLayoutManager).spanCount else 1
            }
        }
        binding.extrasList.beGone()
        (binding.extrasList.parent as FrameLayout).addView(gridBinding.root, 0)
        grid.addItemDecoration(frames)
        grid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(list: RecyclerView, state: Int) {
                // the photos need the room now
                if (state == RecyclerView.SCROLL_STATE_DRAGGING) expand(false)
            }
        })
        if (!isFromFeed) {
            GalleryBottomBarBinding.inflate(layoutInflater, binding.extrasHolder, true).setup(this, isTagView = true) { finish() }
        }
        onBackPressedDispatcher.addCallback(this, collapseOnBack)
    }

    private fun setupPanel() {
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        val wide = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
        input = MyEditText(this).apply {
            id = R.id.tags_field
            setHint(R.string.tags_field)
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE
            setOnFocusChangeListener { _, hasFocus -> if (hasFocus) expand(true) }
            setOnClickListener { expand(true) }
            doAfterTextChanged { if (isExpanded) showPanel() else if (it?.isNotEmpty() == true) expand(true) }
            setOnEditorActionListener { _, _, _ ->
                hideKeyboard()
                true
            }
        }
        arrow = ImageView(this).apply {
            id = R.id.tags_arrow
            setImageResource(R.drawable.ic_expand_plain_vector)
            contentDescription = getString(R.string.tags_expand)
            setPadding(margin * 3 / 4, margin * 3 / 4, margin * 3 / 4, margin * 3 / 4)
            setOnClickListener { expand(!isExpanded) }
        }
        count = MyTextView(this).apply {
            id = R.id.tags_count
            alpha = 0.6f
            setPadding(margin / 4, 0, margin / 4, 0)
        }
        val size = (44 * resources.displayMetrics.density).toInt()
        val row = LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(arrow, LinearLayout.LayoutParams(size, size))
            addView(count, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        chosen = ChipGroup(this).apply { beGone() }
        panelContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panel = object : ScrollView(this) {
            override fun onMeasure(width: Int, height: Int) =
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(resources.displayMetrics.heightPixels * 2 / 5, MeasureSpec.AT_MOST))
        }
        panel.addView(panelContent)
        panel.beGone()
        with(binding.extrasHeader) {
            addView(chosen, wide().apply { setMargins(margin, 0, margin, margin / 4) })
            addView(panel, wide().apply { setMargins(margin, 0, margin, margin / 2) })
            beVisible()
        }
        // the first thing in the bar, in place of a title
        binding.extrasToolbar.addView(row, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // without this the field takes the focus, and the keyboard, at once
        binding.extrasCoordinator.isFocusableInTouchMode = true
        binding.extrasCoordinator.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        if (!isFromFeed) binding.extrasToolbar.navigationIcon = null
        input.setColors(getProperTextColor(), getProperPrimaryColor(), getProperBackgroundColor())
        arrow.applyColorFilter(getProperTextColor())
        count.setTextColor(getProperTextColor())
        reload()
    }

    /** Building the screen again would mean reading all the tags again, with nothing to see until then. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val manager = grid.layoutManager as GridLayoutManager
        val at = manager.findFirstVisibleItemPosition()
        manager.spanCount = config.mediaColumnCnt
        if (grid.adapter != null) {
            showGrid()
            grid.adapter?.notifyDataSetChanged()
        }
        if (at > 0) grid.scrollToPosition(at)
        panel.requestLayout()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(INCLUDE, ArrayList(include))
        outState.putStringArrayList(EXCLUDE, ArrayList(exclude))
        outState.putLong(SEED, seed)
    }

    /** With thousands of photos their tags take a moment, so the photos themselves come first. */
    private fun reload() {
        load({
            val found = Extras.visibleMedia(this, withVideos = true)
            val spare = Folders.spareCopies(found.mapTo(HashSet()) { it.path }, Folders.storyGroups(this))
            found.filter { it.path !in spare }.sortedByDescending { it.modified }
        }) { found ->
            media = found
            if (!isLoaded && include.isEmpty() && exclude.isEmpty()) show()
            load({
                val withComics = Extras.comics(this)
                val own = Extras.tagsOf(this, found.map { it.path } + withComics.map { it.path })
                    .mapValues { entry -> entry.value.mapTo(HashSet()) { it.tag } as Set<String> }
                    .toMutableMap()
                Extras.tagsOfComicSets(this, withComics).forEach { (path, tags) -> own[path] = own[path].orEmpty() + tags }
                val stories = Folders.storyGroups(this)
                Loaded(withComics, stories, withStories(own, found, stories), Extras.dao(this).mainTags().toSet(), Extras.dao(this).recipes())
            }) {
                comics = it.comics
                groups = it.groups
                tagsByPath = it.tags
                mainTags = it.main
                recipes = it.recipes
                isLoaded = true
                show()
            }
        }
    }

    private class Loaded(val comics: List<Comic>, val groups: List<Folders.StoryGroup>, val tags: Map<String, Set<String>>, val main: Set<String>, val recipes: List<RecipePart>)

    /** A story is one whole: every photo in it answers to the tags of all of them. */
    private fun withStories(own: Map<String, Set<String>>, media: List<Medium>, stories: List<Folders.StoryGroup>): Map<String, Set<String>> {
        val hearts = media.filter { it.isFavorite }.mapTo(HashSet()) { it.path }
        val best = bestPaths(this).toHashSet()
        val owner = media.map { it.path }.let { paths -> Folders.claim(paths, paths.toHashSet().let { here -> stories.map { it.within(here) } }) }
        val shared = owner.entries.groupBy({ it.value }, { it.key }).mapValues { (_, paths) -> marked(paths, own, hearts, best) }
        return own.mapValues { (path, _) -> owner[path]?.let(shared::get) ?: marked(listOf(path), own, hearts, best) }
    }

    private fun marked(paths: List<String>, own: Map<String, Set<String>>, hearts: Set<String>, best: Set<String>): Set<String> {
        val tags = paths.flatMapTo(HashSet()) { own[it].orEmpty() }
        // a film marked by the app still waits for real tags
        if (tags.all { it in FILE_TAGS }) tags.add(NO_TAGS)
        if (paths.any(hearts::contains)) tags.add(HEARTS)
        if (paths.any(best::contains)) tags.add(BEST_TAG)
        return tags
    }

    private fun newSeed() = System.nanoTime() or 1L

    private fun reorder(newSeed: Long) {
        seed = newSeed
        show()
        grid.scrollToPosition(0)
    }

    private fun show() {
        val ordered = if (seed == 0L) media else media.sortedBy { shuffleKey(it.path, seed) }
        val found = (if (include.isEmpty() && exclude.isEmpty()) ordered else ordered.filter { matchesTags(tagsByPath[it.path].orEmpty(), include, exclude) })
            // the best come first, then what has a heart, in the same order as the rest. All photos of a story count as one
            .sortedByDescending { photo -> tagsByPath[photo.path].orEmpty().let { if (BEST_TAG in it) 2 else if (photo.isFavorite || HEARTS in it) 1 else 0 } }
        val byPath = found.associateBy { it.path }
        results = Folders.gather(found.map { it.path }, groups.map { it.within(byPath.keys) }).map(byPath::getValue)
        frames.update(results.map { it.path }, groups)
        count.text = results.size.toString()
        binding.extrasToolbar.menu.findItem(R.id.order_newest).isVisible = seed != 0L
        binding.extrasToolbar.menu.findItem(R.id.play_results).isVisible = results.isNotEmpty()
        binding.extrasToolbar.menu.findItem(R.id.clear_tags).isVisible = include.isNotEmpty() || exclude.isNotEmpty()
        binding.extrasPlaceholder.setText(R.string.tags_no_results)
        binding.extrasPlaceholder.beVisibleIf(isLoaded && results.isEmpty() && foundComics().isEmpty())
        showChosen()
        if (isExpanded) showPanel()
        showGrid()
    }

    // ---- tags ----

    private fun expand(value: Boolean) {
        if (isExpanded == value) return
        isExpanded = value
        collapseOnBack.isEnabled = value
        arrow.animate().rotation(if (value) 180f else 0f).setDuration(150).start()
        panel.beVisibleIf(value)
        if (value) {
            showPanel()
        } else {
            input.setText("")
            input.clearFocus()
            hideKeyboard()
        }
        showChosen()
    }

    private fun label(tag: String) = when (tag) {
        NO_TAGS -> getString(R.string.tag_none)
        HEARTS -> "♥ ${getString(R.string.tag_hearts)}"
        BEST_TAG -> "\uD83D\uDD25 ${getString(R.string.best)}"
        else -> tag
    }

    private fun tagChip(tag: String, count: Int): Chip {
        val look = if (tag in include) ChipLook.ON else if (tag in exclude) ChipLook.EXCLUDED else ChipLook.OFF
        return makeChip(if (tag in exclude) "✕ ${label(tag)}" else "${label(tag)}  $count", look).apply {
            setOnClickListener {
                when (tag) {
                    in include -> {
                        include.remove(tag)
                        exclude.add(tag)
                    }
                    in exclude -> exclude.remove(tag)
                    else -> include.add(tag)
                }
                // every search shows its photos in another order
                seed = if (include.isEmpty() && exclude.isEmpty()) 0L else newSeed()
                show()
                grid.scrollToPosition(0)
            }
        }
    }

    private fun countTags(): Map<String, Int> {
        val counts = HashMap<String, Int>()
        media.forEach { photo -> tagsByPath[photo.path].orEmpty().forEach { counts[it] = (counts[it] ?: 0) + 1 } }
        // a tag that only comics have must be on the list too. Without tags they are not shown here
        comics.forEach { comic -> tagsByPath[comic.path].orEmpty().filter { it !in SPECIAL }.forEach { counts[it] = (counts[it] ?: 0) + 1 } }
        return counts
    }

    /** With the panel closed only the tags in use are shown. */
    private fun showChosen() {
        chosen.removeAllViews()
        val used = include + exclude
        chosen.beVisibleIf(!isExpanded && used.isNotEmpty())
        if (isExpanded || used.isEmpty()) return
        val counts = countTags()
        used.forEach { chosen.addView(tagChip(it, counts[it] ?: 0)) }
    }

    private fun showPanel() {
        val counts = countTags()
        val typed = cleanTag(input.text.toString())
        // a chosen tag whose last photo is gone must stay visible, otherwise it could not be turned off
        val all = (counts.keys + include + exclude).filter { it !in SPECIAL }
            .filter { typed.isEmpty() || it.contains(typed) || it in include || it in exclude }
            .sortedWith(compareByDescending<String> { counts[it] ?: 0 }.thenBy { it })
        val (mine, agents) = all.partition { it in mainTags || it !in counts }

        val scroll = panel.scrollY
        panelContent.removeAllViews()
        panelContent.addView(MyTextView(this).apply {
            setText(R.string.tags_help)
            alpha = 0.7f
        })
        if (typed.isEmpty()) section(null, listOf(BEST_TAG, HEARTS, NO_TAGS).filter { it in counts }.map { tagChip(it, counts[it] ?: 0) })
        section(if (agents.isEmpty()) null else R.string.tags_mine, mine.take(MAX_CHIPS).map { tagChip(it, counts[it] ?: 0) })
        val shown = all.toSet()
        val made = tagsMadeWith(recipes, typed).filter { it in counts && it !in shown }.sortedWith(compareByDescending<String> { counts[it] ?: 0 }.thenBy { it })
        section(R.string.tags_made_with, made.take(MAX_CHIPS).map { tagChip(it, counts[it] ?: 0) })
        val without = tagsMadeWith(recipes, typed, true).filter { it in counts && it !in shown && it !in made }.sorted()
        section(R.string.tags_made_without, without.take(MAX_CHIPS).map { tagChip(it, counts[it] ?: 0) })
        val inside = partsOfTag(recipes, typed).filter { it in counts && it !in shown && it !in made && it !in without }
        section(R.string.tags_made_of, inside.take(MAX_CHIPS).map { tagChip(it, counts[it] ?: 0) })
        section(R.string.tags_agent, agents.take(MAX_CHIPS).map { tag ->
            tagChip(tag, counts[tag] ?: 0).apply {
                setCloseIconResource(org.fossify.commons.R.drawable.ic_plus_vector)
                isCloseIconVisible = true
                closeIconTint = textColors
                closeIconContentDescription = getString(R.string.tag_accept)
                setOnCloseIconClickListener { makeMain(tag) }
            }
        })
        panel.post { panel.scrollTo(0, scroll) }
    }

    private fun section(title: Int?, items: List<Chip>) {
        if (items.isEmpty()) return
        if (title != null) panelContent.addView(MyTextView(this).apply {
            setText(title)
            setTextColor(getProperTextColor())
            setPadding(0, (10 * resources.displayMetrics.density).toInt(), 0, 0)
        })
        panelContent.addView(ChipGroup(this).apply { items.forEach(::addView) })
    }

    private fun makeMain(tag: String) = load({ Extras.dao(this).addMainTags(listOf(MainTag(tag))) }) {
        mainTags = mainTags + tag
        toast(getString(R.string.tag_made_main, tag))
        showPanel()
    }

    // ---- photos ----

    /** Comics live in the folders, here they only answer to a chosen tag. */
    private fun foundComics() = if (include.none { it !in SPECIAL }) emptyList() else comics.filter {
        matchesTags(tagsByPath[it.path].orEmpty(), include, exclude)
    }

    private fun showGrid() {
        val items = ArrayList<ThumbnailItem>()
        val found = foundComics()
        if (found.isNotEmpty()) {
            // a comic is one cover here, its pages are not mixed with photos
            items.add(ThumbnailFolders(found.map { comic ->
                Directory(null, comic.path, comic.pages[0].path, comic.name, comic.pages.size, 0, 0, 0, 0, 0, "")
            }, areComicsExpanded))
        }
        items.addAll(results)
        updateMediaGridDecoration(items)
        (0 until grid.itemDecorationCount).map(grid::getItemDecorationAt).filterIsInstance<GridSpacingItemDecoration>().forEach(grid::removeItemDecoration)
        grid.addItemDecoration(GridSpacingItemDecoration(
            spanCount = config.mediaColumnCnt, spacing = config.thumbnailSpacing, isScrollingHorizontally = false,
            addSideSpacing = config.fileRoundedCorners, items = items, useGridPosition = items.firstOrNull() is ThumbnailFolders
        ))
        val current = grid.adapter as? MediaAdapter
        if (current != null) {
            current.updateMedia(items)
            grid.invalidateItemDecorations()
            return
        }

        val adapter = MediaAdapter(this, items, this, false, false, "", grid) { item ->
            if (item is Medium) openItem(item)
        }
        adapter.onFolderClick = { startActivity(Intent(this, MediaActivity::class.java).putExtra(DIRECTORY, it.path)) }
        adapter.onFoldersToggle = {
            areComicsExpanded = !areComicsExpanded
            showGrid()
        }
        grid.adapter = adapter
    }

    /** One after another in the order on the screen. */
    private fun play() = RandomActivity.startList(this, results.map { it.path }, 0, play = true)

    private fun openItem(item: Medium) {
        val photos = results.map { it.path }
        RandomActivity.startList(this, photos, photos.indexOf(item.path).coerceAtLeast(0))
    }

    override fun refreshItems() {
        reload()
    }

    override fun tryDeleteFiles(fileDirItems: ArrayList<FileDirItem>, skipRecycleBin: Boolean) {
        removePhotos(fileDirItems, config.useRecycleBin && !skipRecycleBin) { reload() }
    }

    override fun selectedPaths(paths: ArrayList<String>) {}

    override fun updateMediaGridDecoration(media: ArrayList<ThumbnailItem>) {
        var position = 0
        media.forEach { if (it is Medium) it.gridPosition = position++ }
    }

    companion object {
        private const val TAG = "tag"
        private const val INCLUDE = "include"
        private const val EXCLUDE = "exclude"
        private const val SEED = "seed"
        private const val MAX_CHIPS = 150

        // real tags never contain a colon at the start
        private const val NO_TAGS = ":none"
        private const val HEARTS = ":hearts"
        private const val BEST_TAG = ":best"
        private val SPECIAL = setOf(NO_TAGS, HEARTS, BEST_TAG)

        fun start(context: Context, tag: String? = null) = context.startActivity(Intent(context, TagsActivity::class.java).putExtra(TAG, tag))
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
