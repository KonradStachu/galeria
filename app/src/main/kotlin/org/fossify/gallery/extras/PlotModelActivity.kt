package org.fossify.gallery.extras

import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.net.toUri
import com.google.android.material.button.MaterialButton
import org.fossify.commons.dialogs.ConfirmationDialog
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
    private class Row(val title: MyTextView, val state: MyTextView, val download: MaterialButton)

    private enum class Found { NO, CHECKING, WRONG, YES }

    private lateinit var rows: List<Row>
    private lateinit var kinds: LinearLayout
    private lateinit var about: MyTextView
    private lateinit var littleMemory: MyTextView
    private var kind = PlotModel.Kind.LARGE
    private val parts get() = kind.parts
    private val isReady get() = parts.all { found[it] == Found.YES }
    private val found = HashMap<PlotModel.Part, Found>()

    // leaving for the browser and coming back must not start a second check
    private var isChecking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.comics_which_model)
        binding.extrasToolbar.menu.add(0, R.id.comics_reset, 100, R.string.comics_reset).setOnMenuItemClickListener {
            if (Agent.state.isBusy) toast(R.string.agent_is_busy) else ConfirmationDialog(this, getString(R.string.comics_reset_question), positive = R.string.comics_reset_yes) {
                load({ PlotModel.reset(this) }) { toast(R.string.comics_reset_done, android.widget.Toast.LENGTH_LONG) }
            }
            true
        }
        binding.extrasList.beGone()
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        fun line(size: Float = 16f) = MyTextView(this).apply {
            textSize = size
            setTextColor(getProperTextColor())
            setPadding(margin, margin / 2, margin, 0)
        }
        binding.extrasHeader.addView(line().apply { setText(R.string.comics_model_help) })
        kinds = LinearLayout(this).apply { id = R.id.comics_kinds }
        binding.extrasHeader.addView(kinds, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(margin, margin, margin, 0) })
        about = line().also(binding.extrasHeader::addView)
        littleMemory = line().apply { setText(R.string.comics_little_memory) }.also(binding.extrasHeader::addView)
        rows = listOf(0, 1).map { i ->
            val title = line(18f)
            val state = line().apply { id = if (i == 0) R.id.comics_file_1 else R.id.comics_file_2 }
            val download = MaterialButton(this).apply {
                id = if (i == 0) R.id.comics_download_1 else R.id.comics_download_2
                setText(R.string.comics_download)
                setOnClickListener { download(parts[i]) }
            }
            binding.extrasHeader.addView(title)
            binding.extrasHeader.addView(state)
            binding.extrasHeader.addView(download, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(margin, margin / 2, margin, margin / 2) })
            Row(title, state, download)
        }
        binding.extrasHeader.beVisible()
        binding.extrasButton.setOnClickListener {
            if (isReady) {
                PlotModel.choose(this, kind)
                AgentPickActivity.start(this, Agent.Job.COMICS)
                finish()
            } else {
                look()
            }
        }
        binding.extrasButton.beVisible()
        load({ PlotModel.kind(this) }) {
            kind = it
            show()
        }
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
        // of both, one may have been downloaded already
        load({ PlotModel.Kind.entries.flatMap { it.parts }.associateWith { part -> PlotModel.find(this, part)?.let { file -> file to PlotModel.isChecked(this, part, file) } } }) { files ->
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
        fillSegments(kinds, PlotModel.Kind.entries.map { one ->
            Segment(getString(one.title), one == kind, TagKind.COMIC.color(this)) {
                kind = one
                if (isReady) PlotModel.choose(this, one)
                show()
            }
        })
        about.setText(if (kind == PlotModel.Kind.SMALL) R.string.comics_small_about else R.string.comics_large_about)
        val memory = android.app.ActivityManager.MemoryInfo().also { getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }
        littleMemory.beVisibleIf(memory.totalMem < kind.leastMemory)
        rows.forEachIndexed { i, row ->
            val state = found[parts[i]]
            row.title.text = getString(R.string.comics_file, i + 1, android.text.format.Formatter.formatShortFileSize(this, parts[i].size))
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
        binding.extrasButton.setText(if (isReady) R.string.comics_choose else R.string.comics_look_again)
    }
}
