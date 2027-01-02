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
import android.widget.LinearLayout
import androidx.appcompat.content.res.AppCompatResources
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.toast
import org.fossify.commons.models.RadioItem
import org.fossify.commons.views.MyRecyclerView
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.extensions.config
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * Every photo with one tag, or only those where the agent gave it and nobody has decided yet. Photos where it does not fit are
 * tapped, then the rest can be accepted at once. Both answers teach the agent.
 *
 * What is marked and the place in the list are kept for the next time, since going through many photos takes more than one sitting.
 *
 * Opened from the history it shows the photos of one decision. There the red ones are without the tag, and tapping changes that.
 */
class TagPhotosActivity : ExtrasListActivity() {
    private class Item(var path: String, var cover: String?, val key: String, var isWaiting: Boolean)

    private class Holder(val image: ImageView, val shade: View, val mark: ImageView, val again: View, view: View) : RecyclerView.ViewHolder(view)

    private val tag by lazy { intent.getStringExtra(TAG)!! }
    private var items = ArrayList<Item>()
    private val wrong = LinkedHashSet<String>()
    private val isAccepting by lazy { intent.getBooleanExtra(ONLY_WAITING, false) }
    private var isOfficial = false

    // only comics or everything but them, null for both
    private val areComics by lazy { if (intent.hasExtra(COMICS)) intent.getBooleanExtra(COMICS, false) else null }
    private var seenCount = 0

    // refused once, and proposed for the second and last time
    private var chances = emptySet<String>()
    private val decision by lazy { intent.getLongExtra(DECISION, 0) }

