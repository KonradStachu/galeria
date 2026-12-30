package org.fossify.gallery.extras

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.dialogs.FilePickerDialog
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.formatSize
import org.fossify.commons.extensions.getCurrentFormattedDateTime
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.humanizePath
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.extensions.config
import java.io.File

/** Everything about copies of tags, stories and hearts: how fresh the last one is, when the next comes, and reading them back. */
class BackupActivity : ExtrasListActivity() {
    private val export = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> uri?.let { ExtrasTransfer.export(this, it) } }
    private val import = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::askToLoad) }

    private val margin by lazy { resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin) }
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    private val full = ViewGroup.LayoutParams.MATCH_PARENT
    private val ink by lazy { getProperTextColor() }

    private lateinit var icon: ImageView
    private lateinit var last: MyTextView
    private lateinit var make: MaterialButton
    private lateinit var weekly: MaterialSwitch
    private lateinit var next: MyTextView
    private lateinit var folder: MyTextView
    private lateinit var copiesTitle: MyTextView
    private lateinit var copies: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.extras_data)
        binding.extrasList.beGone()
        copiesTitle = title(R.string.backup_copies)
        copies = LinearLayout(this).apply {
            id = R.id.backup_copies
            orientation = LinearLayout.VERTICAL
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(margin, margin / 2, margin, margin)
            addView(stateCard())
            addView(settingsCard(), LinearLayout.LayoutParams(full, wrap).apply { topMargin = margin * 2 / 3 })
            addView(copiesTitle)
            addView(copies)
            addView(title(R.string.backup_other_file))
            addView(otherFile())
        }
        (binding.extrasList.parent as FrameLayout).addView(ScrollView(this).apply { addView(content) }, 0)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun text(size: Float, isBold: Boolean = false, isQuiet: Boolean = false) = MyTextView(this).apply {
        textSize = size
        setTextColor(ink)
        if (isBold) setTypeface(typeface, Typeface.BOLD)
        if (isQuiet) alpha = 0.7f
    }

    private fun title(name: Int) = text(14f, isQuiet = true).apply {
        setText(name)
        setPadding(0, margin * 5 / 4, 0, margin / 2)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = 16 * resources.displayMetrics.density
            setColor(ink.adjustAlpha(0.08f))
        }
    }

    private fun stateCard() = card().apply {
        setPadding(margin, margin, margin, margin)
        icon = ImageView(context).apply {
            id = R.id.backup_state_icon
            setPadding(margin / 2, margin / 2, margin / 2, margin / 2)
        }
        last = text(18f, isBold = true).apply { id = R.id.backup_last }
        make = MaterialButton(context).apply {
            id = R.id.backup_make
            setText(R.string.backup_now)
            isAllCaps = false
            textSize = 16f
            backgroundTintList = ColorStateList.valueOf(ink)
            setTextColor(getProperBackgroundColor())
            setOnClickListener { makeCopy() }
        }
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(icon, LinearLayout.LayoutParams(margin * 11 / 4, margin * 11 / 4).apply { marginEnd = margin * 3 / 4 })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(last)
                addView(text(14f, isQuiet = true).apply { setText(R.string.backup_what) })
            }, LinearLayout.LayoutParams(0, wrap, 1f))
        })
        addView(make, LinearLayout.LayoutParams(full, margin * 7 / 2).apply { topMargin = margin * 3 / 4 })
    }

    private fun row(name: Int, info: MyTextView, end: View) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = margin * 4
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, margin / 2, margin / 2, margin / 2)
            addView(text(16f).apply { setText(name) })
            addView(info)
        }, LinearLayout.LayoutParams(0, wrap, 1f))
        addView(end, LinearLayout.LayoutParams(wrap, wrap))
    }

    private fun link(name: Int) = text(15f, isBold = true).apply {
        setText(name)
        setTextColor(TagHistoryActivity.AGENT_COLOR)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = margin * 3
        setPadding(margin / 2, 0, 0, 0)
    }

    private fun settingsCard() = card().apply {
        setPadding(margin, 0, margin, 0)
        next = text(14f, isQuiet = true).apply { id = R.id.backup_next }
        folder = text(14f, isQuiet = true).apply { id = R.id.backup_folder }
        weekly = MaterialSwitch(context).apply {
            id = R.id.backup_weekly
            contentDescription = getString(R.string.backup_weekly)
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            trackTintList = ColorStateList(states, intArrayOf(ON_COLOR, ink.adjustAlpha(0.2f)))
            thumbTintList = ColorStateList(states, intArrayOf(0xFFFFFFFF.toInt(), ink.adjustAlpha(0.7f)))
            isChecked = config.tagBackup
            setOnCheckedChangeListener { _, isOn ->
                config.tagBackup = isOn
                refresh()
            }
        }
        addView(row(R.string.backup_weekly, next, weekly).apply { setOnClickListener { weekly.toggle() } })
        addView(View(context).apply { setBackgroundColor(ink.adjustAlpha(0.12f)) }, LinearLayout.LayoutParams(full, resources.displayMetrics.density.toInt().coerceAtLeast(1)))
        addView(row(R.string.backup_place, folder, link(R.string.backup_change)).apply {
            id = R.id.backup_change
            setOnClickListener { chooseFolder() }
        })
    }

    private fun otherFile() = LinearLayout(this).apply {
        fun button(buttonId: Int, name: Int, work: () -> Unit) = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = buttonId
            setText(name)
            isAllCaps = false
            setTextColor(ink)
            strokeColor = ColorStateList.valueOf(ink.adjustAlpha(0.45f))
            setOnClickListener { work() }
        }
        addView(button(R.id.backup_load_file, R.string.extras_import) { import.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }, LinearLayout.LayoutParams(0, margin * 7 / 2, 1f).apply { marginEnd = margin / 2 })
        addView(button(R.id.backup_save_as, R.string.backup_save_as) { export.launch("galeryon_${getCurrentFormattedDateTime()}.json") }, LinearLayout.LayoutParams(0, margin * 7 / 2, 1f))
    }

    private fun refresh() = load({ AutoBackup.copies(this) }) { files ->
        val state = AutoBackup.state(this)
        val (picture, color) = when (state) {
            AutoBackup.State.DONE -> org.fossify.commons.R.drawable.ic_check_vector to TagManagerActivity.ACCEPT_COLOR
            AutoBackup.State.FAILED -> org.fossify.commons.R.drawable.ic_cross_vector to TagManagerActivity.BAN_COLOR
            AutoBackup.State.NONE -> org.fossify.commons.R.drawable.ic_info_vector to TagHistoryActivity.AGENT_COLOR
        }
        icon.setImageResource(picture)
        icon.applyColorFilter(color)
        icon.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color.adjustAlpha(0.2f))
        }
        last.text = when (state) {
            AutoBackup.State.DONE -> getString(R.string.backup_last, momentOf(config.lastBackup))
            AutoBackup.State.FAILED -> if (config.lastBackup == 0L) getString(R.string.backup_never_failed) else getString(R.string.backup_last_failed, momentOf(config.lastBackup))
            AutoBackup.State.NONE -> getString(R.string.backup_never)
        }
        next.text = when {
            !config.tagBackup -> getString(R.string.backup_off)
            AutoBackup.nextTime(this) <= System.currentTimeMillis() -> getString(R.string.backup_next_open)
            else -> getString(R.string.backup_next, dayName(AutoBackup.nextTime(this)))
        }
        folder.text = humanizePath(AutoBackup.folder(this).path)
        copiesTitle.beVisibleIf(files.isNotEmpty())
        copies.removeAllViews()
        files.forEach { (file, day) -> copies.addView(copyRow(file, day)) }
    }

    private fun copyRow(file: File, day: Long) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = margin * 7 / 2
        addView(text(16f).apply { text = dayName(day) }, LinearLayout.LayoutParams(0, wrap, 1f))
        addView(text(14f, isQuiet = true).apply { text = file.length().formatSize() })
        addView(link(R.string.backup_load).apply { setOnClickListener { askToLoad(Uri.fromFile(file), dayName(day)) } }, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = margin / 2 })
    }

    private fun dayName(time: Long): String = DateUtils.formatDateTime(this, time, DateUtils.FORMAT_SHOW_DATE)

    private fun momentOf(time: Long): String {
        val today = dayOf(System.currentTimeMillis())
        val day = when (dayOf(time)) {
            today -> getString(R.string.history_today).lowercase()
            dayOf(today - 1) -> getString(R.string.history_yesterday).lowercase()
            else -> dayName(time)
        }
        return "$day, ${DateUtils.formatDateTime(this, time, DateUtils.FORMAT_SHOW_TIME)}"
    }

    private fun makeCopy() {
        make.isEnabled = false
        load({
            try {
                AutoBackup.write(this)?.let { getString(R.string.backup_done, humanizePath(it.path)) } ?: getString(R.string.backup_nothing)
            } catch (_: Exception) {
                getString(R.string.backup_failed, humanizePath(AutoBackup.folder(this).path))
            }
        }) { message ->
            make.isEnabled = true
            toast(message, android.widget.Toast.LENGTH_LONG)
            refresh()
        }
    }

    private fun chooseFolder() {
        val start = AutoBackup.folder(this).takeIf { it.isDirectory }?.path ?: Environment.getExternalStorageDirectory().path
        FilePickerDialog(this, start, false, false, true, true) {
            config.backupFolder = it
            // the first one in the new place right away
            makeCopy()
        }
    }

    private fun askToLoad(uri: Uri) = askToLoad(uri, null)

    private fun askToLoad(uri: Uri, day: String?) {
        val question = if (day == null) getString(R.string.backup_load_file_question) else getString(R.string.backup_load_question, day)
        ConfirmationDialog(this, question, positive = R.string.backup_load, negative = org.fossify.commons.R.string.cancel) { ExtrasTransfer.import(this, uri) }
    }

    private companion object {
        const val ON_COLOR = 0xFF43A047.toInt()
    }
}
