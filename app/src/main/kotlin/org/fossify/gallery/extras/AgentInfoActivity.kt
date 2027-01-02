package org.fossify.gallery.extras

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.ChipGroup
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.BuildConfig
import org.fossify.gallery.R
import java.text.NumberFormat
import kotlin.math.roundToInt

/** How often the agent is right, all in all and tag by tag. */
class AgentInfoActivity : ExtrasListActivity() {
    private class Holder(val tag: MyTextView, val info: MyTextView, val percent: MyTextView, view: View) : RecyclerView.ViewHolder(view)

    private var stats: AgentStats? = null
    private var rows = emptyList<TagSkill>()
    private var isBestFirst = false
    private lateinit var percent: MyTextView
    private lateinit var summary: MyTextView
    private lateinit var facts: MyTextView
    private lateinit var card: LinearLayout
    private lateinit var order: ChipGroup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.ai_info)
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        percent = MyTextView(this).apply {
            id = R.id.ai_percent
            textSize = 40f
            setTypeface(typeface, Typeface.BOLD)
        }
        summary = MyTextView(this).apply {
            id = R.id.ai_summary
            textSize = 15f
        }
        facts = MyTextView(this).apply {
            id = R.id.ai_facts
            textSize = 15f
            setLineSpacing(0f, 1.35f)
            setPadding(0, margin * 3 / 4, 0, 0)
        }
        card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(margin, margin * 3 / 4, margin, margin)
            addView(percent)
            addView(summary)
            addView(facts)
        }
        order = ChipGroup(this).apply {
            id = R.id.ai_order
            setPadding(margin, margin / 2, margin, 0)
        }
        binding.extrasHeader.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(margin, margin / 2, margin, 0) })
        binding.extrasHeader.addView(order)
        // which version it is, and whose work it is built on
        binding.extrasHolder.addView(MyTextView(this).apply {
            id = R.id.ai_version
            text = getString(R.string.ai_version, BuildConfig.VERSION_NAME)
            alpha = 0.6f
            gravity = Gravity.CENTER
            setPadding(margin, margin / 2, margin, margin / 2)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        binding.extrasPlaceholder.setText(R.string.ai_tags_none)
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = Adapter()
    }

    override fun onResume() {
        super.onResume()
        load({ AgentStats.of(this) }) {
            stats = it
            show()
        }
    }

    private fun show() {
        val now = stats ?: return
        val ink = getProperTextColor()
        val number = NumberFormat.getIntegerInstance()
        card.background = GradientDrawable().apply {
            cornerRadius = 16 * resources.displayMetrics.density
            setColor(ink.adjustAlpha(0.08f))
        }
        listOf(summary, facts).forEach { it.setTextColor(ink) }
        val isEnough = now.judged >= AgentStats.ENOUGH
        percent.beVisibleIf(isEnough)
        if (isEnough) {
            val value = 100 * now.right / now.judged
            percent.text = getString(R.string.ai_percent, value)
            percent.setTextColor(colorOf(value))
        }
        summary.text = if (isEnough) getString(R.string.ai_right, number.format(now.right), number.format(now.judged)) else getString(R.string.ai_too_few)
        facts.text = listOfNotNull(
            getString(R.string.ai_seen, number.format(now.seen)),
            getString(R.string.ai_learned, TagRule.MIN_EXAMPLES, number.format(now.learned)),
            getString(R.string.ai_waiting, number.format(now.waiting)),
            now.held.takeIf { it > 0 }?.let { getString(R.string.ai_held, Agent.leastPhotos, number.format(it)) },
            now.sure?.let { getString(R.string.ai_sure, (it * 100).roundToInt()) },
            Pace.saved(this)?.let { getString(R.string.ai_pace, it.ms / 1000f, it.lanes) }
        ).joinToString("\n")
        binding.extrasHeader.beVisible()

        order.beVisibleIf(now.skills.size > 1)
        order.removeAllViews()
        listOf(false to R.string.ai_worst, true to R.string.ai_best).forEach { (best, name) ->
            order.addView(makeChip(getString(name), if (best == isBestFirst) ChipLook.ON else ChipLook.OFF).apply {
                setOnClickListener {
                    isBestFirst = best
                    show()
                    binding.extrasList.scrollToPosition(0)
                }
            })
        }
        val sign = if (isBestFirst) -1 else 1
        rows = now.skills.sortedWith(compareBy<TagSkill> { sign * it.percent }.thenByDescending { it.judged }.thenBy { it.tag })
        binding.extrasList.adapter?.notifyDataSetChanged()
        binding.extrasPlaceholder.beVisibleIf(rows.isEmpty())
    }

    private fun colorOf(value: Int) = if (value >= 80) TagManagerActivity.ACCEPT_COLOR else if (value >= 50) TagHistoryActivity.AGENT_COLOR else TagManagerActivity.BAN_COLOR

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        private val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)

        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
            val tag = MyTextView(parent.context).apply { textSize = 16f }
            val info = MyTextView(parent.context).apply { alpha = 0.7f }
            val percent = MyTextView(parent.context).apply {
                textSize = 18f
                setTypeface(typeface, Typeface.BOLD)
            }
            val words = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                addView(tag)
                addView(info)
            }
            val view = LinearLayout(parent.context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = margin * 7 / 2
                setPadding(margin * 2, margin / 2, margin * 2, margin / 2)
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap)
                addView(words, LinearLayout.LayoutParams(0, wrap, 1f))
                addView(percent)
            }
            return Holder(tag, info, percent, view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = rows[position]
            holder.tag.text = row.tag
            holder.info.text = listOfNotNull(getString(R.string.ai_tag_right, row.right, row.judged), row.sure?.let { getString(R.string.ai_tag_sure, (it * 100).roundToInt()) }, row.refused.takeIf { it > 0 }?.let { getString(R.string.ai_tag_refused, it) }).joinToString(", ")
            holder.percent.text = getString(R.string.ai_percent, row.percent)
            listOf(holder.tag, holder.info).forEach { it.setTextColor(getProperTextColor()) }
            holder.percent.setTextColor(colorOf(row.percent))
            holder.itemView.setOnClickListener { TagHistoryActivity.start(this@AgentInfoActivity, row.tag) }
        }
    }
}