    // photos of the decision that have no tag now
    private var without = emptySet<String>()
    // marks from the last time are only brought back once
    private var isRestored = false
    private val drafts by lazy { getSharedPreferences("tag_photos", MODE_PRIVATE) }
    private val look by lazy { getSharedPreferences("tag_photos_look", MODE_PRIVATE) }
    private val grid get() = binding.extrasList.layoutManager as GridLayoutManager
    private val changed get() = items.filter { (it.path in wrong) != (it.path in without) }
    private lateinit var tiles: LiveTiles
    private lateinit var acceptRest: MaterialButton
    private lateinit var accept: MenuItem
    private lateinit var acceptAll: MenuItem
    private lateinit var cancel: MenuItem

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.title = tag
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        binding.extrasHeader.addView(MyTextView(this).apply {
            setText(if (decision != 0L) R.string.tag_decision_help else R.string.tag_photos_help)
            alpha = 0.7f
            setPadding(margin, 0, margin, margin / 2)
        })
        binding.extrasPlaceholder.setText(R.string.tag_photos_empty)
        accept = action(R.id.tag_accept, R.string.tag_accept, org.fossify.commons.R.drawable.ic_plus_vector) {
            acceptTag(tag, items.size) {
                if (areComics == true) load({ tag in Characters.of(this) }) { isCharacter -> if (!isCharacter) config.comicTags = config.comicTags + tag }
                showDecided()
                reload()
            }
        }
        accept.isVisible = false
        action(R.id.tag_ban, R.string.tag_ban, org.fossify.commons.R.drawable.ic_minus_vector) { banTag(tag, items.size) { leave() } }.isVisible = decision == 0L
        if (decision != 0L) listOf(R.string.tag_decision_none to true, R.string.tag_decision_all to false).forEach { (name, isRed) ->
            binding.extrasToolbar.menu.add(name).setOnMenuItemClickListener {
                wrong.clear()
                if (isRed) items.mapTo(wrong) { it.path }
                binding.extrasList.adapter?.notifyDataSetChanged()
                showState()
                true
            }
        }
        action(R.id.tag_photo_size, R.string.tag_photo_size, org.fossify.commons.R.drawable.ic_column_count_vector) { askForColumns() }
        acceptAll = binding.extrasToolbar.menu.add(R.string.tag_accept_all_of_them).setOnMenuItemClickListener {
            val count = items.count { it.isWaiting && it.path !in wrong }
            ConfirmationDialog(this, getString(R.string.tag_accept_everywhere, tag, count), positive = R.string.tag_accept) { acceptTheRest(items.toList()) }
            true
        }.setVisible(false)
        cancel = binding.extrasToolbar.menu.add(0, R.id.agent_cancel, 100, org.fossify.commons.R.string.cancel).setOnMenuItemClickListener {
            askToCancel()
            true
        }.setVisible(false)
        binding.extrasList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            // also called after every layout
            override fun onScrolled(list: RecyclerView, dx: Int, dy: Int) = showAccept()
        })
        binding.extrasList.layoutManager = GridLayoutManager(this, look.getInt(COLUMNS, 2))
        tiles = LiveTiles(this, binding.extrasList) { it as? FrameLayout }
        binding.extrasList.adapter = Adapter()
        binding.extrasList.setupZoomListener(object : MyRecyclerView.MyZoomListener {
            override fun zoomIn() = setColumns(grid.spanCount - 1)

            override fun zoomOut() = setColumns(grid.spanCount + 1)
        })
        binding.extrasButton.setOnClickListener { if (decision != 0L) askToUndo() else takeOff() }
        acceptRest = MaterialButton(this).apply {
            id = R.id.tag_accept_rest
            backgroundTintList = ColorStateList.valueOf(DARK_GREEN)
            setTextColor(0xFFFFFFFF.toInt())
            minHeight = margin * 3
            beGone()
            setOnClickListener { if (decision != 0L) saveChanges() else acceptTheRest(seen()) }
        }
        binding.extrasHolder.addView(acceptRest, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(margin, 0, margin, margin / 2)
        })
        reload()
    }

    private fun reload() {
        load({
            val dao = Extras.dao(this)
            chances = dao.openChances().filter { it.tag == tag }.mapTo(HashSet()) { it.ckey }
            val sources = dao.rowsWithTag(tag).filter { !isAccepting || it.source == TAG_FROM_AGENT }.associate { it.ckey to it.source }
            val tagged = Extras.tagged(this)
            val comics = tagged.comics.associate { it.path to it.pages.first().path }
            val paths = tagged.paths.filter(tagged.keys::containsKey)
            val index = tagged.keys
            val decided = if (decision != 0L) dao.decisionPhotos(decision).mapTo(HashSet()) { it.ckey } else null
            val all = paths.filter { areComics == null || (it in comics) == areComics }.filter { if (decided != null) index[it] in decided else index[it] in sources }
            // the surest guesses first, then what is already decided
            val waiting = sources.filterValues { it == TAG_FROM_AGENT }.keys
            val sure = if (decided != null || waiting.isEmpty()) emptyMap() else Certainty.of(this, tag, waiting)
            val found = if (decided != null) all else all.sortedByDescending { path -> index.getValue(path).let { if (it in waiting) sure[it] ?: 0f else -1f } }
            // photos of a story next to each other, where the surest of them is
            val here = found.toHashSet()
            val stories = Folders.storyGroups(this).map { it.within(here) }
            val inStories = stories.flatMapTo(HashSet()) { it }
            // copies of a photo share their tags, so one of them is enough, or it would have to be gone through again and again
            val shown = found.groupBy(index::getValue).values.mapTo(HashSet()) { copies -> copies.firstOrNull { it in inStories } ?: copies[0] }
            Folders.gather(found, stories).filter { it in shown }.map { path ->
                val key = index.getValue(path)
                Item(path, comics[path] ?: path, key, decision == 0L && sources[key] == TAG_FROM_AGENT)
            }.also { list -> if (decision != 0L) without = list.filter { it.key !in sources }.mapTo(HashSet()) { it.path } } to (tag in dao.mainTags())
        }) { (found, isMain) ->
            items = ArrayList(found)
            seenCount = 0
            accept.isVisible = decision == 0L
            if (decision != 0L) {
                wrong.clear()
                wrong.addAll(without)
            }
            isOfficial = isMain
            if (isMain) showDecided()
            binding.extrasList.adapter?.notifyDataSetChanged()
            if (!isRestored) restoreDraft()
            showState()
            binding.extrasList.post(::showAccept)
        }
    }

    private fun restoreDraft() {
        isRestored = true
        if (decision != 0L) return
        val places = items.withIndex().associate { it.value.path to it.index }
        try {
            val draft = JSONObject(drafts.getString(tag, null) ?: return)
            val marked = draft.getJSONArray("marked")
            (0 until marked.length()).map(marked::getString).filterTo(wrong) { it in places }
            places[draft.getString("place")]?.let { grid.scrollToPositionWithOffset(it, 0) }
        } catch (_: JSONException) {
            // starting from the beginning is good enough
        }
    }

    override fun onPause() {
        super.onPause()
        if (!isRestored || decision != 0L) return
        val at = grid.findFirstVisibleItemPosition()
        if (wrong.isEmpty() && at <= 0) {
            drafts.edit().remove(tag).apply()
        } else {
            val place = items.getOrNull(at)?.path.orEmpty()
            drafts.edit().putString(tag, JSONObject().put("marked", JSONArray(wrong.toList())).put("place", place).toString()).apply()
        }
    }

    /** Everything here is decided, so there is nothing to come back to. */
    private fun leave() {
        isRestored = false
        drafts.edit().remove(tag).apply()
        finish()
    }

    /** The plus turns into a green tick, so that the minus next to it is not taken for adding. */
    private fun showDecided() {
        accept.icon = AppCompatResources.getDrawable(this, org.fossify.commons.R.drawable.ic_check_vector)!!.mutate().apply { setTint(GREEN) }
        accept.setTitle(R.string.library_is_official)
        accept.isEnabled = false
    }

    private fun askForColumns() {
        val sizes = (1..MOST_COLUMNS).map { RadioItem(it, resources.getQuantityString(org.fossify.commons.R.plurals.column_counts, it, it)) }
        RadioGroupDialog(this, ArrayList(sizes), grid.spanCount) { setColumns(it as Int) }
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
        if (decision != 0L) {
            // either the whole of it or single photos
            val count = changed.distinctBy { it.key }.size
            binding.extrasButton.beVisibleIf(count == 0)
            binding.extrasButton.setText(R.string.tag_decision_undo)
            acceptRest.beVisibleIf(count > 0)
            acceptRest.text = getString(R.string.tag_decision_save, count)
            return
        }
        binding.extrasButton.beVisibleIf(wrong.isNotEmpty())
        binding.extrasButton.text = getString(R.string.tag_take_off, wrong.size)
        val left = items.count { it.isWaiting && it.path !in wrong }
        acceptAll.isVisible = left > 0
        cancel.isVisible = items.any { it.isWaiting }
        showAccept()
    }

    /** Down to the lowest row that was on the screen, also after going back up or when a button has just covered it. */
    private fun seen(): List<Item> {
        // before the list is laid out again it still tells the old places
        if (!binding.extrasList.hasPendingAdapterUpdates()) seenCount = maxOf(seenCount, grid.findLastCompletelyVisibleItemPosition() + 1)
        return items.take(seenCount)
    }

    private fun takeAway(gone: Set<Item>) {
        seenCount = items.take(seenCount).count { it !in gone }
        items.removeAll(gone)
    }

    /** Going through many photos takes several sittings, so what has been seen can be accepted without the rest. */
    private fun showAccept() {
        if (decision != 0L) return
        val seen = seen()
        val count = seen.count { it.isWaiting && it.path !in wrong }
        acceptRest.beVisibleIf(count > 0)
        acceptRest.text = getString(if (seen.size < items.size) R.string.tag_accept_seen else if (wrong.isEmpty()) R.string.tag_accept_all else R.string.tag_accept_rest, count)
    }

    /** What is marked among [gone] loses the tag, everything else the agent gave it to is right. */
    private fun acceptTheRest(gone: List<Item>) {
        val (refused, others) = gone.partition { it.path in wrong }
        val right = others.filter { it.isWaiting }
        val next = items.getOrNull(gone.size)?.path
        acceptRest.isEnabled = false
        load({
            if (refused.isNotEmpty()) Extras.changeTags(this, refused.map { it.path }, emptySet(), setOf(tag))
            val dao = Extras.dao(this)
            if (!isOfficial) dao.acceptTag(tag, false)
            dao.acceptGuesses(tag, right.map { it.key }.distinct())
            // nobody should look for it on photos only because of comics
            if (areComics == true && !isOfficial && tag !in Characters.of(this)) config.comicTags = config.comicTags + tag
        }) {
            acceptRest.isEnabled = true
            toast(getString(R.string.tag_accepted_on, tag, right.size))
            val isShort = isAccepting || !isOfficial
            isOfficial = true
            showDecided()
            if (isShort && next == null) return@load leave()
            wrong.removeAll(refused.mapTo(HashSet()) { it.path })
            // on the screens for accepting only what still waits is left
            takeAway((if (isShort) gone else refused).toHashSet())
            right.forEach { it.isWaiting = false }
            binding.extrasList.adapter?.notifyDataSetChanged()
            val at = items.indexOfFirst { it.path == next }
            if (at >= 0) grid.scrollToPositionWithOffset(at, 0)
            showState()
            binding.extrasList.post(::showAccept)
        }
    }

    /** For a tag that went wrong everywhere, for example because of what it is made of. Unlike taking it off, this teaches nothing. */
    private fun askToCancel() = ConfirmationDialog(this, getString(R.string.tag_cancel_question, tag, items.count { it.isWaiting })) {
        load({ AgentCancel.cancel(this, tag) }) {
            toast(R.string.agent_cancelled)
            if (items.all { it.isWaiting }) return@load leave()
            // those with the tag for good stay, also what is marked among them
            wrong.removeAll(items.filter { it.isWaiting }.mapTo(HashSet()) { it.path })
            reload()
        }
    }

    private fun saveChanges() {
        val (off, on) = changed.partition { it.path in wrong }
        acceptRest.isEnabled = false
        load({
            val dao = Extras.dao(this)
            if (off.isNotEmpty()) dao.changeTags(off.map { it.key }.distinct(), emptySet(), setOf(tag))
            if (on.isNotEmpty()) dao.changeTags(on.map { it.key }.distinct(), setOf(tag), emptySet())
        }) {
            toast(R.string.tag_decision_saved)
            finish()
        }
    }

    private fun askToUndo() {
        val question = if (intent.getBooleanExtra(WAS_ACCEPTED, false)) R.string.tag_decision_undo_accepted else R.string.tag_decision_undo_question
        ConfirmationDialog(this, getString(question, tag), positive = R.string.tag_decision_undo) {
            load({ Extras.dao(this).undoDecision(decision) }) {
                toast(R.string.tag_decision_undone)
                finish()
            }
        }
    }

    private fun toggle(path: String) {
        if (decision != 0L) {
            // copies of a photo share their tags
            val key = items.first { it.path == path }.key
            val isOff = path !in wrong
            items.forEachIndexed { i, item ->
                if (item.key != key) return@forEachIndexed
                if (isOff) wrong.add(item.path) else wrong.remove(item.path)
                binding.extrasList.adapter?.notifyItemChanged(i, Unit)
            }
            showState()
            return
        }
        if (!wrong.remove(path)) wrong.add(path)
        binding.extrasList.adapter?.notifyItemChanged(items.indexOfFirst { it.path == path }, Unit)
        showState()
    }

    private fun takeOff() {
        val paths = wrong.toList()
        // the photos behind move up, so the list goes on with the first one after those just taken off
        val last = maxOf(items.indexOfLast { it.path in wrong }, grid.findFirstVisibleItemPosition() - 1)
        val next = items.drop(last + 1).firstOrNull()?.path
        load({ Extras.changeTags(this, paths, emptySet(), setOf(tag)) }) {
            takeAway(items.filterTo(HashSet()) { it.path in paths })
            wrong.clear()
            binding.extrasList.adapter?.notifyDataSetChanged()
            val at = if (next == null) items.lastIndex else items.indexOfFirst { it.path == next }
            if (at >= 0) grid.scrollToPositionWithOffset(at, 0)
            showState()
            toast(getString(R.string.tag_taken_off, paths.size))
        }
    }

    /** It keeps its tags and its mark. */
    private fun moved(old: String, new: String) {
        val item = items.firstOrNull { it.path == old } ?: return
        item.path = new
        item.cover = new
        if (wrong.remove(old)) wrong.add(new)
        if (old in without) without = without - old + new
    }

    private fun enlarge(item: Item) {
        val photos = items.map { it.path }
        val at = photos.indexOf(item.path)
        if (at != -1) PeekDialog(this, photos, at, { it in wrong }, ::toggle, about = tag, moved = ::moved).show()
    }

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        private val dp = resources.displayMetrics.density

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val full = ViewGroup.LayoutParams.MATCH_PARENT
            val image = ImageView(parent.context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            val shade = View(parent.context).apply { setBackgroundColor(DARK_RED.adjustAlpha(0.55f)) }
            val mark = ImageView(parent.context).apply { setImageResource(org.fossify.commons.R.drawable.ic_cross_vector) }
            val again = MyTextView(parent.context).apply {
                id = R.id.tag_second_chance
                setText(R.string.second_chance)
                textSize = 12f
                setTextColor(0xFFFFFFFF.toInt())
                setBackgroundColor(0xB3000000.toInt())
                setPadding((8 * dp).toInt(), (3 * dp).toInt(), (8 * dp).toInt(), (3 * dp).toInt())
            }
            val view = FrameLayout(parent.context).apply {
                val gap = (2 * dp).toInt()
                layoutParams = GridLayoutManager.LayoutParams(full, (128 * dp).toInt()).apply { setMargins(gap, gap, gap, gap) }
                addView(image, FrameLayout.LayoutParams(full, full))
                addView(shade, FrameLayout.LayoutParams(full, full))
                addView(mark, FrameLayout.LayoutParams((36 * dp).toInt(), (36 * dp).toInt(), Gravity.CENTER))
                addView(again, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START))
            }
            return Holder(image, shade, mark, again, view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            val columns = grid.spanCount
            val width = resources.displayMetrics.widthPixels / columns
            // most photos are upright, so little of their top and bottom is cut off, and alone in a row nothing is
            holder.itemView.layoutParams.height = if (columns == 2) width * 8 / 5 else width * 4 / 3
            holder.image.scaleType = if (columns == 1) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            tiles.show(holder.image, item.cover, (width * 8 / 5).coerceIn(400, 1200))
            holder.itemView.contentDescription = item.path.getFilenameFromPath()
            holder.itemView.setOnClickListener { toggle(item.path) }
            holder.itemView.setOnLongClickListener {
                enlarge(item)
                true
            }
            holder.again.beVisibleIf(item.isWaiting && item.key in chances)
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

        override fun onViewRecycled(holder: Holder) = tiles.drop(holder.image)
    }

    companion object {
        private const val TAG = "tag"
        private const val ONLY_WAITING = "only_waiting"
        private const val COMICS = "comics"
        private const val COLUMNS = "columns"
        private const val MOST_COLUMNS = 5
        private const val DECISION = "decision"
        private const val WAS_ACCEPTED = "was_accepted"
        private const val DARK_GREEN = 0xFF2E7D32.toInt()
        private const val GREEN = 0xFF66BB6A.toInt()
        private const val DARK_RED = 0xFF8E2323.toInt()

        fun startDecision(context: Context, row: TagChange) = context.startActivity(
            Intent(context, TagPhotosActivity::class.java).putExtra(TAG, row.tag).putExtra(DECISION, row.id)
                .putExtra(WAS_ACCEPTED, row.reason == ACCEPTED || row.reason == ACCEPTED_BEFORE)
        )

        fun waiting(context: Context, tag: String) = Intent(context, TagPhotosActivity::class.java).putExtra(TAG, tag).putExtra(ONLY_WAITING, true)

        fun start(context: Context, tag: String, onlyWaiting: Boolean = false, comics: Boolean? = null) = context.startActivity(
            Intent(context, TagPhotosActivity::class.java).putExtra(TAG, tag).putExtra(ONLY_WAITING, onlyWaiting).apply { if (comics != null) putExtra(COMICS, comics) }
        )
    }
}
