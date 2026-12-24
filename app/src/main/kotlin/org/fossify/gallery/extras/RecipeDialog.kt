package org.fossify.gallery.extras

import android.view.inputmethod.EditorInfo
import androidx.core.widget.doAfterTextChanged
import org.fossify.commons.activities.BaseSimpleActivity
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
import org.fossify.gallery.R
import org.fossify.gallery.databinding.DialogTagsBinding

/** "samurai + (katana albo sword), bez armor" */
fun recipeText(context: android.content.Context, parts: List<RecipePart>): String {
    fun of(kind: Int) = parts.filter { it.kind == kind }.map { it.part }
    val banned = of(PART_BANNED)
    val either = of(PART_EITHER).joinToString(" ${context.getString(R.string.recipe_or)} ").let { if (" " in it && of(PART_NEEDED).isNotEmpty()) "($it)" else it }
    val without = if (banned.isEmpty()) "" else context.getString(R.string.recipe_without, banned.joinToString(", "))
    return listOf((of(PART_NEEDED) + either).filter { it.isNotEmpty() }.joinToString(" + "), without).filter { it.isNotEmpty() }.joinToString(", ")
}

/** What [tag] is made of: taps on another tag make it needed, one of several that are enough, forbidden, and take it out again. */
class RecipeDialog(private val activity: BaseSimpleActivity, private val tag: String, private val callback: () -> Unit) {
    private class Words(val parts: List<RecipePart>, val own: List<String>, val known: List<String>, val isKnown: Boolean)

    private val binding = DialogTagsBinding.inflate(activity.layoutInflater)
    private val parts = LinkedHashMap<String, Int>()
    private lateinit var words: Words

    init {
        activity.load({
            val dao = Extras.dao(activity)
            val recipes = dao.recipes()
            val vocabulary = knownTags(activity)
            val concepts = Concepts(vocabulary)
            // a tag made of this one, also through others, cannot be a part of it
            val closed = hashSetOf(tag)
            while (closed.addAll(recipes.filter { it.part in closed }.map { it.tag })) Unit
            val own = (dao.mainTags() + concepts.names).distinct().filter { it !in closed && it !in FILE_TAGS }.sorted()
            // also plain words which make poor tags alone but good parts, such as "weapon" or "white hair"
            val known = vocabulary.drop(RATINGS).filter { it.name !in closed }.sortedByDescending { it.count }.map { it.name }
            Words(recipes.filter { it.tag == tag }, own, (own + known).distinct(), concepts.meaningOf(tag) != null)
        }) {
            words = it
            it.parts.forEach { part -> parts[part.part] = part.kind }
            show()
        }
    }

    private fun show() {
        val text = activity.getProperTextColor()
        binding.tagsInput.setColors(text, activity.getProperPrimaryColor(), activity.getProperBackgroundColor())
        binding.tagsInput.setHint(R.string.tag_search)
        binding.tagsAdd.beGone()
        binding.tagsHereTitle.setText(R.string.recipe_parts)
        binding.tagsOthersTitle.setText(R.string.recipe_choose)
        listOf(binding.tagsPartial, binding.tagsHereTitle, binding.tagsOthersTitle).forEach { it.setTextColor(text) }
        binding.tagsPartial.beVisible()
        binding.tagsInput.doAfterTextChanged {
            draw()
            binding.tagsScroll.scrollTo(0, 0)
        }
        binding.tagsInput.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE || action == EditorInfo.IME_NULL) activity.hideKeyboard(binding.tagsInput)
            true
        }
        draw()
        activity.getAlertDialogBuilder()
            // set below, because the window stays open when something is missing
            .setPositiveButton(org.fossify.commons.R.string.ok, null)
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply {
                activity.setupDialogStuff(binding.root, this, titleText = activity.getString(R.string.recipe_title, tag)) { dialog ->
                    dialog.setCanceledOnTouchOutside(false)
                    dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                        if (parts.isNotEmpty() && parts.values.all { it == PART_BANNED } && !words.isKnown) {
                            activity.toast(R.string.recipe_needs_one)
                        } else {
                            dialog.dismiss()
                            save()
                        }
                    }
                }
            }
    }

    private fun draw() {
        binding.tagsChips.removeAllViews()
        binding.tagsOthers.removeAllViews()
        parts.forEach { (part, kind) ->
            val chip = when (kind) {
                PART_NEEDED -> activity.makeChip(part, ChipLook.ON)
                PART_EITHER -> activity.makeChip("${activity.getString(R.string.recipe_or)} $part", ChipLook.AGENT)
                else -> activity.makeChip(activity.getString(R.string.recipe_without, part), ChipLook.SOME)
            }
            binding.tagsChips.addView(chip.apply { setOnClickListener { tap(part) } })
        }
        val typed = cleanTag(binding.tagsInput.text.toString())
        // the model knows thousands of words, so those only come when looked for
        val offered = if (typed.isEmpty()) words.own else words.known.filter { it.contains(typed) }.sortedWith(compareBy({ it != typed }, { !it.startsWith(typed) }))
        offered.filter { it !in parts }.take(MOST_SHOWN).forEach { part ->
            binding.tagsOthers.addView(activity.makeChip(part, ChipLook.OFF).apply { setOnClickListener { tap(part) } })
        }
        binding.tagsHereTitle.beVisibleIf(parts.isNotEmpty())
        binding.tagsOthersTitle.setText(if (binding.tagsOthers.childCount > 0) R.string.recipe_choose else R.string.recipe_unknown)
        val help = activity.getString(R.string.recipe_help)
        binding.tagsPartial.text = if (parts.isEmpty()) help else "$tag = ${recipeText(activity, rows())}\n\n$help"
    }

    private fun tap(part: String) {
        when (parts[part]) {
            null -> parts[part] = PART_NEEDED
            PART_NEEDED -> parts[part] = PART_EITHER
            PART_EITHER -> parts[part] = PART_BANNED
            else -> parts.remove(part)
        }
        if (binding.tagsInput.text.toString().isNotEmpty()) binding.tagsInput.setText("") else draw()
    }

    private fun rows() = parts.map { RecipePart(tag, it.key, it.value) }

    private fun save() = activity.load({ Extras.dao(activity).saveRecipe(tag, rows()) }) {
        activity.toast(R.string.recipe_saved, android.widget.Toast.LENGTH_LONG)
        callback()
    }

    private companion object {
        const val MOST_SHOWN = 60

        // the first four words of the model rate the whole picture
        const val RATINGS = 4
    }
}
