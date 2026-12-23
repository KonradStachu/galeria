package org.fossify.gallery.extras

import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ItemStoryBinding

class StoriesActivity : ExtrasListActivity() {
    private var stories = emptyList<ResolvedStory>()
    private val storiesAdapter = StoriesAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.stories)
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = storiesAdapter
        binding.extrasPlaceholder.setText(R.string.stories_empty)
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() = load({
        val media = Extras.visibleMedia(this)
        Extras.stories(this, media, Extras.index(this, media.map { it.path }))
    }) {
        stories = it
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
                    ConfirmationDialog(this@StoriesActivity, getString(R.string.story_delete_question, item.story.name)) {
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

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(ItemStoryBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.views) {
            val item = stories[position]
            val missing = item.keys.size - item.paths.size
            storyName.text = item.story.name
            storyCount.text = if (missing > 0) {
                getString(R.string.story_missing_photos, item.keys.size, missing)
            } else {
                resources.getQuantityString(R.plurals.story_photos, item.keys.size, item.keys.size)
            }
            storyName.setTextColor(getProperTextColor())
            storyCount.setTextColor(getProperTextColor())
            storyMenu.applyColorFilter(getProperTextColor())
            storyCover.showPhoto(item.paths.firstOrNull())
            storyHolder.setOnClickListener {
                if (item.paths.isNotEmpty()) RandomActivity.startStory(this@StoriesActivity, item.story.id)
            }
            storyMenu.setOnClickListener { showMenu(it, item) }
        }
    }
}
