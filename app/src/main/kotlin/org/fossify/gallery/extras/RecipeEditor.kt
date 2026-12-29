package org.fossify.gallery.extras

import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.extensions.toast
import org.fossify.gallery.R
import org.fossify.gallery.databinding.DialogTagsBinding

/**
 * Puts together the rules of a tag. They can be typed, "female/male" and a space, or "-knight" and a space, or made with the
 * tags below the field and its three buttons. [start] replaces the saved rules.
 */
class RecipeEditor(
    private val activity: BaseSimpleActivity, private val binding: DialogTagsBinding, private val tag: String,
    private val start: List<RecipePart>? = null, private val ready: () -> Unit
) {
    private class Words(val saved: List<RecipePart>, val own: List<String>, val all: List<String>, val concepts: Concepts, val examples: Int, val closed: Set<String>)

    private val rules = ArrayList<RecipeRule>()
    private lateinit var words: Words
    private var isChanging = false

    init {
        activity.load({
            val dao = Extras.dao(activity)
            val recipes = dao.recipes()
            val vocabulary = knownTags(activity)
            val concepts = Concepts(vocabulary)
            // these can still be forbidden, like "old ronin" for a "ronin", or be one of a few. A "dog girl" can have a "monster girl"
            // that may be a dog girl or a cat girl
            val closed = madeOf(tag, recipes.filter { it.kind == PART_NEEDED })
            val own = (dao.mainTags() + concepts.names).distinct().filter { it != tag && it !in FILE_TAGS }.sorted()
            // also plain words which make poor tags alone but good parts, such as "weapon" or "white hair"
            val known = vocabulary.drop(RATINGS).filter { it.name != tag && it.name.isNotEmpty() }.sortedByDescending { it.count }.map { it.name }
            Words(recipes.filter { it.tag == tag }, own, (own + known).distinct(), concepts, dao.rowsWithTag(tag).count { it.source == TAG_FROM_USER }, closed)
        }) {
            words = it
            rules.addAll(rulesOf(start ?: it.saved))
            setUp()
            ready()
        }
    }

    private fun setUp() {
        val text = activity.getProperTextColor()
        val input = binding.tagsInput
        input.setColors(text, activity.getProperPrimaryColor(), activity.getProperBackgroundColor())
        input.setHint(R.string.recipe_hint)
        binding.tagsAdd.beGone()
        binding.tagsHereTitle.setText(R.string.recipe_parts)
        listOf(binding.tagsPartial, binding.tagsHereTitle, binding.tagsOthersTitle).forEach { it.setTextColor(text) }
        binding.tagsPartial.beVisible()
        binding.root.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            fun button(viewId: Int, name: Int, action: () -> Unit) = addView(
                MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    id = viewId
                    setText(name)
                    setTextColor(text)
                    setPadding(0, 0, 0, 0)
                    setOnClickListener { action() }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (6 * resources.displayMetrics.density).toInt() }
            )
            button(R.id.recipe_add, R.string.recipe_add) { commit(false) }
            button(R.id.recipe_either, R.string.recipe_either) { either() }
            button(R.id.recipe_ban, R.string.recipe_ban) { if (input.text.toString().trim(' ', '-').isEmpty()) write("-") else commit(true) }
        }, 1)
        input.doAfterTextChanged {
            if (isChanging) return@doAfterTextChanged
            val typed = it.toString()
            // a space ends the rule, unless it is inside a longer name: "japanese " is no tag yet
            if (typed.endsWith("  ") || (typed.endsWith(" ") && isKnown(lastWord(typed)))) commit(false) else draw()
        }
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE || action == EditorInfo.IME_NULL) commit(false)
            true
        }
        draw()
    }

    private fun lastWord(typed: String) = partName(typed.substringAfterLast('/').trimStart(' ', '-', '\u2212', '+'))

    private fun isKnown(word: String) = word.isNotEmpty() && word != tag && (word in words.own || words.concepts.meaningOf(word) != null)

    private fun write(text: String) {
        isChanging = true
        binding.tagsInput.setText(text)
        binding.tagsInput.setSelection(text.length)
        isChanging = false
        draw()
    }

    private fun either() {
        val typed = binding.tagsInput.text.toString().trim()
        if (lastWord(typed).isNotEmpty()) write("$typed/")
    }

    /** Turns the text in the field into a rule. False when there is a word that nobody knows. */
    private fun commit(isBanned: Boolean): Boolean {
        val typed = parseRule(binding.tagsInput.text.toString())
        if (typed == null) {
            write("")
            return true
        }
        val stranger = typed.words.firstOrNull { !isKnown(it) }
        if (stranger != null) {
            activity.toast(activity.getString(if (stranger == tag) R.string.recipe_itself else R.string.recipe_unknown, stranger), android.widget.Toast.LENGTH_LONG)
            write(typed.text)
            return false
        }
        val loop = if (isBanned || typed.isBanned || typed.words.size > 1) null else typed.words.firstOrNull { it in words.closed }
        if (loop != null) {
            activity.toast(activity.getString(R.string.recipe_loop, loop, tag), android.widget.Toast.LENGTH_LONG)
            write(typed.text)
            return false
        }
        // a word has one place only, the newest one
        val others = rules.map { it.copy(words = it.words - typed.words.toSet()) }.filter { it.words.isNotEmpty() }
        rules.clear()
        rules.addAll(others)
        if (isBanned || typed.isBanned) typed.words.forEach { rules.add(RecipeRule(listOf(it), true)) } else rules.add(typed)
        write("")
        return true
    }

    private fun draw() {
        binding.tagsChips.removeAllViews()
        binding.tagsOthers.removeAllViews()
        rules.sortedBy { it.isBanned }.forEach { rule ->
            binding.tagsChips.addView(activity.makeChip(rule.label, if (rule.isBanned) ChipLook.SOME else ChipLook.ON).apply {
                isCloseIconVisible = true
                closeIconTint = textColors
                setOnCloseIconClickListener {
                    rules.remove(rule)
                    draw()
                }
                // back to the field to be changed
                setOnClickListener {
                    if (commit(false)) {
                        rules.remove(rule)
                        write(rule.text)
                    }
                }
            })
        }
        offers().forEach { word -> binding.tagsOthers.addView(activity.makeChip(word, ChipLook.OFF).apply { setOnClickListener { pick(word) } }) }
        binding.tagsHereTitle.beVisibleIf(rules.isNotEmpty())
        binding.tagsOthersTitle.setText(if (binding.tagsOthers.childCount > 0) R.string.recipe_choose else R.string.recipe_no_offers)
        val help = activity.getString(R.string.recipe_help)
        binding.tagsPartial.text = if (rules.isEmpty()) help else "$tag = ${recipeText(partsOf(tag, rules))}\n\n$help"
    }

    /** What fits the word being typed, or at least a part of it. */
    private fun offers(): List<String> {
        val typed = binding.tagsInput.text.toString()
        val word = lastWord(typed)
        val used = rules.flatMap { it.words }.toSet() + parseRule(typed)?.words.orEmpty().filter { it != word }
        val free = { list: List<String> -> list.filter { it !in used } }
        if (word.isEmpty()) return free(words.own).take(MOST_SHOWN)
        val exact = free(words.all).filter { it.contains(word) }.sortedWith(compareBy({ it != word }, { !it.startsWith(word) }))
        if (exact.size >= ENOUGH) return exact.take(MOST_SHOWN)
        val pieces = word.split(' ').filter { it.length > 2 }
        val similar = free(words.all).filter { name -> pieces.any { it in name.split(' ') } }.sortedByDescending { name -> pieces.count { it in name.split(' ') } }
        return (exact + similar).distinct().take(MOST_SHOWN)
    }

    /** Completes the word, then "/" adds another one to it and a space or a button ends the rule. */
    private fun pick(word: String) {
        val typed = binding.tagsInput.text.toString()
        val before = if ('/' in typed) typed.substringBeforeLast('/') + "/" else if (typed.trim().startsWith("-")) "-" else ""
        write(before + word)
        binding.tagsScroll.scrollTo(0, 0)
    }

    /** Null when something has to be corrected first. */
    fun parts(): List<RecipePart>? {
        if (!commit(false)) return null
        return partsOf(tag, rules)
    }

    /** What must not be there is enough, but the AI also has to know what to look for. */
    fun savedText(): String {
        val isBlind = rules.isNotEmpty() && rules.all { it.isBanned } && words.concepts.meaningOf(tag) == null && words.examples < TagRule.MIN_EXAMPLES
        return if (isBlind) activity.getString(R.string.recipe_saved_blind, tag, words.examples, TagRule.MIN_EXAMPLES) else activity.getString(R.string.recipe_saved)
    }

    companion object {
        private const val MOST_SHOWN = 60
        private const val ENOUGH = 5

        // the first four words of the model rate the whole picture
        const val RATINGS = 4

        /** The tag and everything made of it, also through others. */
        fun madeOf(tag: String, recipes: List<RecipePart>): Set<String> {
            val closed = hashSetOf(tag)
            while (closed.addAll(recipes.filter { it.part in closed }.map { it.tag })) Unit
            return closed
        }
    }
}

class RecipeDialog(private val activity: BaseSimpleActivity, private val tag: String, private val callback: () -> Unit) {
    private val binding = DialogTagsBinding.inflate(activity.layoutInflater)
    private val editor: RecipeEditor = RecipeEditor(activity, binding, tag) { show() }

    private fun show() {
        activity.getAlertDialogBuilder()
            // set below, because the window stays open when something is missing
            .setPositiveButton(org.fossify.commons.R.string.ok, null)
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply {
                activity.setupDialogStuff(binding.root, this, titleText = activity.getString(R.string.recipe_title, tag)) { dialog ->
                    dialog.setCanceledOnTouchOutside(false)
                    dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                        editor.parts()?.let {
                            dialog.dismiss()
                            save(it)
                        }
                    }
                }
            }
    }

    private fun save(parts: List<RecipePart>) = activity.load({ Extras.dao(activity).saveRecipe(tag, parts) }) {
        activity.toast(editor.savedText(), android.widget.Toast.LENGTH_LONG)
        callback()
    }
}
