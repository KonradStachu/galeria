package org.fossify.gallery.extras

import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import com.google.android.material.button.MaterialButton
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.handleDeletePasswordProtection
import org.fossify.commons.extensions.recycleBinPath
import org.fossify.commons.extensions.toast
import org.fossify.commons.models.FileDirItem
import org.fossify.gallery.R
import org.fossify.gallery.activities.SimpleActivity
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.handleMediaManagementPrompt
import java.io.File

/** Asks, and deletes [paths] or moves them to the bin. They are also gone from stories, unless the same photo is somewhere else. */
fun SimpleActivity.deletePhotos(paths: List<String>, before: () -> Unit = {}, done: () -> Unit) {
    val toBin = config.useRecycleBin
    val question = resources.getQuantityString(if (toBin) R.plurals.photos_delete_bin else R.plurals.photos_delete_forever, paths.size, paths.size)
    ConfirmationDialog(this, question, positive = org.fossify.commons.R.string.delete) {
        handleDeletePasswordProtection {
            handleMediaManagementPrompt {
                before()
                load({
                    val keys = Extras.index(this, paths)
                    keys to paths.map(::File).filter { it.exists() }.map { FileDirItem(it.path, it.name, false, 0, it.length(), it.lastModified()) }
                }) { (keys, items) ->
                    removePhotos(ArrayList(items), toBin) {
                        load({ forgetInStories(keys.filterKeys { path -> !File(path).exists() }.values.toSet()) }) {
                            val left = paths.count { File(it).exists() }
                            if (left == 0) toast(R.string.photos_deleted)
                            done()
                        }
                    }
                }
            }
        }
    }
}

/** Of photos deleted just now. The same content can still be in another file, then a story shows that one. */
fun BaseSimpleActivity.forgetInStories(keys: Set<String>) {
    Extras.forgetSeen()
    if (keys.isEmpty()) return
    val dao = Extras.dao(this)
    val elsewhere = dao.allKeys().filter { it.ckey in keys && !it.path.startsWith(recycleBinPath) && File(it.path).exists() }.mapTo(HashSet()) { it.ckey }
    dao.forgetInStories((keys - elsewhere).toList())
}

/** Photos marked by holding them, to be deleted together. Once one is marked, a tap is enough for the others. */
class PhotoMarks(private val activity: SimpleActivity, holder: LinearLayout, private val deleted: () -> Unit) {
    private val marked = LinkedHashSet<String>()
    private val views = HashMap<ImageView, Pair<String, Drawable?>>()
    private val button = MaterialButton(activity).apply {
        id = R.id.photos_delete
        backgroundTintList = ColorStateList.valueOf(BANNED_RED)
        setTextColor(0xFFFFFFFF.toInt())
        beGone()
        setOnClickListener {
            activity.deletePhotos(marked.toList()) {
                marked.clear()
                show()
                deleted()
            }
        }
    }

    init {
        val margin = activity.resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        holder.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(margin, 0, margin, margin / 2) })
    }

    /** The [image] shows [path] now, with [usual] over it while it is not marked. */
    fun follow(image: ImageView, path: String, usual: Drawable? = null, tap: () -> Unit) {
        views[image] = path to usual
        image.setOnClickListener { if (marked.isEmpty()) tap() else toggle(path) }
        image.setOnLongClickListener {
            toggle(path)
            true
        }
        draw(image)
    }

    fun drop(image: ImageView) {
        views.remove(image)
    }

    /** Those of a story that is no longer there must not be deleted unseen. */
    fun keepOnly(paths: Set<String>) {
        if (marked.retainAll(paths)) show()
    }

    private fun toggle(path: String) {
        if (!marked.remove(path)) marked.add(path)
        show()
    }

    private fun show() {
        views.keys.forEach(::draw)
        button.beVisibleIf(marked.isNotEmpty())
        button.text = activity.resources.getQuantityString(R.plurals.photos_delete, marked.size, marked.size)
    }

    private fun draw(image: ImageView) {
        val (path, usual) = views[image] ?: return
        val isMarked = path in marked
        image.isSelected = isMarked
        image.foreground = if (!isMarked) usual else GradientDrawable().apply {
            setColor(0x99C62828.toInt())
            setStroke((3 * image.resources.displayMetrics.density).toInt(), 0xFFFF5252.toInt())
        }
    }
}
