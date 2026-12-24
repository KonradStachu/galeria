package org.fossify.gallery.extras

import android.view.ViewGroup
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

/** Takes all tags off photos, or off everything inside folders. Says how many there are and asks first. */
class ClearTagsDialog(private val activity: BaseSimpleActivity, private val paths: List<String>, private val callback: () -> Unit) {
    init {
        activity.load({ Extras.tagsToClear(activity, paths) }) {
            if (it.tags == 0 && it.folderTags == 0) activity.toast(R.string.clear_tags_none) else ask(it)
        }
    }

    private fun ask(found: Extras.TagsToClear) {
        val color = activity.getProperTextColor()
        val question = MyTextView(activity).apply {
            id = R.id.clear_tags_question
            text = if (found.tags > 0) {
                activity.getString(R.string.clear_tags_question, found.tags, found.keys.size)
            } else {
                activity.getString(R.string.clear_folder_tags_question, found.folderTags)
            }
            setTextColor(color)
            textSize = 16f
        }
        // the tags of the folder itself also help the agent to choose folders, so they go only when asked for
        val withFolder = MyAppCompatCheckbox(activity).apply {
            id = R.id.clear_tags_folder
            text = activity.getString(R.string.clear_tags_folder_too, found.folderTags)
            setColors(color, activity.getProperPrimaryColor(), activity.getProperBackgroundColor())
        }
        val margin = activity.resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        val view = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(margin * 3 / 2, margin, margin * 3 / 2, 0)
            addView(question)
            if (found.tags > 0 && found.folderTags > 0) {
                addView(withFolder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = margin })
            }
        }
        activity.getAlertDialogBuilder()
            .setPositiveButton(R.string.clear_tags_yes) { _, _ ->
                val keys = found.keys + if (found.tags == 0 || withFolder.isChecked) found.folderKeys else emptyList()
                activity.load({ Extras.dao(activity).clearTags(keys) }) {
                    activity.toast(R.string.clear_tags_done)
                    callback()
                }
            }
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply { activity.setupDialogStuff(view, this, titleText = activity.getString(R.string.remove_tags)) }
    }
}
