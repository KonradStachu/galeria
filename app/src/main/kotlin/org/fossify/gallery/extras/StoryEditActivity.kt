package org.fossify.gallery.extras

import org.fossify.commons.dialogs.ConfirmationDialog
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.AlphanumericComparator
import org.fossify.commons.views.MyEditText
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ItemStoryPhotoBinding
import java.util.Collections

/** Sets the order of the photos in a new or existing story. Stories have no names, they only keep photos together. */
open class StoryEditActivity : ExtrasListActivity() {
    protected class Photo(val key: String, val path: String?)

    protected val photos = ArrayList<Photo>()
    private val photosAdapter = PhotosAdapter()
    protected lateinit var name: MyEditText
    /** Only comics are named, after their folder. */
    protected open val nameHint: Int? = null
    protected open val hintText = R.string.story_hint
    protected open val buttonText = R.string.save_story
    private var storyId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        storyId = intent.getStringExtra(STORY_ID)
        binding.extrasToolbar.setTitle(if (storyId == null) R.string.new_story else R.string.edit_story)
        binding.extrasToolbar.inflateMenu(R.menu.menu_story_edit)
        binding.extrasToolbar.setOnMenuItemClickListener {
            if (it.itemId == R.id.delete_story) askToDelete() else sortByName()
            true
        }
        binding.extrasToolbar.menu.findItem(R.id.delete_story).isVisible = storyId != null

        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        name = MyEditText(this).apply {
            id = R.id.story_name
            nameHint?.let(::setHint)
            beVisibleIf(nameHint != null)
            setSingleLine()
        }
        val hint = MyTextView(this).apply { setText(hintText) }
        binding.extrasHeader.apply {
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.setMargins(margin, margin / 2, margin, margin / 2)
            addView(name, params)
            addView(hint, LinearLayout.LayoutParams(params))
            beVisible()
        }

        binding.extrasList.layoutManager = GridLayoutManager(this, 3)
        binding.extrasList.adapter = photosAdapter
        ItemTouchHelper(Dragging()).attachToRecyclerView(binding.extrasList)
        binding.extrasButton.setText(buttonText)
        binding.extrasButton.setOnClickListener { save() }

        // after rotating the phone or coming back later, continue with the unsaved order
        val keys = savedInstanceState?.getStringArrayList(KEYS)
        val added = intent.getStringArrayListExtra(PATHS).orEmpty()
        load({
            val media = Extras.visibleMedia(this, withVideos = true).map { it.path }
            val index = Extras.index(this, (media + added).distinct())
            val pathByKey = HashMap<String, String>()
            index.forEach { (path, key) -> pathByKey.putIfAbsent(key, path) }
            val story = Extras.dao(this).allStories().firstOrNull { it.id == storyId }
            val saved = Extras.dao(this).allStoryItems().filter { it.storyId == storyId }.sortedBy { it.position }.map { it.ckey }
            val all = keys ?: (saved + added.mapNotNull { index[it] }).distinct()
            story?.name to all.map { Photo(it, pathByKey[it]) }
        }) { (title, items) ->
            if (savedInstanceState == null) name.setText(title.orEmpty())
            photos.addAll(items)
            photosAdapter.notifyDataSetChanged()
            binding.extrasButton.beVisible()
            photosLoaded()
        }
    }

    protected open fun photosLoaded() {}

    private fun askToDelete() {
        val id = storyId ?: return
        ConfirmationDialog(this, getString(R.string.story_delete_question)) {
            load({ Extras.dao(this).deleteStory(id) }) {
                toast(R.string.story_deleted)
                finish()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (photos.isNotEmpty()) outState.putStringArrayList(KEYS, ArrayList(photos.map { it.key }))
    }

    protected fun sortByName() {
        val comparator = AlphanumericComparator()
        photos.sortWith { a, b ->
            comparator.compare(a.path.orEmpty().getFilenameFromPath().lowercase(), b.path.orEmpty().getFilenameFromPath().lowercase())
        }
        photosAdapter.notifyDataSetChanged()
    }

    protected open fun save() {
        if (photos.size < 2) {
            toast(R.string.story_needs_two)
            return
        }
        if (photos.size > MAX_STORY_PHOTOS) {
            toast(getString(R.string.story_too_long, MAX_STORY_PHOTOS))
            return
        }

        val keys = photos.map { it.key }
        binding.extrasButton.isEnabled = false
        load({
            Extras.saveStory(this, storyId, "", keys)
        }) {
            toast(R.string.story_saved)
            finish()
        }
    }

    private inner class Dragging : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.START or ItemTouchHelper.END, 0
    ) {
        override fun onMove(list: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
            val start = from.bindingAdapterPosition
            val end = to.bindingAdapterPosition
            if (start < 0 || end < 0) return false
            if (start < end) {
                for (i in start until end) Collections.swap(photos, i, i + 1)
            } else {
                for (i in start downTo end + 1) Collections.swap(photos, i, i - 1)
            }
            photosAdapter.notifyItemMoved(start, end)
            return true
        }

        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {}

        @SuppressLint("NotifyDataSetChanged")
        override fun clearView(list: RecyclerView, holder: RecyclerView.ViewHolder) {
            super.clearView(list, holder)
            // renumber
            list.post { photosAdapter.notifyDataSetChanged() }
        }
    }

    private class Holder(val views: ItemStoryPhotoBinding) : RecyclerView.ViewHolder(views.root)

    private inner class PhotosAdapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = photos.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(ItemStoryPhotoBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.views) {
            val item = photos[position]
            photo.showPhoto(item.path, 400)
            photoMissing.beVisibleIf(item.path == null)
            photoNumber.text = (position + 1).toString()
            photoRemove.applyColorFilter(Color.WHITE)
            photoRemove.setBackgroundResource(R.drawable.circle_black_background)
            photoRemove.setOnClickListener {
                val at = holder.bindingAdapterPosition
                if (at >= 0) {
                    photos.removeAt(at)
                    photosAdapter.notifyItemRemoved(at)
                    photosAdapter.notifyItemRangeChanged(at, photos.size - at)
                }
            }
        }
    }

    companion object {
        private const val STORY_ID = "story_id"
        const val PATHS = "paths"
        private const val KEYS = "keys"

        fun startEditing(context: Context, id: String, added: List<String> = emptyList()) =
            context.startActivity(
                Intent(context, StoryEditActivity::class.java).putExtra(STORY_ID, id).putStringArrayListExtra(PATHS, ArrayList(added))
            )

        /** When one of the photos is already in a story, the others join it. Otherwise they become a new one. */
        fun startWithPhotos(activity: org.fossify.commons.activities.BaseSimpleActivity, paths: List<String>) {
            if (paths.isEmpty()) return
            if (paths.size > MAX_STORY_PHOTOS) {
                activity.toast(activity.getString(R.string.story_too_long, MAX_STORY_PHOTOS))
                return
            }

            activity.load({
                Extras.index(activity, paths)
                Folders.storyGroups(activity).firstOrNull { group -> paths.any(group.paths::contains) }?.id to Extras.dao(activity).allStories().isNotEmpty()
            }) { (own, areStories) ->
                when {
                    own != null -> startEditing(activity, own, paths)
                    paths.size > 1 -> activity.startActivity(
                        Intent(activity, StoryEditActivity::class.java).putStringArrayListExtra(PATHS, ArrayList(paths))
                    )
                    areStories -> StoriesActivity.choose(activity, paths)
                    else -> activity.toast(R.string.story_needs_two)
                }
            }
        }
    }
}
