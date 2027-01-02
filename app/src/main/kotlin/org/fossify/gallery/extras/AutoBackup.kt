package org.fossify.gallery.extras

import android.content.Context
import android.os.Environment
import android.text.format.DateUtils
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
    private const val OLD = 31 * DateUtils.DAY_IN_MILLIS
    private val name = Regex("galeryon_kopia_\\d{4}-\\d{2}-\\d{2}\\.json")

    fun folder(context: Context) = File(context.config.backupFolder.ifEmpty { File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Galeryon").path })

    /** False only when it was time for a copy and it could not be written. */
    fun runIfDue(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        val config = context.config
        // also between copies, and when they are turned off
        if (config.lastBackup != 0L) dropOld(context, now)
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
        context.config.backupFailed = false
        if (dao.allTags().none { it.source == TAG_FROM_USER } && dao.recipes().isEmpty() && dao.allStories().isEmpty()) return null
        // until the file is there
        context.config.backupFailed = true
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
        context.config.backupFailed = false
        dropOld(context, now)
        return file
    }

    /** The newest copy stays however old it is, or after a long break there would be none at all. */
    fun dropOld(context: Context, now: Long = System.currentTimeMillis()) =
        copies(context).drop(1).filterIndexed { i, (_, day) -> i >= KEPT - 1 || now - day > OLD }.forEach { (file, _) -> file.delete() }

    enum class State { NONE, DONE, FAILED }

    fun state(context: Context): State {
        val config = context.config
        return if (config.backupFailed) State.FAILED else if (config.lastBackup == 0L) State.NONE else State.DONE
    }

    fun nextTime(context: Context) = context.config.lastBackup + EVERY

    /** Copies in the chosen folder with their days, the newest first. */
    fun copies(context: Context): List<Pair<File, Long>> = folder(context).listFiles().orEmpty().filter { name.matches(it.name) }.sortedByDescending { it.name }
        .mapNotNull { file -> SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(file.name.removePrefix("galeryon_kopia_").removeSuffix(".json"))?.let { file to it.time } }
}
