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
import org.fossify.commons.extensions.getParentPath
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyEditText
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.extensions.config

/** Choose tags, liked ones first, to shuffle the photos that have all of them, or choose the folders to shuffle. */
class ShuffleActivity : ExtrasListActivity() {
    private val chosen = LinkedHashSet<String>()
    private val chosenFolders = LinkedHashSet<String>()
    private lateinit var modes: ChipGroup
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
        savedInstanceState?.getStringArrayList(CHOSEN_FOLDERS)?.let(chosenFolders::addAll)
        binding.extrasToolbar.setTitle(R.string.shuffle_title)

        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        input = MyEditText(this).apply {
            id = R.id.shuffle_input
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE
            doAfterTextChanged { show() }
            setOnEditorActionListener { _, _, _ ->
                chooseTyped()
                true
            }
        }
        modes = ChipGroup(this)
        binding.extrasHeader.addView(modes, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(margin, 0, margin, 0)
        })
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
            when {
                count == 0 -> toast(R.string.nothing_to_shuffle)
                config.isShufflingByFolders && chosenFolders.isNotEmpty() -> RandomActivity.startFolders(this, chosenFolders)
                config.isShufflingByFolders -> RandomActivity.startRandom(this, "")
                else -> RandomActivity.startTags(this, scope(), chosen)
            }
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
        outState.putStringArrayList(CHOSEN_FOLDERS, ArrayList(chosenFolders))
    }

    private fun scope() = if (isLimitedToFolder) folder else ""

    private fun inScope() = photos.filter { !isLimitedToFolder || with(FolderTree) { it.first.isInside(folder) } }

    private fun matching() = if (config.isShufflingByFolders) {
        photos.filter { chosenFolders.isEmpty() || it.first.getParentPath() in chosenFolders }
    } else {
        inScope().filter { matchesTags(it.second, chosen, emptySet()) }
    }

    private fun chooseTyped() {
        val typed = cleanTag(input.text.toString())
        if (typed.isEmpty() || config.isShufflingByFolders) return hideKeyboard()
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

    private fun showModes() {
        modes.removeAllViews()
        listOf(false to R.string.tags, true to R.string.folders_home).forEach { (isFolders, name) ->
            modes.addView(makeChip(getString(name), if (config.isShufflingByFolders == isFolders) ChipLook.ON else ChipLook.OFF).apply {
                setOnClickListener {
                    config.isShufflingByFolders = isFolders
                    input.setText("")
                    show()
                }
            })
        }
        input.setHint(if (config.isShufflingByFolders) R.string.shuffle_type_folder else R.string.shuffle_type_tag)
    }

    private fun showFolders() {
        val counts = photos.groupingBy { it.first.getParentPath() }.eachCount()
        val names = counts.keys.groupingBy { it.getFilenameFromPath().lowercase() }.eachCount()
        val typed = input.text.toString().trim()
        val shown = counts.keys.filter { it.getFilenameFromPath().contains(typed, true) || it in chosenFolders }
            .sortedBy { it.getFilenameFromPath().lowercase() }
        section(null, shown) { path ->
            val name = path.getFilenameFromPath()
            // two folders with the same name are told apart by the folder above
            val label = if (names[name.lowercase()] == 1) name else "${path.getParentPath().getFilenameFromPath()} › $name"
            makeChip("$label  ${counts[path]}", if (path in chosenFolders) ChipLook.ON else ChipLook.OFF).apply {
                setOnClickListener {
                    if (!chosenFolders.remove(path)) chosenFolders.add(path)
                    show()
                }
            }
        }
    }

    private fun showButton(isAll: Boolean) {
        val count = matching().size
        binding.extrasButton.text = getString(if (isAll) R.string.shuffle_all else R.string.shuffle_some, count)
    }

    private fun show() {
        showModes()
        if (config.isShufflingByFolders) {
            content.removeAllViews()
            showFolders()
            showButton(chosenFolders.isEmpty())
            return
        }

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

        showButton(chosen.isEmpty())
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
        private const val CHOSEN_FOLDERS = "chosen_folders"

        fun start(context: Context, folder: String) =
            context.startActivity(Intent(context, ShuffleActivity::class.java).putExtra(SCOPE_FOLDER, folder))
    }
}
