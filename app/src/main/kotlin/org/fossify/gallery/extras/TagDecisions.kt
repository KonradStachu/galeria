package org.fossify.gallery.extras

import android.widget.LinearLayout
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyAppCompatCheckbox
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R

/** A word of the agent becomes one of the owner's. Its photos are only confirmed when asked for, since some may be wrong. */
fun BaseSimpleActivity.acceptTag(tag: String, photos: Int, done: () -> Unit) {
    val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
    val question = MyTextView(this).apply {
        setText(R.string.tag_accept_question)
        setTextColor(getProperTextColor())
        textSize = 16f
    }
    val onPhotos = MyAppCompatCheckbox(this).apply {
        id = R.id.tag_accept_photos
        text = getString(R.string.tag_accept_photos, photos)
        setColors(getProperTextColor(), getProperPrimaryColor(), getProperBackgroundColor())
    }
    val view = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(margin * 3 / 2, margin, margin * 3 / 2, 0)
        addView(question)
        addView(onPhotos, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = margin })
    }
    getAlertDialogBuilder()
        .setPositiveButton(R.string.tag_accept) { _, _ -> load({
            TagKinds.settle(this, tag)
            Extras.dao(this).acceptTag(tag, onPhotos.isChecked)
        }) { done() } }
        .setNegativeButton(org.fossify.commons.R.string.cancel, null)
        .apply { setupDialogStuff(view, this, titleText = tag) }
}

/** The word can also be banned as another name of one of the owner's tags, then the AI gives that one instead. */
fun BaseSimpleActivity.banTag(tag: String, photos: Int, done: () -> Unit) = load({ meaningToOwner(tag) }) { meaning ->
    val question = getString(R.string.tag_ban_question, tag, photos) + if (meaning != null) "\n\n" + getString(R.string.tag_ban_known_as, tag, meaning) else ""
    val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
    val view = MyTextView(this).apply {
        text = question
        setTextColor(getProperTextColor())
        textSize = 16f
        setPadding(margin * 3 / 2, margin * 3 / 2, margin * 3 / 2, 0)
    }
    getAlertDialogBuilder()
        .setPositiveButton(R.string.tag_ban) { _, _ -> banNow(tag, done) }
        .setNeutralButton(R.string.tag_ban_as) { _, _ -> banAs(tag, done) }
        .setNegativeButton(org.fossify.commons.R.string.cancel, null)
        .apply { setupDialogStuff(view, this) }
}

/** Asks what the word means, then bans it. */
fun BaseSimpleActivity.banAs(tag: String, done: () -> Unit) {
    RecipeDialog(this, tag) { banNow(tag, done) }
}

private fun BaseSimpleActivity.meaningToOwner(tag: String) =
    Extras.dao(this).recipes().filter { it.tag == tag }.takeIf { it.isNotEmpty() && Concepts(knownTags(this)).meaningOf(tag) != null }?.let(::recipeText)

private fun BaseSimpleActivity.banNow(tag: String, done: () -> Unit) = load({
    Extras.removeTag(this, tag)
    meaningToOwner(tag)
}) { meaning ->
    toast(if (meaning == null) getString(R.string.tag_banned, tag) else getString(R.string.tag_banned_as, tag, meaning), android.widget.Toast.LENGTH_LONG)
    done()
}
