package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.gallery.R

/** The photos most like one of them, also those without any tags. */
class SimilarActivity : ExtrasListActivity() {
    private class Holder(val photo: ImageView) : RecyclerView.ViewHolder(photo)

    private var photos = emptyList<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra(PATH) ?: return finish()
        binding.extrasToolbar.setTitle(R.string.similar)
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        binding.extrasHeader.addView(ImageView(this).apply {
            id = R.id.similar_source
            scaleType = ImageView.ScaleType.FIT_CENTER
            showPhoto(path, margin * 14)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, margin * 10).apply { setMargins(margin, margin / 2, margin, margin) })
        binding.extrasHeader.beVisible()
        binding.extrasList.layoutManager = GridLayoutManager(this, COLUMNS)
        binding.extrasList.adapter = Adapter()
        binding.extrasPlaceholder.setText(R.string.similar_looking)
        binding.extrasPlaceholder.beVisible()
        load({ Similar.find(this, path, see) }) { found ->
            photos = found.orEmpty()
            binding.extrasList.adapter?.notifyDataSetChanged()
            binding.extrasPlaceholder.setText(if (found == null) R.string.similar_unreadable else R.string.similar_none)
            binding.extrasPlaceholder.beVisibleIf(photos.isEmpty())
        }
    }

    private val see: (String) -> Look = { key -> Agent.lookAtOne(this, key, intent.getStringExtra(PATH)!!) }

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = photos.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val gap = (resources.displayMetrics.density).toInt()
            return Holder(ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, resources.displayMetrics.widthPixels / COLUMNS).apply { setMargins(gap, gap, gap, gap) }
            })
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val path = photos[position]
            holder.photo.showPhoto(path, resources.displayMetrics.widthPixels / COLUMNS)
            holder.photo.contentDescription = path.substringAfterLast('/')
            holder.photo.setOnClickListener {
                PeekDialog(this@SimilarActivity, photos, photos.indexOf(path), canOpen = true, moved = { old, new ->
                    photos = photos.map { if (it == old) new else it }
                    notifyDataSetChanged()
                }).show()
            }
        }
    }

    companion object {
        private const val PATH = "path"
        private const val COLUMNS = 3

        fun start(context: Context, path: String) = context.startActivity(Intent(context, SimilarActivity::class.java).putExtra(PATH, path))
    }
}
