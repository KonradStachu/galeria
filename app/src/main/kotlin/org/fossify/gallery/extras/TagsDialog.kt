package org.fossify.gallery.extras

import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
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
    private enum class State { ALL, SOME, NONE }

    private val binding = DialogTagsBinding.inflate(activity.layoutInflater)
    private val before = LinkedHashMap<String, State>()
    private val now = LinkedHashMap<String, State>()
    private val fromAgent = HashSet<String>()
    // tapped twice: a guess of the agent confirmed by hand
    private val confirmed = HashSet<String>()

    init {
        activity.load({ Extras.tagsOf(activity, paths) to Extras.dao(activity).tagCounts() }) { (tags, counts) ->
            val uses = tags.values.flatten().groupBy { it.tag }
            counts.map { it.tag }.sortedByDescending { uses[it]?.size ?: 0 }.forEach { tag ->
                val rows = uses[tag].orEmpty()
                val state = if (rows.isEmpty()) State.NONE else if (rows.size >= tags.size) State.ALL else State.SOME
                before[tag] = state
                now[tag] = state
                if (rows.isNotEmpty() && rows.all { it.source == TAG_FROM_AGENT }) fromAgent.add(tag)
            }
            show(counts.map { it.tag })
        }
    }

    private fun show(known: List<String>) {
        val text = activity.getProperTextColor()
        binding.tagsInput.setColors(text, activity.getProperPrimaryColor(), activity.getProperBackgroundColor())
        binding.tagsPartial.setTextColor(text)
        binding.tagsAdd.applyColorFilter(text)
        binding.tagsInput.setAdapter(ArrayAdapter(activity, android.R.layout.simple_dropdown_item_1line, known))
        binding.tagsInput.setOnItemClickListener { _, _, _, _ -> addTyped() }
        binding.tagsAdd.setOnClickListener { addTyped() }
        binding.tagsInput.setOnEditorActionListener { _, action, _ ->
            // also the Enter key of keyboards that do not send the action
            if (action == EditorInfo.IME_ACTION_DONE || action == EditorInfo.IME_NULL) addTyped()
            true
        }
        draw()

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

    private fun addTyped() {
        // "samurai, sword" adds both
        binding.tagsInput.text.toString().split(',').map(::cleanTag).filter { it.isNotEmpty() }.forEach {
            now[it] = State.ALL
            if (fromAgent.remove(it)) confirmed.add(it)
        }
        binding.tagsInput.setText("")
        draw()
    }

    private fun draw() {
        binding.tagsChips.removeAllViews()
        now.entries.sortedBy { it.value.ordinal }.take(80).forEach { (tag, state) ->
            val look = when {
                state == State.NONE -> ChipLook.OFF
                state == State.SOME -> ChipLook.EXCLUDED
                tag in fromAgent -> ChipLook.AGENT
                else -> ChipLook.ON
            }
            val chip = activity.makeChip(if (state == State.SOME) "– $tag" else tag, look)
            chip.setOnClickListener {
                now[tag] = if (now[tag] == State.ALL) State.NONE else State.ALL
                if (fromAgent.remove(tag)) confirmed.add(tag)
                draw()
            }
            binding.tagsChips.addView(chip)
        }
        binding.tagsPartial.beVisibleIf(now.values.any { it == State.SOME })
    }

    private fun save() {
        addTyped()
        val add = now.filter { it.value == State.ALL && (before[it.key] != State.ALL || it.key in confirmed) }.keys.toSet()
        val remove = now.filter { it.value == State.NONE && before[it.key] != null && before[it.key] != State.NONE }.keys.toSet()
        activity.load({ Extras.changeTags(activity, paths, add, remove) }) { callback() }
    }
}
