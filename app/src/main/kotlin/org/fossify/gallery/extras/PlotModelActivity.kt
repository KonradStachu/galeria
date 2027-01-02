package org.fossify.gallery.extras

import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.net.toUri
import com.google.android.material.button.MaterialButton
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import java.io.File

/**
 * How to get the model for comics. The gallery has no access to the internet, so a browser downloads the two files and here they are
 * found, and checked once whether they are the right ones.
 */
class PlotModelActivity : ExtrasListActivity() {
    private class Row(val part: PlotModel.Part, val state: MyTextView, val download: MaterialButton)

    private enum class Found { NO, CHECKING, WRONG, YES }

    private lateinit var rows: List<Row>
    private val found = HashMap<PlotModel.Part, Found>()

    // leaving for the browser and coming back must not start a second check
    private var isChecking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.agent_comics)
        binding.extrasList.beGone()
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        fun line(size: Float = 16f) = MyTextView(this).apply {
            textSize = size
            setTextColor(getProperTextColor())
            setPadding(margin, margin / 2, margin, 0)
        }
        binding.extrasHeader.addView(line().apply { setText(R.string.comics_model_help) })
        val memory = android.app.ActivityManager.MemoryInfo().also { getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }
        if (memory.totalMem < PlotModel.LEAST_MEMORY) binding.extrasHeader.addView(line().apply { setText(R.string.comics_little_memory) })
        rows = PlotModel.parts.mapIndexed { i, part ->
            val title = line(18f).apply { text = getString(R.string.comics_file, i + 1, android.text.format.Formatter.formatShortFileSize(this@PlotModelActivity, part.size)) }
            val state = line().apply { id = if (i == 0) R.id.comics_file_1 else R.id.comics_file_2 }
            val download = MaterialButton(this).apply {
                id = if (i == 0) R.id.comics_download_1 else R.id.comics_download_2
                setText(R.string.comics_download)
                setOnClickListener { download(part) }
            }
            binding.extrasHeader.addView(title)
            binding.extrasHeader.addView(state)
            binding.extrasHeader.addView(download, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(margin, margin / 2, margin, margin / 2) })
            Row(part, state, download)
        }
        binding.extrasHeader.beVisible()
        binding.extrasButton.setOnClickListener {
            if (rows.all { found[it.part] == Found.YES }) {
                AgentPickActivity.start(this, Agent.Job.COMICS)
                finish()
            } else {
                look()
            }
        }
        binding.extrasButton.beVisible()
        show()
    }

    override fun onResume() {
        super.onResume()
        look()
    }

    private fun download(part: PlotModel.Part) = try {
        startActivity(Intent(Intent.ACTION_VIEW, part.address.toUri()))
    } catch (_: android.content.ActivityNotFoundException) {
        toast(org.fossify.commons.R.string.no_app_found)
    }

    private fun look() {
        if (isChecking) return
        isChecking = true
        load({ rows.associate { it.part to PlotModel.find(this, it.part)?.let { file -> file to PlotModel.isChecked(this, it.part, file) } } }) { files ->
            files.forEach { (part, file) -> found[part] = if (file == null) Found.NO else if (file.second) Found.YES else Found.CHECKING }
            show()
            check(files.filterValues { it != null && !it.second }.mapValues { it.value!!.first }.toList())
        }
    }

    /** One after another, since each has to be read whole. */
    private fun check(left: List<Pair<PlotModel.Part, File>>) {
        val (part, file) = left.firstOrNull() ?: return run { isChecking = false }
        load({ PlotModel.check(this, part, file) }) {
            found[part] = if (it) Found.YES else Found.WRONG
            show()
            check(left.drop(1))
        }
    }

    private fun show() {
        rows.forEach { row ->
            val state = found[row.part]
            row.state.setText(
                when (state) {
                    Found.YES -> R.string.comics_file_ready
                    Found.CHECKING -> R.string.comics_file_checking
                    Found.WRONG -> R.string.comics_file_wrong
                    else -> R.string.comics_file_missing
                }
            )
            row.state.setTextColor(if (state == Found.YES) TagManagerActivity.ACCEPT_COLOR else if (state == Found.WRONG) TagManagerActivity.BAN_COLOR else getProperTextColor())
            row.download.beVisibleIf(state == null || state == Found.NO || state == Found.WRONG)
        }
        binding.extrasButton.setText(if (rows.all { found[it.part] == Found.YES }) R.string.comics_choose else R.string.comics_look_again)
    }
}
