package org.fossify.gallery.extras

import android.content.Context
import android.media.MediaScannerConnection
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.dialogs.FilePickerDialog
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.getParentPath
import org.fossify.commons.extensions.handleLockedFolderOpening
import org.fossify.commons.extensions.internalStoragePath
import org.fossify.commons.extensions.toast
import org.fossify.commons.models.RadioItem
import org.fossify.gallery.R
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.directoryDB
import org.fossify.gallery.extensions.updateDBMediaPath
import org.fossify.gallery.extras.FolderTree.isInside
import org.fossify.gallery.helpers.MediaFetcher
import java.io.File

/** A comic is moved with its folder: its pages alone would mix with those of another one. */
object ComicMove {
    /** Where [comics] can go: other folders of comics, never into themselves or where they all are already. */
    fun places(context: Context, comics: List<String>): List<String> =
        Folders.comicSets(context, MediaFetcher(context).getFoldersToScan()).filter { place -> canGo(comics, place) }

    fun canGo(comics: List<String>, place: String) = comics.none { place.isInside(it) } && comics.any { !it.getParentPath().equals(place, true) }

    /** Returns how many got there. Nothing is written over, and what could not be moved whole stays where it was. */
    fun run(context: Context, comics: List<String>, place: String, isCopy: Boolean): Int {
        val types = Folders.types(context)
        return comics.filter { isCopy || !it.getParentPath().equals(place, true) }.count { path ->
            val kind = Folders.kindOf(path, types)
            val order = ComicOrder.of(context, path)
            val from = File(path)
            val files = from.walkTopDown().filter { it.isFile }.map { it.path }.toList()
            val to = move(from, File(place), isCopy) ?: return@count false
            if (isCopy) {
                ComicOrder.set(context, to.path, order)
                scan(context, files.map { to.path + it.drop(path.length) })
            } else {
                follow(context, path, to.path, files)
            }
            // it was a comic only because of the folder it was in
            if (Folders.kindOf(to.path, Folders.types(context)) != kind) Folders.setType(context, to.path, kind)
            true
        }.also { Extras.forgetSeen() }
    }

    /** [name] can be taken, then it gets a number. Returns the new path, null when nothing has changed. */
    fun rename(context: Context, path: String, name: String): String? {
        val from = File(path)
        if (!from.isDirectory || from.name == name) return null
        val files = from.walkTopDown().filter { it.isFile }.map { it.path }.toList()
        var to = File(from.parentFile, name)
        var number = 2
        while (to.exists() && !to.path.equals(path, true)) to = File(from.parentFile, "$name ${number++}")
        if (!from.renameTo(to)) return null
        follow(context, path, to.path, files)
        Extras.forgetSeen()
        return to.path
    }

    /** Everything remembered about a folder goes with it. [files] are its old ones. */
    private fun follow(context: Context, old: String, new: String, files: List<String>) {
        val moved = files.map { new + it.drop(old.length) }
        files.zip(moved).forEach { (from, to) -> context.updateDBMediaPath(from, to) }
        Folders.renamed(context, old, new)
        (files.map { it.getParentPath() } + old).distinct().forEach { context.directoryDB.deleteDirPath(it) }
        files.forEach { Extras.dao(context).deleteKey(it) }
        scan(context, files + moved)
    }

    private fun scan(context: Context, files: List<String>) = MediaScannerConnection.scanFile(context.applicationContext, files.toTypedArray(), null, null)

    private fun move(from: File, place: File, isCopy: Boolean): File? {
        if (!from.isDirectory || (!place.isDirectory && !place.mkdirs())) return null
        var to = File(place, from.name)
        var number = 1
        while (to.exists()) to = File(place, "${from.name}_${number++}")
        if (!isCopy && from.renameTo(to)) return to
        // another storage, or a copy: the original goes only when all of it is there
        val isWhole = try {
            from.copyRecursively(to) && from.walkTopDown().filter { it.isFile }.all { file ->
                val copy = File(to, file.relativeTo(from).path)
                copy.setLastModified(file.lastModified())
                copy.length() == file.length()
            }
        } catch (_: Exception) {
            false
        }
        if (!isWhole) {
            to.deleteRecursively()
            return null
        }
        if (!isCopy) from.deleteRecursively()
        return to
    }
}

/** Asks for one of the folders of comics, or any other, and takes [comics] there whole. */
fun BaseSimpleActivity.moveComics(comics: List<String>, isCopy: Boolean, done: () -> Unit) = load({ ComicMove.places(this, comics) }) { places ->
    fun go(place: String) {
        if (!ComicMove.canGo(comics, place)) return toast(R.string.comic_move_same, android.widget.Toast.LENGTH_LONG)
        handleLockedFolderOpening(place) { isOpen ->
            if (isOpen) load({ ComicMove.run(this, comics, place, isCopy) }) { count ->
                val name = place.substringAfterLast('/')
                if (count < comics.size) toast(getString(R.string.comic_move_failed, count, comics.size), android.widget.Toast.LENGTH_LONG)
                else toast(getString(if (isCopy) R.string.comic_copied else R.string.comic_moved, count, name), android.widget.Toast.LENGTH_LONG)
                done()
            }
        }
    }
    val root = internalStoragePath
    val items = places.mapIndexed { i, place -> RadioItem(i, place.removePrefix("$root/")) } + RadioItem(places.size, getString(R.string.other_folder))
    RadioGroupDialog(this, ArrayList(items), -1, if (isCopy) R.string.comic_copy_where else R.string.comic_move_where) { chosen ->
        val place = places.getOrNull(chosen as Int)
        if (place != null) go(place)
        else FilePickerDialog(this, comics[0].getParentPath(), pickFile = false, showHidden = config.shouldShowHidden, showFAB = true, canAddShowHiddenButton = true) { go(it) }
    }
}
