package org.fossify.gallery.extras

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ItemStoryBinding

/** Stories put together by the agent. None exists before the owner says so, and both answers teach the agent. */
class StoryProposalsActivity : ExtrasListActivity() {
    private var stories = emptyList<List<String>>()
    private var more = emptyList<StoryMore>()

    // the second tab: photos for stories that already exist
    private var isMore = false
    private var isOpened = false
    private lateinit var tabs: ChipGroup

    // groups of photos in one story that look the same
    private var copies = emptyList<List<String>>()
    private lateinit var allCopies: MaterialButton
    private val photoPool = RecyclerView.RecycledViewPool()
    private val marks: PhotoMarks by lazy { PhotoMarks(this, binding.extrasHolder) { reload() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.agent_stories)
        addCancel(binding.extrasToolbar)
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        binding.extrasHeader.addView(MyTextView(this).apply {
            text = getString(R.string.agent_stories_check) + "\n" + getString(R.string.photos_hold)
            setTextColor(getProperTextColor())
            alpha = 0.7f
            setPadding(margin, 0, margin, margin / 2)
        })
        tabs = ChipGroup(this).apply {
            id = R.id.story_tabs
            setPadding(margin, 0, margin, margin / 2)
        }
        binding.extrasHeader.addView(tabs, 0)
        allCopies = copiesButton(R.id.story_all_copies)
        binding.extrasHeader.addView(allCopies, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = margin })
        binding.extrasPlaceholder.setText(R.string.agent_stories_empty)
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = Adapter()
        binding.extrasButton.setOnClickListener { if (isMore) join(more) else create(stories) }
    }

    override fun onResume() {
        super.onResume()
        binding.extrasButton.backgroundTintList = ColorStateList.valueOf(GREEN)
        binding.extrasButton.setTextColor(0xFFFFFFFF.toInt())
        // some may have been corrected and saved in the meantime
        reload()
    }

    private fun reload() = load({ StoryFinder.last(this) }) { found ->
        stories = found?.stories.orEmpty()
        more = found?.more.orEmpty()
        marks.keepOnly((stories.flatten() + more.flatMap { it.whole }).toSet())
        // straight to where something is
        if (!isOpened && stories.isEmpty() && more.isNotEmpty()) isMore = true
        isOpened = true
        show()
        // stories found by an older version were not compared yet, so this can take a moment
        if (stories.isNotEmpty()) load({ StoryFinder.lookAlikes(this) }) {
            copies = it
            binding.extrasList.adapter?.notifyDataSetChanged()
            showCopies()
        }
    }

    private fun show() {
        val count = if (isMore) more.size else stories.size
        tabs.removeAllViews()
        listOf(false to getString(R.string.story_tab_new, stories.size), true to getString(R.string.story_tab_more, more.size)).forEach { (tab, name) ->
            tabs.addView(makeChip(name, if (tab == isMore) ChipLook.ON else ChipLook.OFF).apply {
                setOnClickListener {
                    isMore = tab
                    show()
                    binding.extrasList.scrollToPosition(0)
                }
            })
        }
        binding.extrasList.adapter?.notifyDataSetChanged()
        binding.extrasHeader.beVisibleIf(stories.isNotEmpty() || more.isNotEmpty())
        binding.extrasPlaceholder.setText(if (isMore) R.string.agent_more_empty else R.string.agent_stories_empty)
        binding.extrasPlaceholder.beVisibleIf(count == 0)
        binding.extrasButton.isEnabled = true
        binding.extrasButton.beVisibleIf(count > 1)
        binding.extrasButton.text = getString(if (isMore) R.string.agent_more_add_all else R.string.agent_stories_create_all, count)
        showCopies()
    }

    private fun copiesIn(story: List<String>) = copies.map { group -> group.filter(story::contains) }.filter { it.size > 1 }

    private fun showCopies() {
        val here = stories.map(::copiesIn).filter { it.isNotEmpty() }
        // with one such story its own button is enough
        showOn(allCopies, if (!isMore && here.size > 1) here.flatten() else emptyList())
    }

    private fun showOn(button: MaterialButton, groups: List<List<String>>) {
        button.beVisibleIf(groups.isNotEmpty())
        button.text = getString(if (button === allCopies) R.string.story_copies_all else R.string.story_copies, groups.sumOf { it.size - 1 })
        button.setOnClickListener { DuplicatesActivity.startLookAlikes(this, groups.flatten()) }
    }

    private fun copiesButton(buttonId: Int) = MaterialButton(this).apply {
        id = buttonId
        backgroundTintList = ColorStateList.valueOf(DARK_ORANGE)
        setTextColor(0xFFFFFFFF.toInt())
        beGone()
    }

    private fun create(chosen: List<List<String>>) {
        binding.extrasButton.isEnabled = false
        load({ chosen.forEach { StoryFinder.create(this, it) } }) {
            toast(if (chosen.size == 1) getString(R.string.story_saved) else getString(R.string.agent_stories_created, chosen.size))
            reload()
        }
    }

    private fun join(chosen: List<StoryMore>) {
        binding.extrasButton.isEnabled = false
        load({ chosen.forEach { StoryFinder.join(this, it) } }) {
            toast(getString(R.string.agent_more_added, chosen.sumOf { it.photos.size }))
            reload()
        }
    }

    private fun refuse(more: StoryMore) = load({ StoryFinder.refuse(this, more) }) { reload() }

    private fun refuse(story: List<String>) = load({ StoryFinder.refuse(this, story) }) { reload() }

    private class Holder(val views: ItemStoryBinding, val yes: MaterialButton, val change: MaterialButton, val no: MaterialButton, val same: MaterialButton) : RecyclerView.ViewHolder(views.root)

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = if (isMore) more.size else stories.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val views = ItemStoryBinding.inflate(layoutInflater, parent, false)
            views.storyPhotos.layoutManager = LinearLayoutManager(this@StoryProposalsActivity, LinearLayoutManager.HORIZONTAL, false)
            views.storyPhotos.setRecycledViewPool(photoPool)
            views.storyMenu.beGone()
            val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
            val row = LinearLayout(this@StoryProposalsActivity)
            fun button(buttonId: Int, name: Int, color: Int) = MaterialButton(this@StoryProposalsActivity).apply {
                id = buttonId
                setText(name)
                backgroundTintList = ColorStateList.valueOf(color)
                setTextColor(0xFFFFFFFF.toInt())
                setPadding(0, 0, 0, 0)
                row.addView(this, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = margin / 2 })
            }
            val holder = Holder(views, button(R.id.story_yes, R.string.agent_story_yes, GREEN), button(R.id.story_change, R.string.agent_story_change, GREY), button(R.id.story_no, R.string.agent_story_no, RED), copiesButton(R.id.story_copies))
            views.storyHolder.addView(holder.same, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            views.storyHolder.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return holder
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.yes.setText(if (isMore) R.string.agent_more_yes else R.string.agent_story_yes)
            if (isMore) {
                val one = more[position]
                holder.views.storyCount.text = getString(R.string.agent_more_count, one.photos.size, one.whole.size - one.photos.size)
                holder.views.storyCount.setTextColor(getProperTextColor())
                holder.views.storyPhotos.adapter = Photos(one.whole, one.photos.toHashSet())
                // in a long story the new ones would be out of sight
                holder.views.storyPhotos.scrollToPosition((one.whole.indexOfFirst { it in one.photos } - 1).coerceAtLeast(0))
                showOn(holder.same, emptyList())
                holder.yes.setOnClickListener { join(listOf(one)) }
                holder.change.setOnClickListener { StoryEditActivity.startEditing(this@StoryProposalsActivity, one.id, one.photos) }
                holder.no.setOnClickListener { refuse(one) }
                return
            }
            val story = stories[position]
            holder.views.storyCount.text = resources.getQuantityString(R.plurals.story_photos, story.size, story.size)
            holder.views.storyCount.setTextColor(getProperTextColor())
            holder.views.storyPhotos.adapter = Photos(story)
            showOn(holder.same, copiesIn(story))
            holder.yes.setOnClickListener { create(listOf(story)) }
            holder.change.setOnClickListener { StoryEditActivity.startWithPhotos(this@StoryProposalsActivity, story) }
            holder.no.setOnClickListener { refuse(story) }
        }
    }

    private class PhotoHolder(val image: ImageView) : RecyclerView.ViewHolder(image)

    private inner class Photos(private val story: List<String>, private val added: Set<String> = emptySet()) : RecyclerView.Adapter<PhotoHolder>() {
        private val dp = resources.displayMetrics.density

        override fun getItemCount() = story.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = PhotoHolder(ImageView(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams((84 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT).apply { marginEnd = (4 * dp).toInt() }
            scaleType = ImageView.ScaleType.CENTER_CROP
        })

        override fun onBindViewHolder(holder: PhotoHolder, position: Int) {
            holder.image.contentDescription = "${position + 1}/${story.size}"
            holder.image.showPhoto(story[position], 300)
            // what would be new in the story
            val isNew = if (story[position] in added) GradientDrawable().apply { setStroke((3 * dp).toInt(), TagManagerActivity.ACCEPT_COLOR) } else null
            marks.follow(holder.image, story[position], isNew) { RandomActivity.startList(this@StoryProposalsActivity, story, holder.bindingAdapterPosition.coerceAtLeast(0)) }
        }

        override fun onViewRecycled(holder: PhotoHolder) {
            marks.drop(holder.image)
            holder.image.showPhoto(null)
        }
    }

    private companion object {
        const val GREY = 0xFF4A4A4A.toInt()
        const val RED = 0xFF7A1F1F.toInt()
    }
}
