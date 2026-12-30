package org.fossify.gallery.extras

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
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

    // groups of photos in one story that look the same
    private var copies = emptyList<List<String>>()
    private lateinit var allCopies: MaterialButton
    private val photoPool = RecyclerView.RecycledViewPool()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.agent_stories)
        addCancel(binding.extrasToolbar)
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        binding.extrasHeader.addView(MyTextView(this).apply {
            setText(R.string.agent_stories_check)
            setTextColor(getProperTextColor())
            alpha = 0.7f
            setPadding(margin, 0, margin, margin / 2)
        })
        allCopies = copiesButton(R.id.story_all_copies)
        binding.extrasHeader.addView(allCopies, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = margin })
        binding.extrasPlaceholder.setText(R.string.agent_stories_empty)
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = Adapter()
        binding.extrasButton.setOnClickListener { create(stories) }
    }

    override fun onResume() {
        super.onResume()
        binding.extrasButton.backgroundTintList = ColorStateList.valueOf(GREEN)
        binding.extrasButton.setTextColor(0xFFFFFFFF.toInt())
        // some may have been corrected and saved in the meantime
        reload()
    }

    private fun reload() = load({ StoryFinder.last(this)?.stories.orEmpty() }) {
        stories = it
        binding.extrasList.adapter?.notifyDataSetChanged()
        binding.extrasHeader.beVisibleIf(it.isNotEmpty())
        binding.extrasPlaceholder.beVisibleIf(it.isEmpty())
        binding.extrasButton.isEnabled = true
        binding.extrasButton.beVisibleIf(it.size > 1)
        binding.extrasButton.text = getString(R.string.agent_stories_create_all, it.size)
        showCopies()
        // stories found by an older version were not compared yet, so this can take a moment
        if (it.isNotEmpty()) load({ StoryFinder.lookAlikes(this) }) { found ->
            copies = found
            binding.extrasList.adapter?.notifyDataSetChanged()
            showCopies()
        }
    }

    private fun copiesIn(story: List<String>) = copies.map { group -> group.filter(story::contains) }.filter { it.size > 1 }

    private fun showCopies() {
        val here = stories.map(::copiesIn).filter { it.isNotEmpty() }
        // with one such story its own button is enough
        showOn(allCopies, if (here.size > 1) here.flatten() else emptyList())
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

    private fun refuse(story: List<String>) = load({ StoryFinder.refuse(this, story) }) { reload() }

    private class Holder(val views: ItemStoryBinding, val yes: MaterialButton, val change: MaterialButton, val no: MaterialButton, val same: MaterialButton) : RecyclerView.ViewHolder(views.root)

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = stories.size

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

    private inner class Photos(private val story: List<String>) : RecyclerView.Adapter<PhotoHolder>() {
        private val dp = resources.displayMetrics.density

        override fun getItemCount() = story.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = PhotoHolder(ImageView(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams((84 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT).apply { marginEnd = (4 * dp).toInt() }
            scaleType = ImageView.ScaleType.CENTER_CROP
        })

        override fun onBindViewHolder(holder: PhotoHolder, position: Int) {
            holder.image.contentDescription = "${position + 1}/${story.size}"
            holder.image.showPhoto(story[position], 300)
            holder.image.setOnClickListener { RandomActivity.startList(this@StoryProposalsActivity, story, position) }
        }

        override fun onViewRecycled(holder: PhotoHolder) = holder.image.showPhoto(null)
    }

    private companion object {
        const val GREY = 0xFF4A4A4A.toInt()
        const val RED = 0xFF7A1F1F.toInt()
    }
}
