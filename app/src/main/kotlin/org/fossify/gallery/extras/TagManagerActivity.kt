package org.fossify.gallery.extras

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.tabs.TabLayout
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.extensions.toast
import org.fossify.commons.models.RadioItem
import org.fossify.commons.views.MyEditText
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ItemTagBinding

/** Every tag with its number of photos, own ones before those of the agent. A liked tag comes first when shuffling and shows up more often in the feed. */
class TagManagerActivity : ExtrasListActivity() {
    private class Row(val tag: String, val count: Int, val isLiked: Boolean, val isMain: Boolean, val recipe: String?)

    private var all = emptyList<Row>()
    private var rows = emptyList<Row>()
    private var isLoaded = false
    private var isAgentTab = false
    private lateinit var tabs: TabLayout
    private lateinit var search: MyEditText
    private val tagsAdapter = TagsAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.menu.add(R.string.tag_history).setOnMenuItemClickListener {
            TagHistoryActivity.start(this)
            true
        }
        binding.extrasToolbar.setTitle(R.string.tags)
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = tagsAdapter
        setupSearch()
        setupTabs()
        binding.extrasToolbar.menu.add(0, R.id.tag_new, 0, R.string.recipe_new_tag).apply {
            icon = androidx.appcompat.content.res.AppCompatResources.getDrawable(this@TagManagerActivity, org.fossify.commons.R.drawable.ic_plus_vector)!!.mutate().apply { setTint(getProperTextColor()) }
            setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
            setOnMenuItemClickListener {
                addTag()
                true
            }
        }
    }

    /** Own and accepted tags apart from those the agent has added and nobody has looked at yet. */
    private fun setupTabs() {
        tabs = TabLayout(this).apply {
            id = R.id.tag_tabs
            setBackgroundColor(0)
            setSelectedTabIndicatorColor(getProperTextColor())
            setTabTextColors(getProperTextColor().adjustAlpha(0.6f), getProperTextColor())
            addTab(newTab().setText(R.string.tags_official))
            addTab(newTab().setText(R.string.tags_of_agent))
            addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
                override fun onTabSelected(tab: TabLayout.Tab) {
                    isAgentTab = tab.position == 1
                    show()
                    binding.extrasList.scrollToPosition(0)
                }

                override fun onTabUnselected(tab: TabLayout.Tab) = Unit

                override fun onTabReselected(tab: TabLayout.Tab) = binding.extrasList.scrollToPosition(0)
            })
        }
        binding.extrasHeader.addView(tabs, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.medium_margin)
        })
        binding.extrasToolbar.menu.add(R.string.tags_banned).setOnMenuItemClickListener {
            showBanned()
            true
        }
    }

    private fun showBanned() = load({ Extras.dao(this).bannedTags() }) { banned ->
        if (banned.isEmpty()) {
            toast(R.string.tags_banned_none)
        } else {
            RadioGroupDialog(this, ArrayList(banned.mapIndexed { i, tag -> RadioItem(i, tag) }), -1, R.string.tags_banned) {
                val tag = banned[it as Int]
                ConfirmationDialog(this, getString(R.string.tag_unban_question, tag)) {
                    load({ Extras.dao(this).allow(listOf("*"), tag) }) { reload() }
                }
            }
        }
    }

    private fun setupSearch() {
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        val color = getProperTextColor()
        val clear = ImageView(this).apply {
            id = R.id.tag_search_clear
            setImageResource(org.fossify.commons.R.drawable.ic_cross_vector)
            contentDescription = getString(R.string.tag_search_clear)
            applyColorFilter(color)
            setPadding(margin * 3 / 4, margin * 3 / 4, margin * 3 / 4, margin * 3 / 4)
            beGone()
            setOnClickListener { search.setText("") }
        }
        search = MyEditText(this).apply {
            id = R.id.tag_search
            setHint(R.string.tag_search)
            setSingleLine()
            background = null
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setColors(color, getProperPrimaryColor(), getProperBackgroundColor())
            doAfterTextChanged {
                clear.beVisibleIf(it?.isNotEmpty() == true)
                show()
                binding.extrasList.scrollToPosition(0)
            }
            setOnEditorActionListener { _, _, _ ->
                hideKeyboard(this)
                true
            }
        }
        val field = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = margin * 1.5f
                setColor(color.adjustAlpha(0.1f))
            }
            setPadding(margin, 0, 0, 0)
            addView(search, LinearLayout.LayoutParams(0, margin * 3, 1f))
            addView(clear, LinearLayout.LayoutParams(margin * 3, margin * 3))
        }
        binding.extrasHeader.apply {
            // otherwise the field would open the keyboard by itself
            isFocusableInTouchMode = true
            setPadding(margin, margin / 2, margin, margin / 2)
            addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            beVisible()
        }
    }

    /** Tags beginning with the typed letters come first. */
    private fun show() {
        val typed = cleanTag(search.text.toString())
        val (official, guessed) = all.partition { it.isMain }
        // the agent's tags on photos deleted since are of no use
        val fresh = guessed.filter { it.count > 0 }
        tabs.getTabAt(0)?.text = getString(R.string.tags_official_count, official.size)
        tabs.getTabAt(1)?.text = getString(R.string.tags_of_agent_count, fresh.size)
        val here = if (isAgentTab) fresh else official
        rows = if (typed.isEmpty()) here else here.filter { it.tag.contains(typed) }.sortedBy { !it.tag.startsWith(typed) }
        tagsAdapter.notifyDataSetChanged()
        binding.extrasPlaceholder.setText(if (here.isNotEmpty()) R.string.tag_search_none else if (isAgentTab) R.string.tags_of_agent_none else R.string.tags_empty)
        binding.extrasPlaceholder.beVisibleIf(isLoaded && rows.isEmpty())
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() = load({
        val dao = Extras.dao(this)
        val liked = dao.likedTags().toSet()
        val main = dao.mainTags().toSet()
        // only what is on this phone, a tag may also belong to photos deleted long ago
        val paths = Extras.visibleMedia(this, withVideos = true).map { it.path } + Extras.comics(this).map { it.path }
        val counts = Extras.tagsOf(this, paths).values.flatten().groupingBy { it.tag }.eachCount()
        val recipes = dao.recipes().groupBy { it.tag }.mapValues { recipeText(it.value) }
        (dao.tagCounts().map { it.tag } + liked + main).distinct().map { Row(it, counts[it] ?: 0, it in liked, it in main, recipes[it]) }
            .sortedWith(compareByDescending<Row> { it.isMain }.thenByDescending { it.isLiked }.thenByDescending { it.count }.thenBy { it.tag })
    }) {
        all = it
        isLoaded = true
        show()
    }

    private fun toggleLike(row: Row) = load({
        val dao = Extras.dao(this)
        if (row.isLiked) dao.unlikeTag(row.tag) else dao.likeTags(listOf(LikedTag(row.tag)))
    }) { reload() }

    private fun showMenu(view: View, row: Row) {
        PopupMenu(this, view).apply {
            menu.add(0, 6, 0, R.string.tag_photos)
            menu.add(0, 1, 1, org.fossify.commons.R.string.rename)
            menu.add(0, 5, 1, R.string.recipe_option)
            menu.add(0, 4, 3, R.string.tag_history)
            menu.add(0, 2, 2, org.fossify.commons.R.string.delete)
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> rename(row)
                    5 -> RecipeDialog(this@TagManagerActivity, row.tag) { reload() }
                    4 -> TagHistoryActivity.start(this@TagManagerActivity, row.tag)
                    6 -> TagPhotosActivity.start(this@TagManagerActivity, row.tag)
                    else -> ConfirmationDialog(this@TagManagerActivity, getString(R.string.tag_delete_question, row.tag, row.count)) {
                        load({ Extras.dao(this@TagManagerActivity).removeTag(row.tag) }) { reload() }
                    }
                }
                true
            }
        }.show()
    }

    private fun rename(row: Row) = askName(org.fossify.commons.R.string.rename, row.tag) { name ->
        load({ Extras.dao(this).renameTag(row.tag, name) }) { reload() }
    }

    /** A new tag may be made of others before any photo has it. */
    private fun addTag() = askName(R.string.recipe_new_tag, "") { name -> RecipeDialog(this, name) { reload() } }

    private fun askName(title: Int, start: String, done: (String) -> Unit) {
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.big_margin)
        val input = MyEditText(this).apply {
            id = R.id.tag_new_name
            setText(start)
            setSingleLine()
        }
        val holder = FrameLayout(this).apply {
            setPadding(margin, margin / 2, margin, 0)
            addView(input)
        }
        getAlertDialogBuilder()
            .setPositiveButton(org.fossify.commons.R.string.ok) { _, _ ->
                val name = cleanTag(input.text.toString())
                if (name.isNotEmpty()) done(name)
            }
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply { setupDialogStuff(holder, this, title) }
    }

    private class Holder(val views: ItemTagBinding) : RecyclerView.ViewHolder(views.root)

    private inner class TagsAdapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(ItemTagBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.views) {
            val row = rows[position]
            val color = getProperTextColor()
            tagName.text = row.tag
            tagName.setTextColor(color)
            tagRecipe.text = row.recipe?.let { "= $it" }
            tagRecipe.beVisibleIf(row.recipe != null)
            tagRecipe.setTextColor(color.adjustAlpha(0.7f))
            tagCount.text = row.count.toString()
            tagCount.setTextColor(color.adjustAlpha(0.7f))
            if (!row.isMain) {
                tagLike.setImageResource(org.fossify.commons.R.drawable.ic_check_vector)
                tagLike.contentDescription = getString(R.string.tag_accept)
                tagLike.applyColorFilter(ACCEPT_COLOR)
                tagLike.setOnClickListener { acceptTag(row.tag, row.count) { reload() } }
                tagMenu.setImageResource(R.drawable.ic_ban_vector)
                tagMenu.contentDescription = getString(R.string.tag_ban)
                tagMenu.applyColorFilter(BAN_COLOR)
                tagMenu.setOnClickListener { banTag(row.tag, row.count) { reload() } }
                tagHolder.setOnClickListener { TagPhotosActivity.start(this@TagManagerActivity, row.tag) }
                return@with
            }
            tagLike.contentDescription = getString(R.string.like)
            tagMenu.contentDescription = getString(R.string.tag_options)
            tagMenu.setImageResource(org.fossify.commons.R.drawable.ic_three_dots_vector)
            tagLike.setImageResource(if (row.isLiked) R.drawable.ic_heart_filled_vector else R.drawable.ic_heart_outline_vector)
            tagLike.applyColorFilter(if (row.isLiked) RandomActivity.LIKED_COLOR else color)
            tagMenu.applyColorFilter(color)
            tagLike.setOnClickListener { toggleLike(row) }
            tagMenu.setOnClickListener { showMenu(it, row) }
            tagHolder.setOnClickListener { TagsActivity.start(this@TagManagerActivity, tag = row.tag) }
        }
    }

    private companion object {
        const val ACCEPT_COLOR = 0xFF66BB6A.toInt()
        const val BAN_COLOR = 0xFFE57373.toInt()
    }
}
