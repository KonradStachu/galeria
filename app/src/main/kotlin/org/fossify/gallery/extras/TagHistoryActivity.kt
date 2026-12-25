package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import android.view.ViewGroup
import androidx.core.text.bold
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R

/** When tags were added and taken off, on how many photos and by whom. Decisions of the owner can be opened and changed. */
class TagHistoryActivity : ExtrasListActivity() {
    private class Holder(val text: MyTextView) : RecyclerView.ViewHolder(text)

    private var rows = emptyList<TagChange>()
    private var changeable = emptySet<Long>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tag = intent.getStringExtra(TAG).orEmpty()
        binding.extrasToolbar.title = listOf(getString(R.string.tag_history), tag).filter { it.isNotEmpty() }.joinToString(": ")
        binding.extrasPlaceholder.setText(R.string.tag_history_empty)
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = object : RecyclerView.Adapter<Holder>() {
            override fun getItemCount() = rows.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
                val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
                return Holder(MyTextView(parent.context).apply {
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    setPadding(margin, margin / 2, margin, margin / 2)
                })
            }

            override fun onBindViewHolder(holder: Holder, position: Int) {
                holder.text.setTextColor(getProperTextColor())
                val row = rows[position]
                val isChangeable = row.id in changeable
                holder.text.text = buildSpannedString {
                    append(describe(row))
                    if (isChangeable) bold { color(StoryFrames.STORY_COLOR) { append("\n" + getString(R.string.tag_decision_change)) } }
                }
                holder.text.setOnClickListener(if (isChangeable) View.OnClickListener { TagPhotosActivity.startDecision(this@TagHistoryActivity, row) } else null)
                holder.text.isClickable = isChangeable
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // one of them may have just been changed
        load({ Extras.dao(this).let { it.tagLog(intent.getStringExtra(TAG).orEmpty()) to it.changeable().toSet() } }) { (log, open) ->
            rows = log
            changeable = open
            binding.extrasList.adapter?.notifyDataSetChanged()
            binding.extrasPlaceholder.beVisibleIf(log.isEmpty())
        }
    }

    private fun describe(row: TagChange): String {
        val time = DateUtils.formatDateTime(this, row.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL)
        val reason = getString(when (row.reason) {
            CHANGED_BY_AGENT -> R.string.tag_by_agent
            DELETED_EVERYWHERE -> R.string.tag_by_delete
            RENAMED -> R.string.tag_by_rename
            AGENT_UNDONE -> R.string.tag_by_undo
            CLEARED -> R.string.tag_by_clear
            ACCEPTED_BEFORE -> R.string.tag_by_earlier
            MARKED_BY_APP -> R.string.tag_by_app
            else -> R.string.tag_by_hand
        })
        val change = getString(if (row.reason == ACCEPTED || row.reason == ACCEPTED_BEFORE) R.string.tag_accepted_for else if (row.change > 0) R.string.tag_added_to else R.string.tag_taken_from, kotlin.math.abs(row.change))
        return "${row.tag}: $change\n" + if (row.reason == ACCEPTED_BEFORE) reason else "$time, $reason"
    }

    companion object {
        private const val TAG = "tag"

        fun start(context: Context, tag: String = "") = context.startActivity(Intent(context, TagHistoryActivity::class.java).putExtra(TAG, tag))
    }
}
