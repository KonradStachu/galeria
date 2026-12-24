package org.fossify.gallery.extras

import android.view.inputmethod.EditorInfo
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.chip.Chip
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.gallery.R
import org.fossify.gallery.databinding.DialogTagsBinding

/** Shows and changes the tags of one or many photos. Nothing is written until OK. */
class TagsDialog(private val activity: BaseSimpleActivity, private val paths: List<String>, private val callback: () -> Unit) {
    private val binding = DialogTagsBinding.inflate(activity.layoutInflater)
    private val editor: TagsEditor = TagsEditor(activity, binding, paths) { show() }

    private fun show() {
        val title = if (paths.size == 1) activity.getString(when {
            !java.io.File(paths[0]).isDirectory -> R.string.tags
            Folders.isComicLoaded(paths[0]) -> R.string.comic_tags
            else -> R.string.folder_tags
        }) else activity.getString(R.string.tags_for_many, paths.size)
        activity.getAlertDialogBuilder()
            .setPositiveButton(org.fossify.commons.R.string.ok) { _, _ -> save() }
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply {
                activity.setupDialogStuff(binding.root, this, titleText = title) { dialog ->
                    // a touch next to the window, easy with the keyboard open, must not throw the tags away
                    dialog.setCancelable(false)
                    dialog.setCanceledOnTouchOutside(false)
                }
            }
    }

    private fun save() {
        val (add, remove) = editor.changes()
        activity.load({ Extras.changeTags(activity, paths, add, remove) }) { callback() }
    }
}

/**
 * The field and the tags of [paths] in a [binding] of its own. With [isApproving] everything left on the photo counts as right,
 * also the guesses of the agent, so a tap on a guess takes it off.
 */
class TagsEditor(
    private val activity: BaseSimpleActivity, private val binding: DialogTagsBinding, private val paths: List<String>,
    private val isApproving: Boolean = false, private val ready: () -> Unit
) {
    private enum class State { ALL, SOME, NONE }

    private val before = LinkedHashMap<String, State>()
    private val now = LinkedHashMap<String, State>()
    private val fromAgent = HashSet<String>()
    // tapped or typed: a guess of the agent confirmed by hand
    private val confirmed = HashSet<String>()
    private val chips = HashMap<Pair<String, ChipLook>, Chip>()

    init {
        activity.load({
            Triple(Extras.tagsOf(activity, paths), Extras.dao(activity).tagCounts(), Extras.dao(activity).mainTags().toSet())
        }) { (tags, counts, main) ->
            val uses = tags.values.flatten().groupBy { it.tag }
            // tags of these photos, then own ones, then those of the agent, always the most used first
            val known = counts.sortedByDescending { it.cnt }.map { it.tag }
            known.sortedWith(compareByDescending<String> { uses[it]?.size ?: 0 }.thenByDescending { it in main }).forEach { tag ->
                val rows = uses[tag].orEmpty()
                val state = if (rows.isEmpty()) State.NONE else if (rows.size >= tags.size) State.ALL else State.SOME
                before[tag] = state
                now[tag] = state
                if (rows.isNotEmpty() && rows.all { it.source == TAG_FROM_AGENT }) fromAgent.add(tag)
            }
            show()
        }
    }

    private fun show() {
        val text = activity.getProperTextColor()
        binding.tagsInput.setColors(text, activity.getProperPrimaryColor(), activity.getProperBackgroundColor())
        listOf(binding.tagsPartial, binding.tagsHereTitle, binding.tagsOthersTitle).forEach { it.setTextColor(text) }
        binding.tagsAdd.applyColorFilter(text)
        // nothing pops up over the field, matching tags only move to the front of the list below
        binding.tagsInput.doAfterTextChanged {
            draw()
            binding.tagsScroll.scrollTo(0, 0)
        }
        binding.tagsAdd.setOnClickListener { addTyped() }
        binding.tagsInput.setOnEditorActionListener { _, action, _ ->
            // also the Enter key of keyboards that do not send the action
            if (action == EditorInfo.IME_ACTION_DONE || action == EditorInfo.IME_NULL) addTyped()
            true
        }
        if (paths.size == 1) binding.tagsHereTitle.setText(R.string.tags_here_one)
        if (isApproving) binding.tagsPartial.setText(R.string.tag_session_guesses)
        draw()
        ready()
    }

    private fun addTyped() {
        // "samurai, sword" adds both
        binding.tagsInput.text.toString().split(',').map(::cleanTag).filter { it.isNotEmpty() }.forEach {
            now[it] = State.ALL
            if (fromAgent.remove(it)) confirmed.add(it)
        }
        // this also draws the tags again
        binding.tagsInput.setText("")
    }

    private fun draw() {
        binding.tagsChips.removeAllViews()
        binding.tagsOthers.removeAllViews()
        val typed = cleanTag(binding.tagsInput.text.toString().substringAfterLast(','))
        val matches = { tag: String -> typed.isNotEmpty() && tag.contains(typed) }
        now.entries.sortedWith(compareByDescending<Map.Entry<String, State>> { matches(it.key) }.thenBy { it.value.ordinal }).take(300).forEach { (tag, state) ->
            val look = when {
                state == State.NONE -> ChipLook.OFF
                state == State.SOME -> ChipLook.SOME
                tag in fromAgent -> ChipLook.AGENT
                else -> ChipLook.ON
            }
            // drawn on every letter, so the chips are kept
            (if (state == State.NONE) binding.tagsOthers else binding.tagsChips).addView(chips.getOrPut(tag to look) {
                activity.makeChip(tag, look).apply { setOnClickListener { toggle(tag) } }
            })
        }
        binding.tagsHereTitle.beVisibleIf(binding.tagsChips.childCount > 0)
        binding.tagsOthersTitle.beVisibleIf(binding.tagsOthers.childCount > 0)
        binding.tagsPartial.beVisibleIf(if (isApproving) fromAgent.isNotEmpty() else now.values.any { it == State.SOME })
    }

    private fun toggle(tag: String) {
        // a guess of the agent looks like a tag that is not picked yet, so the first tap picks it
        if (fromAgent.remove(tag) && !isApproving) confirmed.add(tag) else now[tag] = if (now[tag] == State.ALL) State.NONE else State.ALL
        if (now[tag] == State.SOME) now[tag] = State.ALL
        // a tag found by typing is picked, the field is free for the next one
        if (binding.tagsInput.text.toString().isNotEmpty()) binding.tagsInput.setText("") else draw()
    }

    /** What to add and what to take off, with a tag still in the field. */
    fun changes(): Pair<Set<String>, Set<String>> {
        addTyped()
        if (isApproving) confirmed.addAll(fromAgent)
        val add = now.filter { it.value == State.ALL && (before[it.key] != State.ALL || it.key in confirmed) }.keys.toSet()
        val remove = now.filter { it.value == State.NONE && before[it.key] != null && before[it.key] != State.NONE }.keys.toSet()
        return add to remove
    }
}
