package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.appcompat.content.res.AppCompatResources
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.toast
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import java.io.File

/** Every photo with one tag. Those where it does not fit are tapped and lose it, which also teaches the agent. */
class TagPhotosActivity : ExtrasListActivity() {
    private class Item(val path: String, val cover: String?)

    private class Holder(val image: ImageView, val shade: View, val mark: ImageView, view: View) : RecyclerView.ViewHolder(view)

    private val tag by lazy { intent.getStringExtra(TAG)!! }
    private var items = ArrayList<Item>()
    private val wrong = LinkedHashSet<String>()
    private lateinit var accept: MenuItem

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.title = tag
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        binding.extrasHeader.addView(MyTextView(this).apply {
            setText(R.string.tag_photos_help)
            alpha = 0.7f
            setPadding(margin, 0, margin, margin / 2)
        })
        binding.extrasPlaceholder.setText(R.string.tag_photos_empty)
        accept = action(R.id.tag_accept, R.string.tag_accept, org.fossify.commons.R.drawable.ic_plus_vector) {
            acceptTag(tag, items.size) { showDecided() }
        }
        accept.isVisible = false
        action(R.id.tag_ban, R.string.tag_ban, org.fossify.commons.R.drawable.ic_minus_vector) { banTag(tag, items.size) { finish() } }
        binding.extrasList.layoutManager = GridLayoutManager(this, 3)
        binding.extrasList.adapter = Adapter()
        binding.extrasButton.setOnClickListener { takeOff() }
        load({
            val dao = Extras.dao(this)
            val keys = dao.rowsWithTag(tag).mapTo(HashSet()) { it.ckey }
            val comics = Extras.comics(this).associate { it.path to it.pages.first().path }
            val paths = Extras.visibleMedia(this, withVideos = true).map { it.path } + comics.keys
            val found = Extras.index(this, paths).let { index -> paths.filter { index[it] in keys } }
            found.map { Item(it, comics[it] ?: it) } to (tag in dao.mainTags())
        }) { (found, isMain) ->
            items = ArrayList(found)
            accept.isVisible = true
            if (isMain) showDecided()
            binding.extrasList.adapter?.notifyDataSetChanged()
            showState()
        }
    }

    /** The plus turns into a green tick, so that the minus next to it is not taken for adding. */
    private fun showDecided() {
        accept.icon = AppCompatResources.getDrawable(this, org.fossify.commons.R.drawable.ic_check_vector)!!.mutate().apply { setTint(GREEN) }
        accept.setTitle(R.string.library_is_official)
        accept.isEnabled = false
    }

    private fun action(itemId: Int, name: Int, picture: Int, work: () -> Unit) = binding.extrasToolbar.menu.add(0, itemId, 0, name).apply {
        icon = AppCompatResources.getDrawable(this@TagPhotosActivity, picture)!!.mutate().apply { setTint(getProperTextColor()) }
        setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        setOnMenuItemClickListener {
            work()
            true
        }
    }

    override fun onResume() {
        super.onResume()
        binding.extrasButton.backgroundTintList = ColorStateList.valueOf(DARK_RED)
        binding.extrasButton.setTextColor(0xFFFFFFFF.toInt())
    }

    private fun showState() {
        binding.extrasHeader.beVisibleIf(items.isNotEmpty())
        binding.extrasPlaceholder.beVisibleIf(items.isEmpty())
        binding.extrasButton.beVisibleIf(wrong.isNotEmpty())
        binding.extrasButton.text = getString(R.string.tag_take_off, wrong.size)
    }

    private fun toggle(path: String) {
        if (!wrong.remove(path)) wrong.add(path)
        binding.extrasList.adapter?.notifyItemChanged(items.indexOfFirst { it.path == path }, Unit)
        showState()
    }

    private fun takeOff() {
        val paths = wrong.toList()
        load({ Extras.changeTags(this, paths, emptySet(), setOf(tag)) }) {
            // the same photo in another folder lost it too, but is only gone from here after opening the screen again
            items.removeAll { it.path in paths }
            wrong.clear()
            binding.extrasList.adapter?.notifyDataSetChanged()
            showState()
            toast(getString(R.string.tag_taken_off, paths.size))
        }
    }

    private fun enlarge(item: Item) {
        val photos = items.map { it.path }.filterNot { File(it).isDirectory }
        val at = photos.indexOf(item.path)
        if (at != -1) PeekDialog(this, photos, at, { it in wrong }, ::toggle) { }.show()
    }

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        private val dp = resources.displayMetrics.density

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val full = ViewGroup.LayoutParams.MATCH_PARENT
            val image = ImageView(parent.context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            val shade = View(parent.context).apply { setBackgroundColor(DARK_RED.adjustAlpha(0.55f)) }
            val mark = ImageView(parent.context).apply { setImageResource(org.fossify.commons.R.drawable.ic_cross_vector) }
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
            holder.image.showPhoto(item.cover, 400)
            holder.itemView.contentDescription = item.path.getFilenameFromPath()
            holder.itemView.setOnClickListener { toggle(item.path) }
            holder.itemView.setOnLongClickListener {
                enlarge(item)
                true
            }
            showMark(holder, item)
        }

        override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
            // only the choice has changed, the photo would blink
            if (payloads.isEmpty()) super.onBindViewHolder(holder, position, payloads) else showMark(holder, items[position])
        }

        private fun showMark(holder: Holder, item: Item) {
            holder.shade.beVisibleIf(item.path in wrong)
            holder.mark.beVisibleIf(item.path in wrong)
        }

        override fun onViewRecycled(holder: Holder) = holder.image.showPhoto(null)
    }

    companion object {
        private const val TAG = "tag"
        private const val GREEN = 0xFF66BB6A.toInt()
        private const val DARK_RED = 0xFF8E2323.toInt()

        fun start(context: Context, tag: String) = context.startActivity(Intent(context, TagPhotosActivity::class.java).putExtra(TAG, tag))
    }
}
