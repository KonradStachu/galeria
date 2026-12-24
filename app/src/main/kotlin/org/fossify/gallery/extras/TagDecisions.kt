package org.fossify.gallery.extras

import android.widget.LinearLayout
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.dialogs.ConfirmationDialog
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
        .setPositiveButton(R.string.tag_accept) { _, _ -> load({ Extras.dao(this).acceptTag(tag, onPhotos.isChecked) }) { done() } }
        .setNegativeButton(org.fossify.commons.R.string.cancel, null)
        .apply { setupDialogStuff(view, this, titleText = tag) }
}

fun BaseSimpleActivity.banTag(tag: String, photos: Int, done: () -> Unit) {
    ConfirmationDialog(this, getString(R.string.tag_ban_question, tag, photos), positive = R.string.tag_ban) {
        load({ Extras.dao(this).removeTag(tag) }) {
            toast(getString(R.string.tag_banned, tag))
            done()
        }
    }
}
