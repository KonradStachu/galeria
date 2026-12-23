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
import com.google.gson.Gson
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getContrastColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.toast
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ItemCoverChoiceBinding
import org.fossify.gallery.extensions.config
import org.fossify.gallery.models.AlbumCover
import java.io.File

/** All photos of a folder, one can be chosen as its cover. */
class CoverActivity : ExtrasListActivity() {
    private var photos = emptyList<String>()
    private var chosen: String? = null
    private val photosAdapter = PhotosAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val folder = intent.getStringExtra(SCOPE_FOLDER)!!
        binding.extrasToolbar.title = File(folder).name
        chosen = savedInstanceState?.getString(CHOSEN) ?: config.parseAlbumCovers().firstOrNull { it.path == folder }?.tmb
        binding.extrasList.layoutManager = GridLayoutManager(this, 3)
        binding.extrasList.adapter = photosAdapter
        binding.extrasPlaceholder.setText(R.string.nothing_to_shuffle)

        val buttons = LinearLayout(this)
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.medium_margin)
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
        add(R.string.cover_default, false) { save(folder, null) }
        add(org.fossify.commons.R.string.cancel, false) { finish() }
        add(org.fossify.commons.R.string.ok, true) {
            if (chosen == null) toast(R.string.cover_choose) else save(folder, chosen)
        }
        binding.extrasHolder.addView(buttons)

        load({ Extras.visibleMedia(this, folder, withComics = true).map { it.path } }) {
            photos = it
            photosAdapter.notifyDataSetChanged()
            binding.extrasPlaceholder.beVisibleIf(it.isEmpty())
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(CHOSEN, chosen)
    }

    private fun save(folder: String, cover: String?) {
        val covers = config.parseAlbumCovers().filterNot { it.path == folder } + listOfNotNull(cover?.let { AlbumCover(folder, it) })
        config.albumCovers = Gson().toJson(covers)
        finish()
    }

    private class Holder(val views: ItemCoverChoiceBinding) : RecyclerView.ViewHolder(views.root)

    private inner class PhotosAdapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = photos.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(ItemCoverChoiceBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val path = photos[position]
            holder.views.coverPhoto.showPhoto(path, 400)
            holder.views.coverFrame.visibility = if (path == chosen) View.VISIBLE else View.GONE
            holder.views.root.setOnClickListener {
                val before = photos.indexOf(chosen)
                chosen = path
                if (before >= 0) notifyItemChanged(before)
                notifyItemChanged(position)
            }
        }
    }

    companion object {
        private const val CHOSEN = "chosen"

        fun start(context: Context, folder: String) =
            context.startActivity(Intent(context, CoverActivity::class.java).putExtra(SCOPE_FOLDER, folder))
    }
}
