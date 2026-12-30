package org.fossify.gallery.extras

import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import androidx.exifinterface.media.ExifInterface
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.gallery.extensions.config
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ItemFeedBinding

/** An endless list of picks from the gallery. Only the photos around the visible ones are kept in memory. */
class FeedActivity : ExtrasListActivity() {
    private class Post(val item: FeedItem, val ratio: Float, var liked: Boolean, var tags: Map<String, List<TagRow>>, var page: Int = 0) {
        var isTagListOpen = false

        // the agent will write it
        val description = ""

        /** Photos of a story may show different things, so each one has its own tags. */
        val tagsHere get() = tags[item.unit.paths[page]].orEmpty()
    }

    private val posts = ArrayList<Post>()
    private val postsAdapter = PostsAdapter()
    private val photoPool = RecyclerView.RecycledViewPool()
    private lateinit var layout: LinearLayoutManager
    private var engine: FeedEngine? = null
    private var isLoading = false
    private var mainTags = emptySet<String>()
    private var storiesThen = 0
    private var watchedPath: String? = null
    private var watchedSince = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.feed)
        binding.extrasToolbar.inflateMenu(R.menu.menu_feed)
        bellMenu = binding.extrasToolbar.menu
        addViewOptions()
        binding.extrasToolbar.setOnMenuItemClickListener {
            restart()
            true
        }
        layout = LinearLayoutManager(this)
        binding.extrasList.layoutManager = layout
        binding.extrasList.adapter = postsAdapter
        binding.extrasPlaceholder.setText(R.string.feed_empty)
        binding.extrasList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(list: RecyclerView, dx: Int, dy: Int) {
                watch()
                if (layout.findLastVisibleItemPosition() > posts.size - 5) more()
            }
        })
        restart()
    }

    /** What is watched decides about the feed, so it is chosen here whether it is remembered. */
    private fun addViewOptions() {
        val menu = binding.extrasToolbar.menu
        fun name() = getString(if (config.rememberViews) R.string.views_stop else R.string.views_start)
        menu.add(0, R.id.feed_remember, 100, name()).setOnMenuItemClickListener {
            config.rememberViews = !config.rememberViews
            it.title = name()
            toast(if (config.rememberViews) R.string.views_started else R.string.views_stopped)
            true
        }
        menu.add(0, R.id.feed_forget, 101, R.string.views_clear).setOnMenuItemClickListener {
            load({ Extras.dao(this).clearViews() }) { toast(R.string.views_cleared) }
            true
        }
    }

    private fun restart() {
        isLoading = true
        posts.clear()
        postsAdapter.notifyDataSetChanged()
        load({
            storiesThen = storiesNow()
            mainTags = Extras.dao(this).mainTags().toSet()
            FeedEngine(Extras.feedItems(this), System.currentTimeMillis(), likedTags = Extras.dao(this).likedTags().toSet())
        }) {
            engine = it
            isLoading = false
            more()
        }
    }

    private fun storiesNow() = Extras.dao(this).allStoryItems().hashCode()

    private fun more() {
        val source = engine ?: return
        if (isLoading) return
        isLoading = true
        load({
            val picks = generateSequence { source.next() }.take(10).toList()
            val tags = Extras.tagsOf(this, picks.flatMap { it.unit.paths })
            picks.map { Post(it, ratioOf(it.unit.paths.first()), it.allLiked, it.unit.paths.associateWith { path -> tags[path].orEmpty() }) }
        }) { added ->
            isLoading = false
            if (added.isEmpty()) {
                engine = null
                if (posts.isNotEmpty()) toast(R.string.feed_end)
            }
            val from = posts.size
            posts.addAll(added)
            postsAdapter.notifyItemRangeInserted(from, added.size)
            binding.extrasPlaceholder.beVisibleIf(posts.isEmpty())
            binding.extrasList.post { watch() }
        }
    }

    /** Height to width, read from the file header only. */
    private fun ratioOf(path: String): Float {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return 1f
        val turned = try {
            ExifInterface(path).rotationDegrees % 180 != 0
        } catch (_: Exception) {
            false
        }
        val ratio = options.outHeight.toFloat() / options.outWidth
        return if (turned) 1 / ratio else ratio
    }

    // ---- what is being looked at ----

    private fun watch() {
        val middle = binding.extrasList.height / 2
        val post = (layout.findFirstVisibleItemPosition()..layout.findLastVisibleItemPosition()).firstOrNull {
            val view = layout.findViewByPosition(it) ?: return@firstOrNull false
            view.top <= middle && view.bottom > middle
        }?.let(posts::getOrNull)
        val path = post?.item?.unit?.paths?.getOrNull(post.page)
        if (path != watchedPath) {
            logWatched()
            watchedPath = path
            watchedSince = SystemClock.elapsedRealtime()
        }
    }

    private fun logWatched() {
        val path = watchedPath ?: return
        val time = SystemClock.elapsedRealtime() - watchedSince
        watchedPath = null
        val app = applicationContext
        ensureBackgroundThread {
            try {
                Extras.logView(app, path, time)
            } catch (_: Exception) {
            }
        }
    }

    override fun onPause() {
        super.onPause()
        logWatched()
    }

    override fun onResume() {
        super.onResume()
        binding.extrasList.post { watch() }
        // photos put together in the meantime would still be shown one by one
        if (!isLoading && posts.isNotEmpty()) load({ storiesNow() }) { if (it != storiesThen && !isLoading) restart() }
    }

    private fun openPost(post: Post) {
        val unit = post.item.unit
        if (unit.isStory) RandomActivity.startStory(this, unit.id.removePrefix("s:")) else RandomActivity.startList(this, unit.paths, 0)
    }

    /** The heart of a story is the heart of all its photos, so the whole of it is in the favorites. */
    private fun setLiked(post: Post, holder: Holder) {
        post.liked = !post.liked
        holder.showLiked(post.liked)
        val value = if (post.liked) 1 else 0
        load({ post.item.unit.paths.forEach { Extras.setReaction(this, it, value) } }) {}
    }

    private fun hide(post: Post) {
        val at = posts.indexOf(post)
        if (at < 0) return
        posts.removeAt(at)
        postsAdapter.notifyItemRemoved(at)
        val paths = post.item.unit.paths
        load({
            paths.associateWith { Extras.reactionOf(this, it) }.also { paths.forEach { path -> Extras.setReaction(this, path, -1) } }
        }) { before ->
            Snackbar.make(binding.root, R.string.less_like_this_done, Snackbar.LENGTH_LONG).setAction(R.string.feed_undo) {
                load({ before.forEach { (path, value) -> Extras.setReaction(this, path, value) } }) {
                    val back = at.coerceAtMost(posts.size)
                    posts.add(back, post)
                    postsAdapter.notifyItemInserted(back)
                    binding.extrasList.scrollToPosition(back)
                }
            }.apply {
                val ink = getProperTextColor()
                setBackgroundTint(ColorUtils.compositeColors(ink.adjustAlpha(0.15f), getProperBackgroundColor()))
                setTextColor(ink.adjustAlpha(0.8f))
                setActionTextColor(ink)
            }.show()
            if (posts.size < 5) more()
        }
    }

    private fun quietChip(label: String, isGuess: Boolean, tapped: () -> Unit) = makeChip(label, ChipLook.OFF).apply {
        val ink = getProperTextColor()
        val dp = resources.displayMetrics.density
        chipBackgroundColor = ColorStateList.valueOf(if (isGuess) 0 else ink.adjustAlpha(0.1f))
        chipStrokeColor = ColorStateList.valueOf(if (isGuess) ink.adjustAlpha(0.2f) else 0)
        setTextColor(ink.adjustAlpha(0.65f))
        textSize = 13f
        setEnsureMinTouchTargetSize(false)
        chipMinHeight = 32 * dp
        setOnClickListener { tapped() }
    }

    private inner class Holder(val views: ItemFeedBinding) : RecyclerView.ViewHolder(views.root) {
        init {
            views.feedPages.layoutManager = LinearLayoutManager(this@FeedActivity, LinearLayoutManager.HORIZONTAL, false)
            views.feedPages.setRecycledViewPool(photoPool)
            PagerSnapHelper().attachToRecyclerView(views.feedPages)
            views.feedPages.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(list: RecyclerView, state: Int) {
                    val post = posts.getOrNull(bindingAdapterPosition) ?: return
                    val page = (list.layoutManager as LinearLayoutManager).findFirstCompletelyVisibleItemPosition()
                    if (page >= 0 && page != post.page) {
                        post.page = page
                        showPosition(post)
                        showTags(post)
                        watch()
                    }
                }
            })
        }

        fun showLiked(liked: Boolean) {
            views.feedLike.setImageResource(if (liked) R.drawable.ic_heart_filled_vector else R.drawable.ic_heart_outline_vector)
            views.feedLike.applyColorFilter(if (liked) RandomActivity.LIKED_COLOR else getProperTextColor())
        }

        fun showPosition(post: Post) {
            val total = post.item.unit.paths.size
            views.feedPosition.beVisibleIf(total > 1)
            views.feedPosition.text = getString(R.string.feed_story, post.page + 1, total)
        }

        fun showTags(post: Post) {
            views.feedChips.removeAllViews()
            // the photo matters here, so a few quiet ones, own before those of the agent
            val sorted = post.tagsHere.sortedBy { it.source == TAG_FROM_AGENT }
            // "+1" would take as much room as the tag itself
            val shown = if (post.isTagListOpen || sorted.size <= FEW_TAGS + 1) sorted else sorted.take(FEW_TAGS)
            shown.forEach { row ->
                views.feedChips.addView(quietChip(row.tag, row.source == TAG_FROM_AGENT) { TagsActivity.start(this@FeedActivity, tag = row.tag) }.apply {
                    if (lookOf(row, mainTags) == ChipLook.SOME) chipStrokeColor = ColorStateList.valueOf(DARK_ORANGE)
                })
            }
            if (sorted.size > FEW_TAGS + 1) {
                val label = if (post.isTagListOpen) getString(R.string.feed_tags_less) else "+${sorted.size - FEW_TAGS}"
                views.feedChips.addView(quietChip(label, false) {
                    post.isTagListOpen = !post.isTagListOpen
                    showTags(post)
                }.apply { if (!post.isTagListOpen) contentDescription = getString(R.string.feed_tags_more) })
            }
            views.feedChips.beVisibleIf(post.tagsHere.isNotEmpty())
        }
    }

    private inner class PostsAdapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = posts.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(ItemFeedBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.views) {
            val post = posts[position]
            val unit = post.item.unit
            val color = getProperTextColor()
            feedTitle.text = post.description
            feedHeader.beVisibleIf(post.description.isNotEmpty() || unit.isStory)
            feedTitle.setTextColor(color)
            feedPosition.setTextColor(color)
            feedTags.applyColorFilter(color)
            feedLess.applyColorFilter(color)
            val width = binding.extrasList.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            // the whole photo with its buttons fits on the screen, a very tall one just gets narrower
            val most = (binding.extrasList.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels) * 0.8f
            feedPages.layoutParams = feedPages.layoutParams.apply { height = ((if (unit.paths.size > 1) width * 0.9f else width.toFloat()) * post.ratio).coerceIn(width * 0.2f, most).toInt() }
            feedLine.setBackgroundColor(color.adjustAlpha(0.14f))
            feedPages.adapter = PhotosAdapter(post)
            if (post.page > 0) feedPages.scrollToPosition(post.page)
            holder.showLiked(post.liked)
            holder.showPosition(post)
            holder.showTags(post)
            feedLike.setOnClickListener { setLiked(post, holder) }
            feedLess.setOnClickListener { hide(post) }
            feedTags.setOnClickListener {
                val path = unit.paths[post.page]
                TagsDialog(this@FeedActivity, listOf(path)) {
                    load({ Extras.tagsOf(this@FeedActivity, listOf(path))[path].orEmpty() }) {
                        post.tags = post.tags + (path to it)
                        val at = posts.indexOf(post)
                        if (at >= 0) postsAdapter.notifyItemChanged(at)
                    }
                }
            }
        }

        override fun onViewRecycled(holder: Holder) {
            holder.views.feedPages.adapter = null
        }
    }

    private companion object {
        const val FEW_TAGS = 3
    }

    private class PhotoHolder(val image: ImageView) : RecyclerView.ViewHolder(image)

    private inner class PhotosAdapter(private val post: Post) : RecyclerView.Adapter<PhotoHolder>() {
        override fun getItemCount() = post.item.unit.paths.size

        override fun getItemViewType(position: Int) = if (itemCount > 1) 1 else 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = PhotoHolder(ImageView(parent.context).apply {
            // the edge of the next photo tells that there is more to the side
            val full = parent.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            val isStory = itemCount > 1
            layoutParams = RecyclerView.LayoutParams(if (isStory) full * 9 / 10 else ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                if (isStory) marginEnd = (6 * resources.displayMetrics.density).toInt()
            }
        })

        override fun onBindViewHolder(holder: PhotoHolder, position: Int) {
            holder.image.scaleType = ImageView.ScaleType.FIT_CENTER
            holder.image.contentDescription = post.item.folder.getFilenameFromPath()
            val path = post.item.unit.paths[position]
            holder.image.dropMovingPicture()
            holder.image.tag = path
            if (canMove(path)) {
                load({ movingPicture(path) }) { if (holder.image.tag == path) if (it == null) holder.image.showPhoto(path) else holder.image.setImageDrawable(it) }
            } else {
                holder.image.showPhoto(path)
            }
            holder.image.setOnClickListener { openPost(post) }
        }

        override fun onViewRecycled(holder: PhotoHolder) {
            holder.image.tag = null
            holder.image.dropMovingPicture()
            holder.image.showPhoto(null)
        }
    }
}
