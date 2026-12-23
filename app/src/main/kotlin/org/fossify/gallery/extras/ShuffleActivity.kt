package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.chip.ChipGroup
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyEditText
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R

/** Choose tags, liked ones first, and shuffle the photos that have all of them. */
class ShuffleActivity : ExtrasListActivity() {
    private val chosen = LinkedHashSet<String>()
    private var folder = ""
    private var isLimitedToFolder = false
    private var liked = emptyList<String>()
    private var photos = emptyList<Pair<String, Set<String>>>()
    private lateinit var input: MyEditText
    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        folder = intent.getStringExtra(SCOPE_FOLDER).orEmpty()
        isLimitedToFolder = savedInstanceState?.getBoolean(LIMITED) ?: folder.isNotEmpty()
        savedInstanceState?.getStringArrayList(CHOSEN)?.let(chosen::addAll)
        binding.extrasToolbar.setTitle(R.string.shuffle_title)

        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        input = MyEditText(this).apply {
            id = R.id.shuffle_input
            setHint(R.string.shuffle_type_tag)
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE
            doAfterTextChanged { show() }
            setOnEditorActionListener { _, _, _ ->
                chooseTyped()
                true
            }
        }
        binding.extrasHeader.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(margin, margin / 2, margin, margin / 2)
        })
        binding.extrasHeader.beVisible()

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(margin, 0, margin, margin)
        }
        (binding.extrasList.parent as FrameLayout).addView(ScrollView(this).apply { addView(content) })
        binding.extrasButton.setOnClickListener {
            val count = matching().size
            if (count == 0) toast(R.string.nothing_to_shuffle) else RandomActivity.startTags(this, scope(), chosen)
        }
    }

    override fun onResume() {
        super.onResume()
        load({
            val media = (Extras.visibleMedia(this) + if (folder.isEmpty()) emptyList() else Extras.visibleMedia(this, folder)).distinctBy { it.path }
            val tags = Extras.tagsOf(this, media.map { it.path })
            media.map { m -> m.path to tags[m.path].orEmpty().map { it.tag }.toSet() } to Extras.dao(this).likedTags()
        }) { (found, likedTags) ->
            photos = found
            liked = likedTags
            show()
            binding.extrasButton.beVisible()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(LIMITED, isLimitedToFolder)
        outState.putStringArrayList(CHOSEN, ArrayList(chosen))
    }

    private fun scope() = if (isLimitedToFolder) folder else ""

    private fun inScope() = photos.filter { !isLimitedToFolder || with(FolderTree) { it.first.isInside(folder) } }

    private fun matching() = inScope().filter { matchesTags(it.second, chosen, emptySet()) }

    private fun chooseTyped() {
        val typed = cleanTag(input.text.toString())
        if (typed.isEmpty()) return hideKeyboard()
        val known = photos.flatMap { it.second }.toSet()
        val tag = typed.takeIf { it in known } ?: known.filter { it.contains(typed) }.minByOrNull { it.length }
        if (tag == null) {
            toast(R.string.shuffle_no_tag)
            return
        }
        chosen.add(tag)
        input.setText("")
        hideKeyboard()
    }

    private fun show() {
        val counts = HashMap<String, Int>()
        inScope().forEach { (_, tags) -> tags.forEach { counts[it] = (counts[it] ?: 0) + 1 } }
        chosen.forEach { counts.putIfAbsent(it, 0) }
        val typed = cleanTag(input.text.toString())
        val all = counts.keys.filter { typed.isEmpty() || it.contains(typed) || it in chosen }
            .sortedWith(compareByDescending<String> { counts[it] }.thenBy { it })

        content.removeAllViews()
        if (folder.isNotEmpty()) {
            val label = if (isLimitedToFolder) getString(R.string.tags_scope_here, folder.getFilenameFromPath()) else getString(R.string.tags_scope_all)
            section(null, listOf(label)) { makeChip(it, ChipLook.AGENT).apply { setOnClickListener { isLimitedToFolder = !isLimitedToFolder; show() } } }
        }
        val chip = { tag: String ->
            makeChip("$tag  ${counts[tag]}", if (tag in chosen) ChipLook.ON else ChipLook.OFF).apply {
                setOnClickListener {
                    if (!chosen.remove(tag)) chosen.add(tag)
                    show()
                }
            }
        }
        section(R.string.liked_tags, all.filter { it in liked }, chip)
        section(R.string.other_tags, all.filter { it !in liked }, chip)
        if (counts.isEmpty()) text(R.string.shuffle_no_tags_yet)

        val count = matching().size
        binding.extrasButton.text = if (chosen.isEmpty()) getString(R.string.shuffle_all, count) else getString(R.string.shuffle_some, count)
    }

    private fun section(title: Int?, tags: List<String>, chip: (String) -> android.view.View) {
        if (tags.isEmpty()) return
        title?.let(::text)
        content.addView(ChipGroup(this).apply { tags.forEach { addView(chip(it)) } })
    }

    private fun text(value: Int) = content.addView(MyTextView(this).apply {
        setText(value)
        setTextColor(getProperTextColor())
        textSize = 16f
        setPadding(0, resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin), 0, 0)
    })

    companion object {
        private const val LIMITED = "limited"
        private const val CHOSEN = "chosen"

        fun start(context: Context, folder: String) =
            context.startActivity(Intent(context, ShuffleActivity::class.java).putExtra(SCOPE_FOLDER, folder))
    }
}
