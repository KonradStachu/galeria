package org.fossify.gallery.extras

import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.drawable.Animatable
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.exifinterface.media.ExifInterface
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.isVideoFast
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ItemFeedBinding
import org.fossify.gallery.extensions.config
import kotlin.math.abs

/** An endless list of picks from the gallery. Only the photos around the visible ones are kept in memory. */
class FeedActivity : ExtrasListActivity() {
    private class Post(val item: FeedItem, val ratio: Float, var liked: Boolean, var tags: Map<String, List<TagRow>>, var page: Int = 0) {
        var isOnFire = item.allOnFire
        var isTagListOpen = false
        var isPreloaded = false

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

    // on how many photos and stories each tag is
    private var tagCounts = emptyMap<String, Int>()
    private val films = HashMap<String, PeekFilm>()
    private val brokenFilms = HashSet<String>()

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
        layout = object : LinearLayoutManager(this) {
            /** The next post is put together before it comes into view, not while it does. */
            override fun calculateExtraLayoutSpace(state: RecyclerView.State, extra: IntArray) {
                extra[0] = 0
                extra[1] = height / 2
            }
        }
        binding.extrasList.layoutManager = layout
        binding.extrasList.setItemViewCacheSize(4)
        binding.extrasList.adapter = postsAdapter
        binding.extrasPlaceholder.setText(R.string.feed_empty)
        binding.extrasList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(list: RecyclerView, dx: Int, dy: Int) {
                watch()
                if (layout.findLastVisibleItemPosition() > posts.size - 5) more()
                // a player takes a moment to start, which would be felt when photos only fly by
                if (dy != 0 && abs(dy) < list.height / 15) playFilms()
            }

            override fun onScrollStateChanged(list: RecyclerView, state: Int) {
                if (state == RecyclerView.SCROLL_STATE_IDLE) playFilms()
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
        stopFilms()
        brokenFilms.clear()
        posts.clear()
        postsAdapter.notifyDataSetChanged()
        load({
            storiesThen = storiesNow()
            mainTags = Extras.dao(this).mainTags().toSet()
            val items = Extras.feedItems(this)
            val counts = HashMap<String, Int>()
            items.forEach { item -> item.tags.forEach { counts[it] = (counts[it] ?: 0) + 1 } }
            FeedEngine(items, System.currentTimeMillis(), likedTags = Extras.dao(this).likedTags().toSet()) to counts
        }) { (it, counts) ->
            tagCounts = counts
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
            binding.extrasList.post {
                watch()
                if (binding.extrasList.scrollState == RecyclerView.SCROLL_STATE_IDLE) playFilms()
            }
        }
    }

    /** Height to width, read from the file header only. */
    private fun ratioOf(path: String): Float {
        if (path.isVideoFast()) return filmRatio(path)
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

    private fun filmRatio(path: String): Float {
        val film = MediaMetadataRetriever()
        return try {
            film.setDataSource(path)
            fun number(key: Int) = film.extractMetadata(key)?.toFloatOrNull() ?: 0f
            val (width, height) = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) to number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val isTurned = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).toInt() % 180 != 0
            if (width <= 0 || height <= 0) 1f else if (isTurned) width / height else height / width
        } catch (_: Exception) {
            1f
        } finally {
            film.release()
        }
    }

    // ---- films ----

