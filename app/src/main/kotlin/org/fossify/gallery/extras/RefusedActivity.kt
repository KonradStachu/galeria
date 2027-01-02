package org.fossify.gallery.extras

import org.fossify.commons.views.MyRecyclerView
import org.fossify.commons.models.RadioItem
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.dialogs.RadioGroupDialog
import androidx.appcompat.content.res.AppCompatResources
import android.view.MenuItem
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R

/**
 * Photos on which the owner has said no to one tag. A wrong no keeps the tag away for good and teaches the agent something untrue,
 * so here it can be taken back. Those that look most like the tag come first, since that is where the mistakes are.
 */
class RefusedActivity : ExtrasListActivity() {
    private class Item(val path: String, val cover: String, val key: String)

    private class Holder(val image: ImageView, val shade: View, val mark: ImageView, view: View) : RecyclerView.ViewHolder(view)

    private val tag by lazy { intent.getStringExtra(TAG)!! }
    private var items = emptyList<Item>()
    private val chosen = LinkedHashSet<String>()
    private val look by lazy { getSharedPreferences("tag_photos_look", MODE_PRIVATE) }
    private val grid get() = binding.extrasList.layoutManager as GridLayoutManager
    private lateinit var tiles: LiveTiles
    private lateinit var fits: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.title = tag
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        binding.extrasHeader.addView(MyTextView(this).apply {
            setText(R.string.refused_help)
            alpha = 0.7f
            setPadding(margin, 0, margin, margin / 2)
        })
        binding.extrasPlaceholder.setText(R.string.refused_none)
        binding.extrasToolbar.menu.add(0, R.id.tag_photo_size, 0, R.string.tag_photo_size).apply {
            icon = AppCompatResources.getDrawable(this@RefusedActivity, org.fossify.commons.R.drawable.ic_column_count_vector)!!.mutate().apply { setTint(getProperTextColor()) }
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            setOnMenuItemClickListener {
                val sizes = (1..MOST_COLUMNS).map { RadioItem(it, resources.getQuantityString(org.fossify.commons.R.plurals.column_counts, it, it)) }
                RadioGroupDialog(this@RefusedActivity, ArrayList(sizes), grid.spanCount) { setColumns(it as Int) }
                true
            }
        }
        binding.extrasList.layoutManager = GridLayoutManager(this, look.getInt(COLUMNS, 3))
        tiles = LiveTiles(this, binding.extrasList) { it as? FrameLayout }
        binding.extrasList.adapter = Adapter()
        binding.extrasList.setupZoomListener(object : MyRecyclerView.MyZoomListener {
            override fun zoomIn() = setColumns(grid.spanCount - 1)

            override fun zoomOut() = setColumns(grid.spanCount + 1)
        })
        fits = MaterialButton(this).apply {
            id = R.id.refused_fits
            backgroundTintList = ColorStateList.valueOf(DARK_GREEN)
            setTextColor(0xFFFFFFFF.toInt())
            minHeight = margin * 3
            beGone()
            setOnClickListener { decide(R.string.refused_fits_done) { keys -> Extras.dao(this@RefusedActivity).changeTags(keys, setOf(this@RefusedActivity.tag), emptySet()) } }
        }
        binding.extrasHolder.addView(fits, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(margin, 0, margin, margin / 2)
        })
        binding.extrasButton.setOnClickListener {
            decide(R.string.refused_forget_done) { keys ->
                Extras.dao(this).forgetRefusals(tag, keys)
                // the agent is free to think again, so no lesson may say that the tag is missing there
                AgentCancel.teachNothing(this, tag, keys)
            }
        }
        load({ read(this, tag).map { (path, cover, key) -> Item(path, cover, key) } }) {
            items = it
            showState()
            binding.extrasList.adapter?.notifyDataSetChanged()
            sort()
        }
    }

    /** Fewer columns make larger photos. The first photo on the screen stays there. */
    private fun setColumns(count: Int) {
        if (count !in 1..MOST_COLUMNS || count == grid.spanCount) return
        val at = grid.findFirstVisibleItemPosition()
        look.edit().putInt(COLUMNS, count).apply()
        grid.spanCount = count
        binding.extrasList.adapter?.notifyDataSetChanged()
        if (at > 0) grid.scrollToPositionWithOffset(at, 0)
    }

    /** Learning the tag takes a moment, so the photos are shown before that. */
    private fun sort() {
        if (items.size < 2) return
        load({ Agent.likeness(this, tag, items.mapTo(HashSet()) { it.key }) }) { sure ->
            // somebody already choosing would lose the place
            if (sure.isEmpty() || chosen.isNotEmpty() || binding.extrasList.canScrollVertically(-1)) return@load
            items = items.sortedByDescending { sure[it.key] ?: -Float.MAX_VALUE }
            binding.extrasList.adapter?.notifyDataSetChanged()
        }
    }

    private fun decide(done: Int, work: (List<String>) -> Unit) {
        val gone = items.filter { it.path in chosen }
        binding.extrasButton.isEnabled = false
        fits.isEnabled = false
        load({ work(gone.map { it.key }.distinct()) }) {
            items = items - gone.toSet()
            chosen.clear()
            binding.extrasButton.isEnabled = true
            fits.isEnabled = true
            binding.extrasList.adapter?.notifyDataSetChanged()
            showState()
            toast(getString(done, gone.size))
        }
    }

    private fun showState() {
        binding.extrasHeader.beVisibleIf(items.isNotEmpty())
        binding.extrasPlaceholder.beVisibleIf(items.isEmpty())
        binding.extrasButton.beVisibleIf(chosen.isNotEmpty())
        binding.extrasButton.text = getString(R.string.refused_forget, chosen.size)
        fits.beVisibleIf(chosen.isNotEmpty())
        fits.text = getString(R.string.refused_fits, chosen.size)
    }

    private fun toggle(path: String) {
        if (!chosen.remove(path)) chosen.add(path)
        binding.extrasList.adapter?.notifyItemChanged(items.indexOfFirst { it.path == path }, Unit)
        showState()
    }

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        private val dp = resources.displayMetrics.density

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val full = ViewGroup.LayoutParams.MATCH_PARENT
            val image = ImageView(parent.context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            val shade = View(parent.context).apply { setBackgroundColor(DARK_GREEN.adjustAlpha(0.55f)) }
            val mark = ImageView(parent.context).apply { setImageResource(org.fossify.commons.R.drawable.ic_check_vector) }
            val view = FrameLayout(parent.context).apply {
                val gap = (2 * dp).toInt()
                layoutParams = GridLayoutManager.LayoutParams(full, (128 * dp).toInt()).apply { setMargins(gap, gap, gap, gap) }
                addView(image, FrameLayout.LayoutParams(full, full))
                addView(shade, FrameLayout.LayoutParams(full, full))
                addView(mark, FrameLayout.LayoutParams((36 * dp).toInt(), (36 * dp).toInt(), Gravity.CENTER))
            }
            return Holder(image, shade, mark, view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            // the same shape as where tags are accepted
            val columns = grid.spanCount
            val width = resources.displayMetrics.widthPixels / columns
            holder.itemView.layoutParams.height = if (columns == 2) width * 8 / 5 else width * 4 / 3
            holder.image.scaleType = if (columns == 1) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            tiles.show(holder.image, item.cover, (width * 8 / 5).coerceIn(400, 1200))
            holder.itemView.contentDescription = item.path.getFilenameFromPath()
            holder.itemView.setOnClickListener { toggle(item.path) }
            holder.itemView.setOnLongClickListener {
                PeekDialog(this@RefusedActivity, items.map { it.path }, items.indexOf(item), { it in chosen }, ::toggle).show()
                true
            }
            showMark(holder, item)
        }

        override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
            // only the choice has changed, the photo would blink
            if (payloads.isEmpty()) super.onBindViewHolder(holder, position, payloads) else showMark(holder, items[position])
        }

        private fun showMark(holder: Holder, item: Item) {
            holder.shade.beVisibleIf(item.path in chosen)
            holder.mark.beVisibleIf(item.path in chosen)
        }

        override fun onViewRecycled(holder: Holder) = tiles.drop(holder.image)
    }

    companion object {
        private const val TAG = "tag"
        private const val COLUMNS = "refused_columns"
        private const val MOST_COLUMNS = 5
        private const val DARK_GREEN = 0xFF2E7D32.toInt()

        fun start(context: Context, tag: String) = context.startActivity(Intent(context, RefusedActivity::class.java).putExtra(TAG, tag))

        /** Path, cover and key of each photo and comic on this phone where [tag] was refused. Copies of a photo count as one. */
        private fun read(context: Context, tag: String): List<Triple<String, String, String>> {
            val refused = Extras.dao(context).refusedOn(tag).toHashSet()
            if (refused.isEmpty()) return emptyList()
            val tagged = Extras.tagged(context)
            val comics = tagged.comics.associate { it.path to it.pages.first().path }
            val paths = tagged.paths
            val index = tagged.keys
            return paths.filter { index[it] in refused }.distinctBy(index::get).map { Triple(it, comics[it] ?: it, index.getValue(it)) }
        }
    }
}
