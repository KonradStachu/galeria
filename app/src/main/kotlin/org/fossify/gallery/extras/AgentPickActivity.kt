package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.internalStoragePath
import org.fossify.commons.extensions.sdCardPath
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyRecyclerView
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.extras.FolderTree.isInside

/** Chooses what the agent should work on, starting from all folders of the phone. */
class AgentPickActivity : ExtrasListActivity() {
    private class Tile(val path: String, val cover: String?, val count: Int, val isFolder: Boolean, val isComic: Boolean)

    private class Holder(val image: ImageView, val shade: View, val check: ImageView, val name: MyTextView, view: View) : RecyclerView.ViewHolder(view)

    private val job by lazy { Agent.Job.valueOf(intent.getStringExtra(JOB)!!) }

    // photos can only go to a folder one by one, whole folders already have their place
    private val canPickFolders get() = job != Agent.Job.SORT

    /** Photos by the folder they lie in, newest first. */
    private var photos = emptyMap<String, List<String>>()
    private var comics = emptyMap<String, Comic>()
    private var tiles = emptyList<Tile>()
    private var folder = ""
    private val levels = ArrayList<String>()
    private val picked = LinkedHashSet<String>()
    private lateinit var pick: MaterialButton
    private lateinit var selectAll: MenuItem

