package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.PopupMenu
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ItemStoryBinding

/** Every story as a strip of its photos. Also used to choose the story that photos are added to. */
class StoriesActivity : ExtrasListActivity() {
    private val added by lazy { intent.getStringArrayListExtra(ADDED).orEmpty() }
    private val folder by lazy { intent.getStringExtra(SCOPE_FOLDER).orEmpty() }
    private val photoPool = RecyclerView.RecycledViewPool()
    private var stories = emptyList<ResolvedStory>()
    private val storiesAdapter = StoriesAdapter()
    private val marks: PhotoMarks by lazy { PhotoMarks(this, binding.extrasHolder) { reload() } }
    private lateinit var hint: org.fossify.commons.views.MyTextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(if (added.isEmpty()) R.string.stories else R.string.add_to_story)
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = storiesAdapter
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        hint = org.fossify.commons.views.MyTextView(this).apply {
            setText(R.string.photos_hold)
            setTextColor(getProperTextColor())
            alpha = 0.7f
            setPadding(margin, 0, margin, margin / 2)
        }
        binding.extrasHeader.addView(hint)
        if (folder.isNotEmpty()) binding.extrasToolbar.title = "${getString(R.string.stories)}: ${folder.getFilenameFromPath()}"
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() = load({
        val here = if (folder.isEmpty()) emptyList() else Extras.visibleMedia(this, folder, withVideos = true)
        val media = (Extras.visibleMedia(this, withVideos = true) + here).distinctBy { it.path }
        val all = Extras.stories(this, media, Extras.index(this, media.map { it.path }), here.mapTo(HashSet()) { it.path })
        // a story spread over two folders is listed in both
        all.filter { story -> folder.isEmpty() || story.paths.any { with(FolderTree) { it.isInside(folder) } } } to all.isEmpty()
    }) { (it, areNone) ->
        stories = it
        marks.keepOnly(it.flatMap { story -> story.paths }.toSet())
        binding.extrasHeader.beVisibleIf(it.isNotEmpty() && added.isEmpty())
        binding.extrasPlaceholder.setText(if (areNone) R.string.stories_empty else R.string.stories_empty_here)
        storiesAdapter.notifyDataSetChanged()
        binding.extrasPlaceholder.beVisibleIf(it.isEmpty())
    }

    private fun showMenu(view: android.view.View, item: ResolvedStory) {
        PopupMenu(this, view).apply {
            menu.add(0, 1, 0, R.string.edit_story)
            menu.add(0, 2, 1, org.fossify.commons.R.string.delete)
            setOnMenuItemClickListener {
                if (it.itemId == 1) {
                    StoryEditActivity.startEditing(this@StoriesActivity, item.story.id)
                } else {
                    ConfirmationDialog(this@StoriesActivity, getString(R.string.story_delete_question)) {
                        load({ Extras.dao(this@StoriesActivity).deleteStory(item.story.id) }) { reload() }
                    }
                }
                true
            }
        }.show()
    }

    private class Holder(val views: ItemStoryBinding) : RecyclerView.ViewHolder(views.root)

    private inner class StoriesAdapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = stories.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(ItemStoryBinding.inflate(layoutInflater, parent, false)).apply {
            views.storyPhotos.layoutManager = LinearLayoutManager(this@StoriesActivity, LinearLayoutManager.HORIZONTAL, false)
            views.storyPhotos.setRecycledViewPool(photoPool)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.views) {
            val item = stories[position]
            val missing = item.keys.size - item.paths.size
            storyCount.text = if (missing > 0) {
                getString(R.string.story_missing_photos, item.keys.size, missing)
            } else {
                resources.getQuantityString(R.plurals.story_photos, item.keys.size, item.keys.size)
            }
            storyCount.setTextColor(getProperTextColor())
            storyMenu.applyColorFilter(getProperTextColor())
            storyPhotos.adapter = PhotosAdapter(item)
            storyMenu.beVisibleIf(added.isEmpty())
            storyMenu.setOnClickListener { showMenu(it, item) }
        }
    }

    private fun open(item: ResolvedStory) {
        if (added.isNotEmpty()) {
            StoryEditActivity.startEditing(this, item.story.id, added)
            finish()
        } else if (item.paths.isNotEmpty()) {
            RandomActivity.startStory(this, item.story.id)
        }
    }

    private class PhotoHolder(val image: ImageView) : RecyclerView.ViewHolder(image)

    private inner class PhotosAdapter(private val item: ResolvedStory) : RecyclerView.Adapter<PhotoHolder>() {
        private val dp = resources.displayMetrics.density

        override fun getItemCount() = item.paths.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = PhotoHolder(ImageView(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams((84 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT).apply { marginEnd = (4 * dp).toInt() }
            scaleType = ImageView.ScaleType.CENTER_CROP
        })

        override fun onBindViewHolder(holder: PhotoHolder, position: Int) {
            holder.image.contentDescription = "${position + 1}/${item.paths.size}"
            holder.image.showPhoto(item.paths[position], 300)
            if (added.isEmpty()) marks.follow(holder.image, item.paths[position]) { open(item) } else holder.image.setOnClickListener { open(item) }
        }

        override fun onViewRecycled(holder: PhotoHolder) {
            marks.drop(holder.image)
            holder.image.showPhoto(null)
        }
    }

    companion object {
        private const val ADDED = "added"

        /** Stories from [folder] and everything below it, or all of them. */
        fun start(context: Context, folder: String) =
            context.startActivity(Intent(context, StoriesActivity::class.java).putExtra(SCOPE_FOLDER, folder))

        fun choose(context: Context, paths: List<String>) =
            context.startActivity(Intent(context, StoriesActivity::class.java).putStringArrayListExtra(ADDED, ArrayList(paths)))
    }
}