    /**
     * Every film on the screen plays, like a GIF does. The next one is made ready before it comes into view, so it moves from the
     * first moment. Only the film being watched has a sound, or they would be heard all at once.
     */
    private fun playFilms() {
        val list = binding.extrasList
        val near = (0 until list.childCount).mapNotNull { i ->
            val view = list.getChildAt(i)
            val holder = list.getChildViewHolder(view) as? Holder ?: return@mapNotNull null
            val post = posts.getOrNull(holder.bindingAdapterPosition) ?: return@mapNotNull null
            val path = post.item.unit.paths[post.page].takeIf { it.isVideoFast() && it !in brokenFilms } ?: return@mapNotNull null
            val page = (holder.views.feedPages.findViewHolderForAdapterPosition(post.page) as? PhotoHolder)?.page ?: return@mapNotNull null
            if (page.width == 0 || page.height == 0) return@mapNotNull null
            val top = view.top + holder.views.feedPages.top
            Triple(path, page, maxOf(top - list.height, -(top + page.height)))
        }.sortedBy { it.third }.distinctBy { it.first }.take(MOST_FILMS)
        // a phone can only decode a few at a time, so those no longer needed go first
        (films.keys - near.mapTo(HashSet()) { it.first }).forEach(::stopFilm)
        near.forEach { (path, page, distance) ->
            val film = films[path] ?: PeekFilm(this, page, page.getChildAt(0), path, page.width, page.height, hasSound && path == watchedPath, failed = {
                brokenFilms.add(path)
                stopFilm(path)
            }).also {
                films[path] = it
                // the picture of the film goes over it, the button over both
                page.findViewById<View>(R.id.feed_sound)?.bringToFront()
            }
            film.play(distance < 0)
        }
    }

    private fun stopFilm(path: String?) {
        films.remove(path)?.release()
    }

    private fun stopFilms() = films.keys.toList().forEach(::stopFilm)

    private fun showSound(button: ImageView) {
        button.setImageResource(if (hasSound) R.drawable.ic_vector_speaker_on else R.drawable.ic_vector_speaker_off)
        button.contentDescription = getString(if (hasSound) R.string.feed_sound_off else R.string.feed_sound_on)
    }

    /** One switch for all films, until the gallery is opened again. */
    private fun switchSound() {
        hasSound = !hasSound
        films.forEach { (path, film) -> film.hasSound = hasSound && path == watchedPath }
        fun each(view: View) {
            if (view.id == R.id.feed_sound) showSound(view as ImageView)
            if (view is ViewGroup) (0 until view.childCount).forEach { each(view.getChildAt(it)) }
        }
        each(binding.extrasList)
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
            films.forEach { (film, player) -> player.hasSound = hasSound && film == path }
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
        stopFilms()
        logWatched()
    }

    override fun onResume() {
        super.onResume()
        binding.extrasList.post {
            watch()
            playFilms()
        }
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
        // the fire goes out with the heart
        post.isOnFire = false
        holder.showLiked(post)
        val value = if (post.liked) 1 else 0
        load({ post.item.unit.paths.forEach { Extras.setReaction(this, it, value) } }) {}
    }

