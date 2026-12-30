package org.fossify.gallery.extras

import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.humanizePath
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.gallery.R

/** Small things done quietly when the gallery is opened, at most twice an hour. */
object Upkeep {
    private const val EVERY = 30 * 60_000L

    @Volatile
    var isOn = true
    private var last = 0L

    fun run(activity: BaseSimpleActivity) {
        val now = System.currentTimeMillis()
        if (!isOn || now - last in 0 until EVERY) return
        last = now
        val context = activity.applicationContext
        ensureBackgroundThread {
            if (!AutoBackup.runIfDue(context)) {
                activity.runOnUiThread { activity.toast(activity.getString(R.string.backup_failed, activity.humanizePath(AutoBackup.folder(context).path)), android.widget.Toast.LENGTH_LONG) }
            }
            try {
                NewPhotos.check(context)
            } catch (_: Exception) {
                // only the reminder is missing, it comes the next time
            }
        }
    }
}
