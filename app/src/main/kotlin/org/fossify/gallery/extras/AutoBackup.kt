package org.fossify.gallery.extras

import android.content.Context
import android.os.Environment
import android.text.format.DateUtils
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.dialogs.FilePickerDialog
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.humanizePath
import org.fossify.commons.extensions.toast
import org.fossify.gallery.R
import org.fossify.gallery.extensions.config
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Once a week, when the gallery is opened, everything the owner has decided goes to a file: the same one that can be exported by
 * hand and read on another phone. It lies in a normal folder, so it stays when the app is gone.
 */
object AutoBackup {
    private const val EVERY = 7 * DateUtils.DAY_IN_MILLIS
    private const val KEPT = 5
    private val name = Regex("galeryon_kopia_\\d{4}-\\d{2}-\\d{2}\\.json")

    fun folder(context: Context) = File(context.config.backupFolder.ifEmpty { File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Galeryon").path })

    /** False only when it was time for a copy and it could not be written. */
    fun runIfDue(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        val config = context.config
        // the clock may have been set back
        if (!config.tagBackup || now - config.lastBackup in 0 until EVERY || now - config.lastBackupTry in 0 until DateUtils.DAY_IN_MILLIS) return true
        config.lastBackupTry = now
        return try {
            write(context, now)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Null when there is nothing to save yet. An empty copy must never push out a good one. */
    fun write(context: Context, now: Long = System.currentTimeMillis()): File? {
        val dao = Extras.dao(context)
        if (dao.allTags().none { it.source == TAG_FROM_USER } && dao.recipes().isEmpty() && dao.allStories().isEmpty()) return null
        val folder = folder(context)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException(folder.path)
        val file = File(folder, "galeryon_kopia_${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))}.json")
        // whole or not at all
        val part = File(folder, file.name + ".tmp")
        try {
            part.writeText(ExtrasDatabase.get(context).runInTransaction(java.util.concurrent.Callable { Extras.exportJson(context) }))
            if (!part.renameTo(file)) throw IOException(file.path)
        } finally {
            part.delete()
        }
        context.config.lastBackup = now
        folder.listFiles().orEmpty().filter { name.matches(it.name) }.sortedByDescending { it.name }.drop(KEPT).forEach { it.delete() }
        return file
    }

    fun stateOf(context: Context): String {
        val config = context.config
        if (!config.tagBackup) return context.getString(R.string.backup_off)
        if (config.lastBackup == 0L) return context.getString(R.string.backup_never)
        return context.getString(R.string.backup_last, DateUtils.formatDateTime(context, config.lastBackup, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH))
    }

    fun showOptions(activity: BaseSimpleActivity) {
        val config = activity.config
        val items = arrayOf(
            activity.getString(R.string.backup_now),
            activity.getString(R.string.backup_folder, activity.humanizePath(folder(activity).path)),
            activity.getString(if (config.tagBackup) R.string.backup_turn_off else R.string.backup_turn_on)
        )
        activity.getAlertDialogBuilder()
            .setTitle(stateOf(activity))
            .setItems(items) { _, which ->
                when (which) {
                    0 -> activity.load({ write(activity) }) {
                        activity.toast(if (it == null) activity.getString(R.string.backup_nothing) else activity.getString(R.string.backup_done, activity.humanizePath(it.path)), android.widget.Toast.LENGTH_LONG)
                    }

                    1 -> FilePickerDialog(activity, folder(activity).takeIf { it.isDirectory }?.path ?: Environment.getExternalStorageDirectory().path, false, false, true, true) {
                        config.backupFolder = it
                        // the first one in the new place right away
                        activity.load({ write(activity) }) { file -> if (file != null) activity.toast(activity.getString(R.string.backup_done, activity.humanizePath(file.path)), android.widget.Toast.LENGTH_LONG) }
                    }

                    2 -> {
                        config.tagBackup = !config.tagBackup
                        activity.toast(stateOf(activity))
                    }
                }
            }
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .show()
    }
}
