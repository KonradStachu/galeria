package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getContrastColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.FAVORITES
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ItemCoverChoiceBinding
import org.fossify.gallery.extensions.getCachedDirectories
import org.fossify.gallery.models.Directory
import java.io.File

/** What a folder shows as its cover: one or a few of the sets and comics in it, a random one, or any photo. A set has only photos to choose from. */
class CoverActivity : ExtrasListActivity() {
    private val folder by lazy { intent.getStringExtra(SCOPE_FOLDER)!! }
    private var sets = emptyList<Directory>()
    private var photos: List<String>? = null
    private var mode = CoverChoice.Mode.PHOTO

    /** Of photos only one, of sets up to [CoverChoice.MOST]. */
    private val chosen = HashMap<CoverChoice.Mode, List<String>>()
    private val tilesAdapter = TilesAdapter()
    private lateinit var modes: ChipGroup
    private lateinit var hint: MyTextView

    private val isOfSets get() = mode == CoverChoice.Mode.ONE || mode == CoverChoice.Mode.SEVERAL
    private val tiles get() = if (isOfSets) sets.map { it.path } else if (mode == CoverChoice.Mode.PHOTO) photos.orEmpty() else emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.title = File(folder).name
        binding.extrasList.layoutManager = GridLayoutManager(this, 3)
        binding.extrasList.adapter = tilesAdapter
        binding.extrasPlaceholder.setText(R.string.nothing_to_shuffle)

        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.medium_margin)
        modes = ChipGroup(this).apply {
            id = R.id.cover_modes
            setPadding(margin * 2, margin, margin * 2, 0)
        }
        hint = MyTextView(this).apply {
            id = R.id.cover_hint
            setTextColor(getProperTextColor())
            alpha = 0.75f
            setPadding(margin * 2, margin, margin * 2, margin)
        }
        binding.extrasHeader.addView(modes)
        binding.extrasHeader.addView(hint)

        val buttons = LinearLayout(this)
        buttons.setPadding(margin, margin, margin, margin)
        val add = { text: Int, isMain: Boolean, action: () -> Unit ->
            val button = MaterialButton(this).apply {
                setText(text)
                maxLines = 1
                textSize = 14f
                setPadding(margin, paddingTop, margin, paddingBottom)
                val primary = getProperPrimaryColor()
                setBackgroundColor(if (isMain) primary else getProperTextColor().adjustAlpha(0.12f))
                setTextColor(if (isMain) primary.getContrastColor() else getProperTextColor())
                setOnClickListener { action() }
            }
            buttons.addView(button, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, if (text == R.string.cover_default) 1.4f else 1f).apply { setMargins(margin / 2, 0, margin / 2, 0) })
        }
        add(R.string.cover_default, false) { save(null) }
        add(org.fossify.commons.R.string.cancel, false) { finish() }
        add(org.fossify.commons.R.string.ok, true, ::accept)
        binding.extrasHolder.addView(buttons)

        getCachedDirectories { dirs ->
            val found = FolderCovers.setsIn(this, folder, dirs)
            runOnUiThread {
                if (!isDestroyed && !isFinishing) start(found, savedInstanceState)
            }
        }
    }

    private fun start(found: List<Directory>, state: Bundle?) {
        sets = found
        val now = state?.getString(CHOSEN)?.let(CoverChoice::read) ?: FolderCovers.choiceOf(this, folder)
        now?.let { chosen[it.mode] = it.paths }
        val first = if (sets.isEmpty()) CoverChoice.Mode.PHOTO else CoverChoice.Mode.ONE
        binding.extrasHeader.beVisible()
        show(now?.mode?.takeIf(::isPossible) ?: first)
    }

    // for a set its photos come first
    private val possible
        get() = when {
            sets.isNotEmpty() -> CoverChoice.Mode.entries
            isFavoritesOrBest(folder) -> listOf(CoverChoice.Mode.PHOTO, CoverChoice.Mode.RANDOM)
            else -> listOf(CoverChoice.Mode.PHOTO, CoverChoice.Mode.RANDOM, CoverChoice.Mode.LIKED, CoverChoice.Mode.BEST)
        }

    private fun isPossible(mode: CoverChoice.Mode) = mode in possible

    private fun show(mode: CoverChoice.Mode) {
        this.mode = mode
        modes.removeAllViews()
        possible.forEach { one ->
            val name = when (one) {
                CoverChoice.Mode.ONE -> R.string.cover_one
                CoverChoice.Mode.SEVERAL -> R.string.cover_several
                CoverChoice.Mode.RANDOM -> R.string.cover_random
                CoverChoice.Mode.LIKED -> R.string.cover_liked
                CoverChoice.Mode.BEST -> R.string.cover_best
                CoverChoice.Mode.PHOTO -> R.string.cover_photo
            }
            modes.addView(makeChip(getString(name), if (one == mode) ChipLook.ON else ChipLook.OFF).apply { setOnClickListener { show(one) } })
        }
        hint.text = when (mode) {
            CoverChoice.Mode.ONE -> getString(R.string.cover_one_help)
            CoverChoice.Mode.SEVERAL -> getString(R.string.cover_several_help, CoverChoice.MOST)
            CoverChoice.Mode.RANDOM -> getString(if (sets.isEmpty()) R.string.cover_random_photo_help else R.string.cover_random_help)
            CoverChoice.Mode.LIKED -> getString(R.string.cover_liked_help)
            CoverChoice.Mode.BEST -> getString(R.string.cover_best_help)
            CoverChoice.Mode.PHOTO -> getString(R.string.cover_photo_help)
        }
        if (mode == CoverChoice.Mode.PHOTO && photos == null) {
            load({ Extras.visibleMedia(this, folder, withComics = true).map { it.path } }) {
                photos = it
                refresh()
            }
        }
        refresh()
    }

    private fun refresh() {
        tilesAdapter.notifyDataSetChanged()
        binding.extrasPlaceholder.beVisibleIf(mode == CoverChoice.Mode.PHOTO && photos?.isEmpty() == true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (mode != CoverChoice.Mode.PHOTO || chosen[mode]?.size == 1) outState.putString(CHOSEN, CoverChoice(mode, chosen[mode].orEmpty()).write())
    }

    private fun accept() {
        val paths = chosen[mode].orEmpty().filter { !isOfSets || sets.any { set -> set.path == it } }
        when {
            mode == CoverChoice.Mode.PHOTO && paths.isEmpty() -> toast(R.string.cover_choose)
            mode == CoverChoice.Mode.ONE && paths.isEmpty() -> toast(R.string.cover_choose_set)
            mode == CoverChoice.Mode.RANDOM || mode == CoverChoice.Mode.LIKED || mode == CoverChoice.Mode.BEST -> save(CoverChoice(mode))
            else -> save(CoverChoice(mode, paths))
        }
    }

    private fun save(choice: CoverChoice?) {
        FolderCovers.choose(this, folder, choice)
        // the list of folders is shown right after this
        getCachedDirectories { dirs ->
            try {
                FolderCovers.prepare(applicationContext, dirs)
            } finally {
                runOnUiThread { finish() }
            }
        }
    }

    private fun tap(path: String) {
        val now = chosen[mode].orEmpty()
        chosen[mode] = when {
            mode != CoverChoice.Mode.SEVERAL -> listOf(path)
            path in now -> now - path
            now.size >= CoverChoice.MOST -> return toast(getString(R.string.cover_most, CoverChoice.MOST))
            else -> now + path
        }
        // the numbers of the others change too
        tilesAdapter.notifyItemRangeChanged(0, tiles.size, Unit)
    }

    private class Holder(val views: ItemCoverChoiceBinding) : RecyclerView.ViewHolder(views.root)

    private inner class TilesAdapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = tiles.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(ItemCoverChoiceBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.views.coverPhoto.showPhoto(if (isOfSets) FolderCovers.of(sets[position]) else photos!![position], 400)
            mark(holder, position)
        }

        override fun onBindViewHolder(holder: Holder, position: Int, payloads: List<Any>) = if (payloads.isEmpty()) onBindViewHolder(holder, position) else mark(holder, position)

        private fun mark(holder: Holder, position: Int) {
            val path = tiles[position]
            val at = chosen[mode].orEmpty().indexOf(path)
            holder.views.coverFrame.visibility = if (at >= 0) View.VISIBLE else View.GONE
            holder.views.coverName.beVisibleIf(isOfSets)
            if (isOfSets) holder.views.coverName.text = if (mode == CoverChoice.Mode.SEVERAL && at >= 0) "${at + 1}. ${sets[position].name}" else sets[position].name
            holder.views.root.setOnClickListener { tap(path) }
        }
    }

    companion object {
        private const val CHOSEN = "chosen"

        fun start(context: Context, folder: String) =
            context.startActivity(Intent(context, CoverActivity::class.java).putExtra(SCOPE_FOLDER, folder))
    }
}
