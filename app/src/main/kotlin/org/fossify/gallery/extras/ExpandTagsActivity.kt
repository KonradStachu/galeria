package org.fossify.gallery.extras

import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.google.android.material.chip.ChipGroup
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.onTextChangeListener
import org.fossify.commons.views.MyEditText
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R

/** Choose a few tags, own ones or from the library, and the agent looks for more photos of them in the whole gallery. */
class ExpandTagsActivity : ExtrasListActivity() {
    private val chosen = LinkedHashSet<String>()
    private var own = emptyList<String>()
    private var library = emptyList<LibraryTag>()
    private lateinit var search: MyEditText
    private lateinit var picked: ChipGroup
    private lateinit var others: ChipGroup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.agent_expand)
        binding.extrasList.beGone()
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        binding.extrasHeader.addView(MyTextView(this).apply {
            setText(R.string.agent_expand_choose)
            setTextColor(getProperTextColor())
            alpha = 0.7f
            setPadding(margin, 0, margin, margin / 2)
        })
        search = MyEditText(this).apply {
            id = R.id.expand_search
            setHint(R.string.tag_search)
            isSingleLine = true
            setColors(getProperTextColor(), getProperPrimaryColor(), getProperBackgroundColor())
            onTextChangeListener { draw() }
        }
        binding.extrasHeader.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(margin, 0, margin, margin / 2)
        })
        binding.extrasHeader.beVisible()
        picked = ChipGroup(this).apply { id = R.id.expand_picked }
        others = ChipGroup(this).apply { id = R.id.expand_others }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(margin, 0, margin, margin)
            addView(picked)
            addView(others)
        }
        (binding.extrasList.parent as FrameLayout).addView(ScrollView(this).apply { addView(content) }, 0)
        binding.extrasButton.setOnClickListener {
            hideKeyboard()
            Agent.startFor(this, chosen.toList(), Agent.Job.EXPAND) { finish() }
        }
        load({
            val dao = Extras.dao(this)
            val used = dao.tagCounts().associate { it.tag to it.cnt }
            val main = dao.mainTags().filter { it !in FILE_TAGS }.sortedByDescending { used[it] ?: 0 }
            main to Library.read(this)
        }) { (main, known) ->
            own = main
            library = known
            draw()
        }
    }

    private fun draw() {
        val typed = cleanTag(search.text.toString())
        picked.removeAllViews()
        others.removeAllViews()
        chosen.forEach { add(picked, it, ChipLook.ON) }
        val mine = own.filter { it !in chosen && it.contains(typed) }.sortedBy { !it.startsWith(typed) }
        val names = own.toHashSet()
        val known = if (typed.isEmpty()) emptyList() else Library.search(library, typed).map { it.tag }.filter { it !in chosen && it !in names }.take(MOST_KNOWN)
        mine.forEach { add(others, it, ChipLook.OFF) }
        known.forEach { add(others, it, ChipLook.AGENT) }
        binding.extrasButton.beVisibleIf(chosen.isNotEmpty())
        binding.extrasButton.text = getString(R.string.agent_expand_start, chosen.size)
    }

    private fun add(group: ChipGroup, tag: String, look: ChipLook) = group.addView(makeChip(tag, look).apply {
        setOnClickListener {
            if (!chosen.remove(tag)) chosen.add(tag)
            // clearing the field draws everything again
            if (search.text.isNullOrEmpty()) draw() else search.setText("")
        }
    })

    private companion object {
        const val MOST_KNOWN = 40
    }
}
