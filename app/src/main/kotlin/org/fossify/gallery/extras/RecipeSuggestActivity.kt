package org.fossify.gallery.extras

import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.progressindicator.CircularProgressIndicator
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.databinding.DialogTagsBinding

/** Choose tags, the agent works out what they are made of, then each one is approved, changed or skipped. */
class RecipeSuggestActivity : ExtrasListActivity() {
    private class Choice(val tag: String, val photos: Int, val hasRecipe: Boolean)

    private val chosen = LinkedHashSet<String>()
    private val chips = lazy { ChipGroup(this) }
    private lateinit var content: FrameLayout
    private lateinit var info: MyTextView
    private lateinit var skip: MaterialButton
    private var choices = emptyList<Choice>()
    private var found = emptyList<RecipeFinder.Found>()
    private var at = -1
    private var editor: RecipeEditor? = null
    private var saved = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.agent_recipes)
        binding.extrasList.beGone()
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        info = MyTextView(this).apply {
            id = R.id.recipe_info
            setText(R.string.recipe_choose_tags)
            setPadding(margin, 0, margin, margin / 2)
        }
        binding.extrasHeader.addView(info)
        binding.extrasHeader.beVisible()
        content = FrameLayout(this)
        (binding.extrasList.parent as FrameLayout).addView(content, 0)
        skip = MaterialButton(this, null, android.R.attr.borderlessButtonStyle).apply {
            id = R.id.recipe_skip
            setText(R.string.sort_skip)
            beGone()
            setOnClickListener { next() }
        }
        binding.extrasHolder.addView(skip, binding.extrasHolder.indexOfChild(binding.extrasButton))
        binding.extrasButton.setOnClickListener { if (at == -1) work() else approve() }
        content.addView(ScrollView(this).apply {
            setPadding(margin, 0, margin, 0)
            addView(chips.value)
        })
        load({
            val dao = Extras.dao(this)
            val counts = dao.allTags().filter { it.source == TAG_FROM_USER }.groupingBy { it.tag }.eachCount()
            val recipes = dao.recipes().mapTo(HashSet()) { it.tag }
            (dao.mainTags() + Concepts(knownTags(this)).names).distinct().filter { it !in FILE_TAGS }
                .map { Choice(it, counts[it] ?: 0, it in recipes) }.sortedWith(compareByDescending<Choice> { it.photos }.thenBy { it.tag })
        }) {
            choices = it
            drawChoices()
        }
    }

    override fun onResume() {
        super.onResume()
        skip.setTextColor(getProperTextColor())
        binding.extrasButton.backgroundTintList = android.content.res.ColorStateList.valueOf(GREEN)
        binding.extrasButton.setTextColor(0xFFFFFFFF.toInt())
    }

    private fun drawChoices() {
        chips.value.removeAllViews()
        choices.forEach { choice ->
            val label = "${choice.tag}  ${choice.photos}${if (choice.hasRecipe) "  ✓" else ""}"
            chips.value.addView(makeChip(label, if (choice.tag in chosen) ChipLook.ON else ChipLook.OFF).apply {
                setOnClickListener {
                    if (!chosen.remove(choice.tag)) chosen.add(choice.tag)
                    drawChoices()
                }
            })
        }
        binding.extrasButton.beVisibleIf(chosen.isNotEmpty())
        binding.extrasButton.text = getString(R.string.recipe_work_out, chosen.size)
    }

    private fun work() {
        binding.extrasButton.beGone()
        info.setText(R.string.recipe_working)
        content.removeAllViews()
        content.addView(
            CircularProgressIndicator(this).apply { isIndeterminate = true },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER)
        )
        load({ RecipeFinder.find(this, chosen.toList()) }) {
            found = it
            next()
        }
    }

    private fun next() {
        hideKeyboard()
        at++
        if (at >= found.size) {
            toast(getString(R.string.recipe_all_done, saved), android.widget.Toast.LENGTH_LONG)
            finish()
            return
        }
        val now = found[at]
        editor = null
        binding.extrasToolbar.title = getString(R.string.recipe_step, now.tag, at + 1, found.size)
        val views = DialogTagsBinding.inflate(layoutInflater)
        editor = RecipeEditor(this, views, now.tag, if (now.rules.isEmpty()) null else partsOf(now.tag, now.rules)) {
            content.removeAllViews()
            content.addView(views.root, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            info.text = when {
                now.rules.isNotEmpty() && now.isGuess -> getString(R.string.recipe_found_guess, now.hits, now.examples, now.strangers)
                now.rules.isNotEmpty() -> getString(R.string.recipe_found, now.hits, now.examples, now.strangers)
                now.examples < RecipeFinder.FEWEST -> getString(R.string.recipe_too_few, now.examples)
                else -> getString(R.string.recipe_nothing)
            }
            binding.extrasButton.setText(R.string.tag_session_approve)
            binding.extrasButton.beVisible()
            skip.beVisible()
        }
    }

    private fun approve() {
        val parts = editor?.parts() ?: return
        val tag = found[at].tag
        editor = null
        load({ Extras.dao(this).saveRecipe(tag, parts) }) {
            if (parts.isNotEmpty()) saved++
            next()
        }
    }
}