    private fun setFire(post: Post, holder: Holder) {
        post.isOnFire = !post.isOnFire
        post.liked = true
        holder.showLiked(post)
        val isOn = post.isOnFire
        load({ setFire(this, post.item.unit.paths, isOn) }) {}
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

    /** The tag goes from this one photo only. A tap can be a slip, so it asks first. */
    private fun askToRemove(post: Post, row: TagRow, done: () -> Unit) {
        val path = post.item.unit.paths[post.page]
        ConfirmationDialog(this, getString(R.string.feed_tag_remove, row.tag), positive = org.fossify.commons.R.string.remove, negative = org.fossify.commons.R.string.cancel) {
            load({
                Extras.changeTags(this, listOf(path), emptySet(), setOf(row.tag))
                Extras.tagsOf(this, listOf(path))[path].orEmpty()
            }) {
                post.tags = post.tags + (path to it)
                done()
            }
        }
    }

    private fun addTags(post: Post, done: () -> Unit) {
        val path = post.item.unit.paths[post.page]
        TagsDialog(this, listOf(path)) {
            load({ Extras.tagsOf(this, listOf(path))[path].orEmpty() }) {
                post.tags = post.tags + (path to it)
                done()
            }
        }
    }

    /** A plain text that looks like a chip. Real ones take so long to make that a dozen of them is felt while scrolling. */
    private fun quietChip(label: String, isGuess: Boolean, isWaiting: Boolean = false, tapped: () -> Unit) = TextView(this).apply {
        val ink = getProperTextColor()
        val dp = resources.displayMetrics.density
        text = label
        textSize = 13f
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = android.view.Gravity.CENTER
        minHeight = (34 * dp).toInt()
        minWidth = (40 * dp).toInt()
        setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
        setTextColor(ink.adjustAlpha(0.65f))
        background = GradientDrawable().apply {
            cornerRadius = 8 * dp
            setColor(if (isGuess) 0 else ink.adjustAlpha(0.1f))
            if (isWaiting) setStroke(dp.toInt(), DARK_ORANGE) else if (isGuess) setStroke(dp.toInt(), ink.adjustAlpha(0.2f))
        }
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
                        playFilms()
                    }
                }
            })
        }

        fun showLiked(post: Post) {
            val liked = post.liked
            views.feedFire.showFire(post.isOnFire, getProperTextColor())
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
            // the rarest say the most about a photo. New words of the agent come after official ones, and the kind of file last
            val sorted = post.tagsHere.sortedWith(
                compareBy<TagRow> { if (it.tag in FILE_TAGS) 2 else if (it.source == TAG_FROM_AGENT && it.tag !in mainTags) 1 else 0 }.thenBy { tagCounts[it.tag] ?: 0 }.thenBy { it.tag }
            )
            // "+1" would take as much room as the tag itself
            val shown = if (post.isTagListOpen || sorted.size <= FEW_TAGS + 1) sorted else sorted.take(FEW_TAGS)
            shown.forEach { row ->
                val isWaiting = lookOf(row, mainTags) == ChipLook.SOME
                views.feedChips.addView(quietChip(row.tag, row.source == TAG_FROM_AGENT, isWaiting) {
                    // the app would give these back by itself
                    if (row.tag !in FILE_TAGS) askToRemove(post, row) { redraw(post) }
                })
            }
            if (sorted.size > FEW_TAGS + 1) {
                val label = if (post.isTagListOpen) getString(R.string.feed_tags_less) else getString(R.string.feed_tags_rest, sorted.size - FEW_TAGS)
                views.feedChips.addView(quietChip(label, false) {
                    post.isTagListOpen = !post.isTagListOpen
                    showTags(post)
                }.apply { if (!post.isTagListOpen) contentDescription = getString(R.string.feed_tags_more) })
            }
            views.feedChips.addView(quietChip("+", true) { addTags(post) { redraw(post) } }.apply {
                id = R.id.feed_add_tag
                contentDescription = getString(R.string.feed_tag_add)
            })
        }

        /** The same view may show another post by now. */
        private fun redraw(post: Post) {
            if (posts.getOrNull(bindingAdapterPosition) === post) showTags(post)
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
            feedLess.applyColorFilter(color)
            feedPages.layoutParams = feedPages.layoutParams.apply { height = heightOf(post) }
            feedLine.setBackgroundColor(color.adjustAlpha(0.14f))
            feedPages.adapter = PhotosAdapter(post)
            if (post.page > 0) feedPages.scrollToPosition(post.page)
            holder.showLiked(post)
            holder.showPosition(post)
            holder.showTags(post)
            feedLike.setOnClickListener { setLiked(post, holder) }
            feedFire.setOnClickListener { setFire(post, holder) }
            feedLess.setOnClickListener { hide(post) }
            preload(position)
        }

        override fun onViewRecycled(holder: Holder) {
            holder.views.feedPages.adapter = null
        }

        // a GIF out of sight would go on drawing itself
        override fun onViewDetachedFromWindow(holder: Holder) = eachGif(holder) { it.stop() }

        override fun onViewAttachedToWindow(holder: Holder) = eachGif(holder) { it.start() }

        private fun eachGif(holder: Holder, work: (Animatable) -> Unit) {
            val pages = holder.views.feedPages
            (0 until pages.childCount).forEach { i ->
                val picture = (pages.getChildViewHolder(pages.getChildAt(i)) as? PhotoHolder)?.image?.drawable
                // one made by Glide is looked after by Glide
                if (picture is pl.droidsonroids.gif.GifDrawable) work(picture)
            }
        }
    }

    private fun listWidth() = binding.extrasList.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels

    // the edge of the next photo tells that there is more to the side
    private fun pageWidth(post: Post) = if (post.item.unit.paths.size > 1) listWidth() * 9 / 10 else listWidth()

    private fun heightOf(post: Post): Int {
        // the whole photo with its buttons fits on the screen, a very tall one just gets narrower
        val most = (binding.extrasList.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels) * 0.8f
        return (pageWidth(post) * post.ratio).coerceIn(listWidth() * 0.2f, most).toInt()
    }

    /** Photos of the next posts are read from the disk before they are needed. */
    private fun preload(position: Int) {
        for (at in position + 1..position + AHEAD) {
            val post = posts.getOrNull(at) ?: return
            if (post.isPreloaded) continue
            post.isPreloaded = true
            val path = post.item.unit.paths.first()
            if (!canMove(path)) preloadPhoto(this, path, pageWidth(post), heightOf(post))
        }
    }

    companion object {
        private const val FEW_TAGS = 3
        private const val AHEAD = 4
        private const val MOST_FILMS = 3

        /** Of films here. Off again whenever the gallery is opened. */
        var hasSound = false
    }

    private class PhotoHolder(val page: FrameLayout, val image: ImageView, val sound: ImageView) : RecyclerView.ViewHolder(page)

    private inner class PhotosAdapter(private val post: Post) : RecyclerView.Adapter<PhotoHolder>() {
        override fun getItemCount() = post.item.unit.paths.size

        override fun getItemViewType(position: Int) = if (itemCount > 1) 1 else 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PhotoHolder {
            val dp = resources.displayMetrics.density
            val full = ViewGroup.LayoutParams.MATCH_PARENT
            val image = ImageView(parent.context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            val sound = ImageView(parent.context).apply {
                id = R.id.feed_sound
                val inside = (14 * dp).toInt()
                setPadding(inside, inside, inside, inside)
                // seen over any picture
                background = android.graphics.drawable.InsetDrawable(GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0x99000000.toInt())
                }, (6 * dp).toInt())
                applyColorFilter(0xFFFFFFFF.toInt())
                setOnClickListener { switchSound() }
            }
            val page = FrameLayout(parent.context).apply {
                addView(image, FrameLayout.LayoutParams(full, full))
                addView(sound, FrameLayout.LayoutParams((52 * dp).toInt(), (52 * dp).toInt(), android.view.Gravity.BOTTOM or android.view.Gravity.END))
                layoutParams = RecyclerView.LayoutParams(full, full)
            }
            return PhotoHolder(page, image, sound)
        }

        override fun onBindViewHolder(holder: PhotoHolder, position: Int) {
            holder.page.layoutParams = (holder.page.layoutParams as RecyclerView.LayoutParams).apply {
                val isStory = itemCount > 1
                width = if (isStory) pageWidth(post) else ViewGroup.LayoutParams.MATCH_PARENT
                marginEnd = if (isStory) (6 * resources.displayMetrics.density).toInt() else 0
            }
            holder.image.contentDescription = post.item.folder.getFilenameFromPath()
            holder.sound.beVisibleIf(post.item.unit.paths[position].isVideoFast())
            showSound(holder.sound)
            val path = post.item.unit.paths[position]
            holder.image.dropMovingPicture()
            holder.image.tag = path
            if (canMove(path)) {
                load({ movingPicture(path) }) { if (holder.image.tag == path) if (it == null) holder.image.showPhoto(path, pageWidth(post), heightOf(post)) else holder.image.setImageDrawable(it) }
            } else {
                holder.image.showPhoto(path, pageWidth(post), heightOf(post))
            }
            holder.image.setOnClickListener { openPost(post) }
        }

        override fun onViewRecycled(holder: PhotoHolder) {
            stopFilm(holder.image.tag as? String)
            holder.image.tag = null
            holder.image.dropMovingPicture()
            holder.image.showPhoto(null)
        }
    }
}
