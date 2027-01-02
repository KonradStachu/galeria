package org.fossify.gallery.extras

import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.toast
import org.fossify.gallery.R

/** What the agent has understood of a comic. Its tags are only as good as this. */
fun BaseSimpleActivity.showPlot(comic: String) = load({
    val key = Extras.index(this, listOf(comic))[comic]
    key to key?.let { Extras.dao(this).plotsOf(listOf(it)) }?.firstOrNull()?.text
}) { (key, text) ->
    if (key == null || text == null) return@load toast(R.string.comic_plot_none, android.widget.Toast.LENGTH_LONG)
    getAlertDialogBuilder().setTitle(R.string.comic_plot).setMessage(text)
        .setPositiveButton(org.fossify.commons.R.string.ok, null)
        .setNeutralButton(R.string.comic_plot_forget) { _, _ -> load({ Extras.dao(this).forgetPlot(key) }) { toast(R.string.comic_plot_forgotten, android.widget.Toast.LENGTH_LONG) } }
        .show()
}
