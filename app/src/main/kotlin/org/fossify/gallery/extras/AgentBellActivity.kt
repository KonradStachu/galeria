package org.fossify.gallery.extras

import android.os.Bundle
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.extensions.beInvisibleIf
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R

/** What the agent has done. A tap opens the photos of that message. */
class AgentBellActivity : ExtrasListActivity() {
    private class Holder(val dot: View, val text: MyTextView, val time: MyTextView, view: View) : RecyclerView.ViewHolder(view)

    private var notes = emptyList<AgentNote>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.agent_bell)
        binding.extrasToolbar.menu.add(R.string.agent_bell_clear).setOnMenuItemClickListener {
            AgentNotes.clear(this)
            show(emptyList())
            true
        }
        binding.extrasPlaceholder.setText(R.string.agent_bell_empty)
        binding.extrasList.layoutManager = LinearLayoutManager(this)
        binding.extrasList.adapter = Adapter()
    }

    override fun onResume() {
        super.onResume()
        // new ones keep their dot for as long as this screen is open
        show(AgentNotes.all(this).map { note -> notes.firstOrNull { it.id == note.id } ?: note })
        AgentNotes.markSeen(this)
    }

    private fun show(list: List<AgentNote>) {
        notes = list
        binding.extrasList.adapter?.notifyDataSetChanged()
        binding.extrasPlaceholder.beVisibleIf(list.isEmpty())
        binding.extrasToolbar.menu.getItem(0).isVisible = list.isNotEmpty()
    }

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = notes.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val dp = resources.displayMetrics.density
            val margin = (16 * dp).toInt()
            val dot = View(parent.context).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(0xFFE53935.toInt())
                }
            }
            val text = MyTextView(parent.context).apply { textSize = 15f }
            val time = MyTextView(parent.context).apply { alpha = 0.6f }
            val words = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text)
                addView(time)
            }
            val view = LinearLayout(parent.context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(margin / 2, margin * 3 / 4, margin, margin * 3 / 4)
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                addView(dot, LinearLayout.LayoutParams((8 * dp).toInt(), (8 * dp).toInt()).apply { marginEnd = margin / 2 })
                addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            return Holder(dot, text, time, view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val note = notes[position]
            holder.dot.beInvisibleIf(note.isSeen)
            holder.text.setTextColor(getProperTextColor())
            holder.time.setTextColor(getProperTextColor())
            holder.text.text = note.text
            holder.time.text = DateUtils.getRelativeTimeSpanString(note.id, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            holder.itemView.setOnClickListener { note.screen(this@AgentBellActivity)?.let(::startActivity) }
        }
    }
}
