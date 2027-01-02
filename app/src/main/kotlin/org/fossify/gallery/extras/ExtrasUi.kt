package org.fossify.gallery.extras

import android.media.MediaMetadataRetriever
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.widget.ImageView
import com.bumptech.glide.Glide
import com.google.android.material.chip.Chip
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.getContrastColor
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.updateTextColors
import org.fossify.commons.extensions.viewBinding
import org.fossify.commons.helpers.NavigationIcon
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.gallery.R
import org.fossify.gallery.activities.SimpleActivity
import org.fossify.gallery.databinding.ActivityExtrasListBinding
import java.io.File

const val MANAGE_FOLDER = "manage_folder"
const val SELECT_FOLDER = "select_folder"
const val IS_START_FOLDER = "is_start_folder"
const val PICK_FROM_SUBFOLDER = 1101
const val SCOPE_FOLDER = "scope_folder"
const val MAX_STORY_PHOTOS = 300

/** Toolbar, header, list, placeholder and an optional button at the bottom. */
abstract class ExtrasListActivity : SimpleActivity() {
    protected val binding by viewBinding(ActivityExtrasListBinding::inflate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupEdgeToEdge(
            padTopSystem = listOf(binding.extrasAppbar),
            padBottomImeAndSystem = listOf(binding.extrasHolder)
        )
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(binding.extrasAppbar, NavigationIcon.Arrow, topBarColor = getProperBackgroundColor())
        updateTextColors(binding.extrasHolder)
        val primary = getProperPrimaryColor()
        binding.extrasButton.backgroundTintList = ColorStateList.valueOf(primary)
        binding.extrasButton.setTextColor(primary.getContrastColor())
    }
}

/** Runs off the main thread and hands the result back only when the screen is still open. */
fun <T> BaseSimpleActivity.load(work: () -> T, done: (T) -> Unit) {
    ensureBackgroundThread {
        try {
            val result = work()
            runOnUiThread {
                if (!isDestroyed && !isFinishing) done(result)
            }
        } catch (e: Exception) {
            showErrorToast(e)
        }
    }
}

fun ImageView.showPhoto(path: String?, size: Int = 0) {
    if (path == null) {
        Glide.with(context).clear(this)
        setImageDrawable(null)
        return
    }
    val request = Glide.with(context).load(File(path)).error(R.drawable.ic_vector_warning_colored)
    (if (size > 0) request.override(size) else request).into(this)
}

/** Fitted into [width] and [height]. Loaded like this ahead of time, see [preloadPhoto], it is there at once. */
fun ImageView.showPhoto(path: String, width: Int, height: Int) {
    photoRequest(context, path, width, height).error(R.drawable.ic_vector_warning_colored).into(this)
}

fun preloadPhoto(context: android.content.Context, path: String, width: Int, height: Int) {
    photoRequest(context, path, width, height).preload(width, height)
}

private fun photoRequest(context: android.content.Context, path: String, width: Int, height: Int) =
    Glide.with(context).load(File(path)).override(width, height).fitCenter()

enum class ChipLook { ON, OFF, EXCLUDED, AGENT, SOME, PARTIAL, WANTED, BANNED }

/** An official tag given by the agent waits in orange to be accepted, its own proposals only have an outline. */
fun lookOf(row: TagRow, main: Set<String>) = if (row.source != TAG_FROM_AGENT) ChipLook.ON else if (row.tag in main) ChipLook.SOME else ChipLook.AGENT

const val DARK_ORANGE = 0xFFA84B00.toInt()
const val BANNED_RED = 0xFF9B2226.toInt()
private const val LIGHT_ORANGE = 0xFFD9772B.toInt()

/** Own tags are filled, orange ones wait for a decision. With an orange outline they are only on some of the chosen photos. */
fun BaseSimpleActivity.makeChip(label: String, look: ChipLook): Chip {
    val primary = getProperPrimaryColor()
    val text = getProperTextColor()
    return Chip(this).apply {
        this.text = label
        isCheckable = false
        chipStrokeWidth = resources.displayMetrics.density
        val (fill, stroke, ink) = when (look) {
            ChipLook.ON -> Triple(primary, primary, primary.getContrastColor())
            ChipLook.OFF -> Triple(getProperBackgroundColor(), text.adjustAlpha(0.4f), text)
            ChipLook.EXCLUDED -> Triple(text.adjustAlpha(0.15f), text.adjustAlpha(0.15f), text)
            ChipLook.SOME -> Triple(DARK_ORANGE, DARK_ORANGE, 0xFFFFFFFF.toInt())
            ChipLook.WANTED -> Triple(GREEN, GREEN, 0xFFFFFFFF.toInt())
            ChipLook.BANNED -> Triple(BANNED_RED, BANNED_RED, 0xFFFFFFFF.toInt())
            ChipLook.PARTIAL -> Triple(getProperBackgroundColor(), LIGHT_ORANGE, text)
            ChipLook.AGENT -> Triple(getProperBackgroundColor(), primary, text)
        }
        chipBackgroundColor = ColorStateList.valueOf(fill)
        chipStrokeColor = ColorStateList.valueOf(stroke)
        setTextColor(ink)
    }
}

object ExtrasTransfer {
    fun export(activity: BaseSimpleActivity, uri: Uri) = activity.load({
        val json = Extras.exportJson(activity)
        activity.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.toByteArray()) }
    }) {
        activity.toast(R.string.extras_exported, android.widget.Toast.LENGTH_LONG)
    }

    fun import(activity: BaseSimpleActivity, uri: Uri) = activity.load({
        try {
            val text = activity.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
            Extras.importJson(activity, text).also { Extras.refresh(activity) }
        } catch (_: org.json.JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }) { result ->
        if (result == null) {
            activity.toast(R.string.extras_wrong_file, android.widget.Toast.LENGTH_LONG)
        } else {
            activity.toast(activity.getString(R.string.extras_imported, result.stories, result.tags, result.reactions), android.widget.Toast.LENGTH_LONG)
        }
    }
}

/** Height to width, the way the film is shown. */
fun filmRatio(path: String): Float {
    val film = MediaMetadataRetriever()
    return try {
        film.setDataSource(path)
        fun number(key: Int) = film.extractMetadata(key)?.toFloatOrNull() ?: 0f
        val (width, height) = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) to number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val isTurned = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).toInt() % 180 != 0
        if (width <= 0 || height <= 0) 1f else if (isTurned) width / height else height / width
    } catch (_: Exception) {
        1f
    } finally {
        film.release()
    }
}