    private val goUp = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            folder = levels.removeAt(levels.lastIndex)
            show(isNewLevel = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.let {
            folder = it.getString(FOLDER).orEmpty()
            levels.addAll(it.getStringArrayList(LEVELS).orEmpty())
            picked.addAll(it.getStringArrayList(PICKED).orEmpty())
        }
        selectAll = binding.extrasToolbar.menu.add(org.fossify.commons.R.string.select_all).apply {
            setIcon(org.fossify.commons.R.drawable.ic_select_all_vector)
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            setOnMenuItemClickListener {
                toggleAll()
                true
            }
        }
        setupButtons()
        if (job == Agent.Job.COMICS) binding.extrasToolbar.menu.add(0, R.id.comics_kinds, 1, R.string.comics_which_model).setOnMenuItemClickListener {
            startActivity(Intent(this, PlotModelActivity::class.java))
            finish()
            true
        }
        val adapter = Adapter()
        binding.extrasList.layoutManager = GridLayoutManager(this, SPAN).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if (tiles.getOrNull(position)?.isFolder == true) SPAN / 3 else SPAN / 4
            }
        }
        binding.extrasList.adapter = adapter
        binding.extrasList.setupDragListener(object : MyRecyclerView.MyDragListener {
            override fun selectItem(position: Int) = set(position, true)

            override fun selectRange(initialSelection: Int, lastDraggedIndex: Int, minReached: Int, maxReached: Int) {
                val wanted = minOf(initialSelection, lastDraggedIndex)..maxOf(initialSelection, lastDraggedIndex)
                for (i in minReached..maxReached) set(i, i in wanted)
            }
        })
        binding.extrasPlaceholder.setText(if (job == Agent.Job.COMICS) R.string.comics_none else R.string.agent_no_photos)
        onBackPressedDispatcher.addCallback(this, goUp)
        load({
            // comics have an agent of their own, and it reads nothing else
            if (job == Agent.Job.COMICS) emptyMap<String, List<String>>() to Extras.comics(this).associateBy { it.path }
            else Extras.visibleMedia(this, withVideos = true).sortedByDescending { it.modified }.groupBy({ it.parentPath }, { it.path }) to emptyMap()
        }) { (found, foundComics) ->
            photos = found
            comics = foundComics
            show(isNewLevel = false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(FOLDER, folder)
        outState.putStringArrayList(LEVELS, levels)
        outState.putStringArrayList(PICKED, ArrayList(picked))
    }

    private fun setupButtons() {
        binding.extrasButton.beGone()
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        fun button(buttonId: Int, color: Int, action: () -> Unit) = MaterialButton(this).apply {
            id = buttonId
            backgroundTintList = ColorStateList.valueOf(color)
            setTextColor(0xFFFFFFFF.toInt())
            minHeight = margin * 3
            setOnClickListener { action() }
        }

        val cancel = button(R.id.agent_pick_cancel, DARK_RED, ::finish).apply { setText(org.fossify.commons.R.string.cancel) }
        pick = button(R.id.agent_pick, GREEN) {
            Agent.startFor(this, picked.toList(), job, ::finish)
        }
        binding.extrasHolder.addView(LinearLayout(this).apply {
            setPadding(margin, margin / 2, margin, margin / 2)
            addView(cancel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = margin })
            addView(pick, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.6f))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        showButton()
    }

    private fun inside(path: String) = photos.filterKeys { it.isInside(path) }.values.flatten()

    private fun countOf(path: String) = if (path in comics) 1 else inside(path).size + comics.keys.count { it.isInside(path) }

    private fun show(isNewLevel: Boolean) {
        val folders = FolderTree.children(photos.keys + comics.keys, folder, listOf(internalStoragePath, sdCardPath).filter { it.isNotEmpty() })
            .sortedWith(compareBy({ !it.getFilenameFromPath().equals("DCIM", true) }, { it.getFilenameFromPath().lowercase() }))
            .map { path ->
                val comic = comics[path]
                Tile(path, comic?.pages?.first()?.path ?: inside(path).firstOrNull() ?: comics.values.firstOrNull { it.path.isInside(path) }?.pages?.first()?.path,
                    comic?.pages?.size ?: countOf(path), isFolder = true, isComic = comic != null)
            }
        tiles = folders + photos[folder].orEmpty().map { Tile(it, it, 1, isFolder = false, isComic = false) }
        goUp.isEnabled = levels.isNotEmpty()
        binding.extrasToolbar.title = if (folder.isEmpty()) getString(titleOf(job)) else folder.getFilenameFromPath()
        binding.extrasPlaceholder.beVisibleIf(tiles.isEmpty())
        selectAll.isVisible = tiles.any(::canPick)
        binding.extrasList.adapter?.notifyDataSetChanged()
        if (isNewLevel) binding.extrasList.scrollToPosition(0)
        showButton()
    }

    private fun canPick(tile: Tile) = !tile.isFolder || canPickFolders

    private fun showButton() {
        val count = picked.sumOf { if (it in comics || photos.keys.any { folder -> folder.isInside(it) } || comics.keys.any { comic -> comic.isInside(it) }) countOf(it) else 1 }
        pick.isEnabled = picked.isNotEmpty()
        pick.text = if (picked.isEmpty()) getString(R.string.agent_pick) else getString(R.string.agent_pick_count, count)
        pick.backgroundTintList = ColorStateList.valueOf(if (picked.isEmpty()) getProperTextColor().adjustAlpha(0.15f) else GREEN)
        pick.setTextColor(if (picked.isEmpty()) getProperTextColor().adjustAlpha(0.5f) else 0xFFFFFFFF.toInt())
    }

    private fun set(position: Int, isPicked: Boolean) {
        val tile = tiles.getOrNull(position)?.takeIf(::canPick) ?: return
        if (isPicked == (tile.path in picked)) return
        if (isPicked) {
            // the whole folder covers what was chosen inside it before
            if (tile.isFolder) picked.removeAll { it.isInside(tile.path) }
            picked.add(tile.path)
        } else {
            picked.remove(tile.path)
        }
        binding.extrasList.adapter?.notifyItemChanged(position, Unit)
        showButton()
    }

    private fun toggleAll() {
        val here = tiles.filter { !it.isFolder }.ifEmpty { tiles.filter(::canPick) }
        val areAll = here.all { it.path in picked }
        tiles.forEachIndexed { i, tile -> if (tile in here) set(i, !areAll) }
    }

    private fun open(tile: Tile) {
        levels.add(folder)
        folder = tile.path
        // inside a chosen folder its photos can be taken off one by one
        if (picked.remove(folder)) picked.addAll(inside(folder) + comics.keys.filter { it.isInside(folder) })
        show(isNewLevel = true)
    }

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        private val dp = resources.displayMetrics.density

        override fun getItemCount() = tiles.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val image = ImageView(parent.context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            val shade = View(parent.context).apply { setBackgroundColor(GREEN.adjustAlpha(0.45f)) }
            val check = ImageView(parent.context).apply { setImageResource(org.fossify.commons.R.drawable.ic_check_circle_vector) }
            val name = MyTextView(parent.context).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val full = ViewGroup.LayoutParams.MATCH_PARENT
            val picture = FrameLayout(parent.context).apply {
                addView(image, FrameLayout.LayoutParams(full, full))
                addView(shade, FrameLayout.LayoutParams(full, full))
                addView(check, FrameLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt(), Gravity.TOP or Gravity.END).apply {
                    setMargins(0, (6 * dp).toInt(), (6 * dp).toInt(), 0)
                })
            }
            val view = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                val gap = (2 * dp).toInt()
                layoutParams = GridLayoutManager.LayoutParams(full, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(gap, gap, gap, gap) }
                addView(picture, LinearLayout.LayoutParams(full, (92 * dp).toInt()))
                addView(name, LinearLayout.LayoutParams(full, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            return Holder(image, shade, check, name, view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val tile = tiles[position]
            (holder.image.parent as View).layoutParams.height = ((if (tile.isFolder) 116 else 92) * dp).toInt()
            holder.image.showPhoto(tile.cover, 300)
            holder.name.beVisibleIf(tile.isFolder)
            holder.name.setTextColor(getProperTextColor())
            holder.itemView.contentDescription = tile.path.getFilenameFromPath()
            holder.itemView.setOnClickListener {
                val at = holder.bindingAdapterPosition
                if (at == RecyclerView.NO_POSITION) return@setOnClickListener
                if (tile.isFolder && !tile.isComic) open(tile) else set(at, tile.path !in picked)
            }
            holder.itemView.setOnLongClickListener {
                val at = holder.bindingAdapterPosition
                if (at == RecyclerView.NO_POSITION) return@setOnLongClickListener true
                if (!canPick(tile)) {
                    toast(R.string.agent_pick_inside)
                } else {
                    set(at, tile.path !in picked)
                    if (!tile.isFolder && tile.path in picked) binding.extrasList.setDragSelectActive(at)
                }
                true
            }
            showPicked(holder, tile)
        }

        override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
            // only the choice has changed, the photo would blink
            if (payloads.isEmpty()) super.onBindViewHolder(holder, position, payloads) else showPicked(holder, tiles[position])
        }

        private fun showPicked(holder: Holder, tile: Tile) {
            val isPicked = tile.path in picked
            holder.shade.beVisibleIf(isPicked)
            holder.check.beVisibleIf(isPicked)
            if (!tile.isFolder) return
            // a folder with only some photos chosen says how many
            val some = if (isPicked) 0 else picked.count { it.isInside(tile.path) }
            holder.name.text = "${tile.path.getFilenameFromPath()}\n${if (some > 0) "✓ $some / " else ""}${tile.count}"
        }

        override fun onViewRecycled(holder: Holder) = holder.image.showPhoto(null)
    }

    companion object {
        private const val JOB = "job"
        private const val FOLDER = "folder"
        private const val LEVELS = "levels"
        private const val PICKED = "picked"
        private const val SPAN = 12
        private const val DARK_RED = 0xFF7A1F1F.toInt()

        private fun titleOf(job: Agent.Job) = when (job) {
            Agent.Job.TAGS -> R.string.agent_assign_tags
            Agent.Job.SORT -> R.string.agent_assign_folder
            Agent.Job.ANALYZE -> R.string.agent_analyze
            Agent.Job.CHECK_TAGS -> R.string.agent_check_tags
            Agent.Job.CHECK_FOLDER -> R.string.agent_check_folder
            Agent.Job.STORIES -> R.string.agent_stories
            Agent.Job.EXPAND -> R.string.agent_expand
            Agent.Job.COMICS -> R.string.agent_comics
            Agent.Job.NEW -> R.string.new_photos
            Agent.Job.NAMES -> R.string.comic_names
        }

        fun start(context: Context, job: Agent.Job) = context.startActivity(Intent(context, AgentPickActivity::class.java).putExtra(JOB, job.name))
    }
}
