package org.fossify.gallery.extras

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.progressindicator.LinearProgressIndicator
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R

fun describe(context: Context, state: Agent.State): String = when (state.phase) {
    Agent.Phase.IDLE -> ""
    Agent.Phase.LOOKING -> when {
        state.total == 0 -> context.getString(R.string.agent_preparing)
        state.secondsLeft < 0 -> context.getString(R.string.agent_looking, state.done, state.total)
        else -> context.getString(R.string.agent_looking_left, state.done, state.total, state.secondsLeft / 3600, state.secondsLeft / 60 % 60)
    }
    Agent.Phase.TAGGING -> context.getString(R.string.agent_tagging)
    Agent.Phase.DONE -> state.report?.let { context.getString(R.string.agent_done, it.tags, it.photos) }.orEmpty()
    Agent.Phase.FAILED -> context.getString(R.string.agent_failed, state.error)
}

/** Runs the agent and shows what it has done. */
class AgentNotesActivity : ExtrasListActivity() {
    private val timer = Handler(Looper.getMainLooper())
    private lateinit var status: MyTextView
    private lateinit var details: MyTextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var undo: MaterialButton
    private lateinit var review: MaterialButton
    private lateinit var chips: ChipGroup
    private var shownReport: Agent.Report? = null
    private var lastPhase: Agent.Phase? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.agent)
        binding.extrasList.beGone()
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        status = MyTextView(this).apply {
            id = R.id.agent_status
            textSize = 18f
        }
        progress = LinearProgressIndicator(this).apply { beGone() }
        details = MyTextView(this).apply {
            id = R.id.agent_details
            alpha = 0.8f
        }
        undo = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = R.id.agent_undo
            setText(R.string.agent_undo)
            setTextColor(getProperTextColor())
            setOnClickListener {
                ConfirmationDialog(this@AgentNotesActivity, getString(R.string.agent_undo_question)) {
                    load({ Agent.undo(this@AgentNotesActivity) }) {
                        toast(R.string.agent_undone)
                        lastPhase = null
                        refresh()
                    }
                }
            }
        }
        review = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setTextColor(getProperTextColor())
            setText(R.string.agent_review)
            setOnClickListener { startActivity(android.content.Intent(this@AgentNotesActivity, AgentReviewActivity::class.java)) }
        }
        chips = ChipGroup(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(margin, margin, margin, margin)
            listOf(status, progress, details, chips, review, undo).forEach {
                addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = margin })
            }
        }
        (binding.extrasList.parent as FrameLayout).addView(ScrollView(this).apply { addView(content) }, 0)
        binding.extrasButton.beVisible()
        binding.extrasButton.setOnClickListener {
            if (Agent.state.isBusy) {
                Agent.stop()
                binding.extrasButton.isEnabled = false
            } else {
                // works without the permission too, only the progress stays out of the notifications
                handleNotificationPermission {
                    Agent.start(applicationContext)
                    refresh()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        lastPhase = null
        tick()
    }

    override fun onPause() {
        super.onPause()
        timer.removeCallbacksAndMessages(null)
    }

    private fun tick() {
        refresh()
        timer.postDelayed(::tick, 500)
    }

    private fun refresh() {
        val state = Agent.state
        progress.beVisibleIf(state.isBusy)
        if (state.isBusy) {
            val isUnknown = state.total == 0 || state.phase == Agent.Phase.TAGGING
            if (progress.isIndeterminate != isUnknown) {
                // the view refuses to switch while it is shown
                progress.beGone()
                progress.isIndeterminate = isUnknown
                progress.beVisible()
            }
            progress.max = state.total.coerceAtLeast(1)
            if (!isUnknown) progress.progress = state.done
        }
        status.text = describe(this, state).ifEmpty { getString(R.string.agent_ready) }
        if (state.phase == lastPhase) return
        lastPhase = state.phase
        binding.extrasButton.isEnabled = state.phase != Agent.Phase.TAGGING
        binding.extrasButton.setText(if (state.isBusy) R.string.agent_stop else R.string.agent_start)
        showDetails(state)
    }

    private fun showDetails(state: Agent.State) {
        chips.removeAllViews()
        undo.beGone()
        review.beGone()
        details.setTextColor(getProperTextColor())
        val report = state.report
        details.text = when {
            state.isBusy -> getString(R.string.agent_busy_hint)
            report == null -> getString(R.string.agent_intro)
            else -> listOfNotNull(
                report.learned.takeIf { it.isNotEmpty() }?.let { getString(R.string.agent_learned, it.joinToString(", ")) },
                report.waiting.takeIf { it.isNotEmpty() }?.let { list ->
                    getString(R.string.agent_waiting, TagRule.MIN_EXAMPLES, list.take(15).joinToString(", ") { "${it.tag} (${it.cnt})" })
                },
                getString(R.string.agent_result_hint)
            ).joinToString("\n\n")
        }
        if (state.isBusy) return
        load({
            val dao = Extras.dao(this)
            Triple(dao.agentBefore().isNotEmpty(), Agent.lastTagged(this).isNotEmpty(), dao.mainTags().toSet())
        }) { (canUndo, canReview, main) ->
            if (Agent.state.isBusy) return@load
            undo.beVisibleIf(canUndo)
            review.beVisibleIf(canReview)
            chips.removeAllViews()
            report?.top?.take(60)?.forEach { row ->
                chips.addView(makeChip("${row.tag}  ${row.cnt}", if (row.tag in main) ChipLook.OFF else ChipLook.AGENT).apply {
                    setOnClickListener { TagsActivity.start(this@AgentNotesActivity, tag = row.tag) }
                })
            }
        }
    }
}
