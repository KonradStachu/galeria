package org.fossify.gallery.extras

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.viewpager.widget.PagerAdapter
import androidx.viewpager.widget.ViewPager
import com.alexvasilkov.gestures.GestureController
import com.alexvasilkov.gestures.GestureImageView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.getParentPath
import org.fossify.commons.extensions.isVideoFast
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.viewBinding
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.models.RadioItem
import org.fossify.gallery.R
import org.fossify.gallery.activities.SimpleActivity
import org.fossify.gallery.databinding.ActivityRandomBinding
import org.fossify.gallery.extensions.config
import java.io.File

/** Full screen viewer. Draws photos without repeats and plays a drawn story from its first photo to the last. Pages of a comic go up and down. */
class RandomActivity : SimpleActivity() {
    private class Page(val path: String, val unit: PlayUnit, val index: Int, val round: Int)

    private val binding by viewBinding(ActivityRandomBinding::inflate)
    private val pages = ArrayList<Page>()
    private val pagesAdapter = PhotoPages()
    private val timer = Handler(Looper.getMainLooper())
    private var bag: RandomBag? = null
    private var round = 0
    private var isPlaying = false
    private var shownAt = 0L
    private var shownPath: String? = null
    private var liked = false
    private var isOnFire = false
    private var isStarted = false
    private var areBarsShown = true
    private val comic by lazy { intent.getStringExtra(COMIC) }
    private var seconds
        get() = if (comic == null) config.slideshowSeconds else config.comicSeconds
        set(value) = if (comic == null) config.slideshowSeconds = value else config.comicSeconds = value
    private var film: PeekFilm? = null
    private val filmTimer = Handler(Looper.getMainLooper())
    private val barsTimer = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupEdgeToEdge(padTopSystem = listOf(binding.randomTop), padBottomSystem = listOf(binding.randomBottom))
        WindowCompat.getInsetsController(window, binding.root).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            // back, home and recent apps stay on the screen
            hide(WindowInsetsCompat.Type.statusBars())
            isAppearanceLightNavigationBars = false
        }
        listOf(binding.randomBack, binding.randomAuto, binding.randomLike, binding.randomFire, binding.randomTags, binding.randomDelete, binding.randomFilmPlay, binding.randomFilmSound)
            .forEach { it.applyColorFilter(Color.WHITE) }

        binding.randomPager.isVertical = comic != null
        binding.randomStory.beVisibleIf(comic == null)
        // without a page the numbers of the others would change, and with them what a comic is
        binding.randomDelete.beVisibleIf(comic == null)
        binding.randomDelete.setOnClickListener { deleteCurrent() }
        binding.randomPager.adapter = pagesAdapter
        binding.randomPager.addOnPageChangeListener(object : ViewPager.SimpleOnPageChangeListener() {
            override fun onPageSelected(position: Int) = pageShown(position)
        })
        binding.randomBack.setOnClickListener { finish() }
        binding.randomFilmPlay.setOnClickListener {
            film?.let { it.play(!it.isPlaying) }
            showFilmState()
        }
        binding.randomFilmSound.setOnClickListener {
            config.hasFilmSound = !config.hasFilmSound
            film?.hasSound = config.hasFilmSound
            showFilmState()
        }
        binding.randomFilmSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) film?.goTo(progress.toLong())
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
        binding.randomSkip.setOnClickListener { skipStory() }
        binding.randomAuto.setOnClickListener { setPlaying(!isPlaying) }
        binding.randomAuto.setOnLongClickListener { chooseSeconds(); true }
        binding.randomLike.setOnClickListener { toggleLike() }
        binding.randomFire.setOnClickListener { toggleFire() }
        binding.randomTags.setOnClickListener { current()?.let { page -> pause(); TagsDialog(this, listOf(comic ?: page.path)) {} } }
        binding.randomStory.setOnClickListener { current()?.let { page -> pause(); StoryEditActivity.startWithPhotos(this, listOf(page.path)) } }

        val folder = intent.getStringExtra(SCOPE_FOLDER)
        val storyId = intent.getStringExtra(STORY_ID)
        val paths = intent.getStringArrayListExtra(PATHS)
        load({
            val folderOfPages = comic
            when {
                folderOfPages != null -> {
                    val inOrder = ComicOrder.pages(this, folderOfPages).map { it.path }
                    Extras.index(this, inOrder)
                    listOf(PlayUnit("c:$folderOfPages", File(folderOfPages).name, inOrder))
                }

                storyId != null -> {
                    val media = Extras.visibleMedia(this, withVideos = true)
                    val keys = Extras.index(this, media.map { it.path })
                    Extras.stories(this, media, keys).filter { it.story.id == storyId }
                        .map { PlayUnit("s:$storyId", it.story.name, it.paths) }
                }

                paths != null -> {
                    Extras.index(this, paths)
                    paths.map { PlayUnit("p:$it", null, listOf(it)) }
                }

                else -> Extras.playUnits(this, folder.orEmpty())
            }
        }) { units -> begin(units.filter { it.paths.isNotEmpty() }, isRandom = comic == null && storyId == null && (paths == null || intent.getBooleanExtra(SHUFFLE, false))) }
    }

    private fun begin(units: List<PlayUnit>, isRandom: Boolean) {
        if (units.isEmpty()) {
            toast(R.string.nothing_to_shuffle)
            finish()
            return
        }

        if (isRandom) {
            bag = RandomBag(units)
            fill()
        } else {
            units.forEach(::append)
        }
        isStarted = true
        pagesAdapter.notifyDataSetChanged()
        val first = intent.getStringExtra(FIRST_PAGE)?.let { path -> pages.indexOfFirst { it.path == path } }
        val start = (first ?: intent.getIntExtra(START_AT, 0)).coerceIn(0, pages.lastIndex)
        binding.randomPager.setCurrentItem(start, false)
        pageShown(start)
        showBars(true)
        if (intent.getBooleanExtra(PLAY, false)) {
            // not again when the screen is turned
            intent.removeExtra(PLAY)
            setPlaying(true)
        }
    }

    private fun append(unit: PlayUnit) {
        round++
        unit.paths.forEachIndexed { index, path -> pages.add(Page(path, unit, index, round)) }
    }

    /** Keeps at least a few pages ready so swiping never hits the end. */
    private fun fill() {
        val source = bag ?: return
        val before = pages.size
        while (pages.size < binding.randomPager.currentItem + 4) append(source.next() ?: break)
        if (pages.size != before) pagesAdapter.notifyDataSetChanged()
    }

    private fun current() = pages.getOrNull(binding.randomPager.currentItem)

    private fun pageShown(position: Int) {
        val page = pages.getOrNull(position) ?: return
        logCurrent()
        shownPath = page.path
        shownAt = SystemClock.elapsedRealtime()
        binding.root.post { if (!isDestroyed) fill() }

        val unit = page.unit
        binding.randomTitle.text = if (unit.isStory) {
            "${page.index + 1}/${unit.paths.size}"
        } else {
            page.path.getParentPath().getFilenameFromPath()
        }
        binding.randomSkip.beVisibleIf(unit.isStory && bag != null)
        binding.randomProgress.beVisibleIf(unit.isStory)
        binding.randomProgress.removeAllViews()
        if (unit.isStory) {
            val gap = if (unit.paths.size > 40) 0 else (2 * resources.displayMetrics.density).toInt()
            unit.paths.indices.forEach { i ->
                binding.randomProgress.addView(View(this).apply {
                    setBackgroundColor(if (i <= page.index) Color.WHITE else 0x55FFFFFF)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = gap })
            }
        }

        load({ Extras.reactionOf(this, page.path) }) { if (current()?.path == page.path) showLiked(it >= LIKED, it == ON_FIRE) }
        schedule()
        // the first page is there only after the layout
        binding.randomPager.post(::showFilm)
    }

    private fun showFilm() {
        filmTimer.removeCallbacksAndMessages(null)
        film?.release()
        film = null
        val page = current()
        val holder = binding.randomPager.findViewWithTag<FrameLayout>(binding.randomPager.currentItem)
        if (!isDestroyed && page != null && holder != null && page.path.isVideoFast()) {
            film = PeekFilm(this, holder, holder.getChildAt(0), page.path, binding.randomPager.width, binding.randomPager.height, config.hasFilmSound, ended = { if (isPlaying) next() }) {
                film?.release()
                film = null
                showFilmState()
                schedule()
            }
            film?.isLooping = !isPlaying
            film?.keepsScreenOn = true
            followFilm()
        }
        showFilmState()
        schedule()
    }

    private fun followFilm() {
        val now = film ?: return
        binding.randomFilmSeek.max = now.length.toInt()
        binding.randomFilmSeek.progress = now.position.toInt()
        filmTimer.postDelayed(::followFilm, 500)
    }

    private fun showFilmState() {
        binding.randomFilm.beVisibleIf(film != null)
        binding.randomFilmPlay.setImageResource(if (film?.isPlaying == true) R.drawable.ic_pause_plain_vector else R.drawable.ic_play_plain_vector)
        binding.randomFilmSound.setImageResource(if (config.hasFilmSound) R.drawable.ic_vector_speaker_on else R.drawable.ic_vector_speaker_off)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        binding.randomPager.post { film?.resize(binding.randomPager.width, binding.randomPager.height) }
    }

    override fun onDestroy() {
        super.onDestroy()
        filmTimer.removeCallbacksAndMessages(null)
        film?.release()
        film = null
    }

    private fun skipStory() {
        val round = current()?.round ?: return
        var next = pages.indexOfFirst { it.round > round }
        if (next == -1) {
            append(bag?.next() ?: return)
            pagesAdapter.notifyDataSetChanged()
            next = pages.indexOfFirst { it.round > round }
        }
        binding.randomPager.setCurrentItem(next, false)
    }

    private fun showLiked(value: Boolean, fire: Boolean) {
        liked = value
        isOnFire = fire
        binding.randomFire.showFire(fire)
        binding.randomLike.setImageResource(if (value) R.drawable.ic_heart_filled_vector else R.drawable.ic_heart_outline_vector)
        binding.randomLike.applyColorFilter(if (value) LIKED_COLOR else Color.WHITE)
    }

    private fun deleteCurrent() {
        val path = current()?.path ?: return
        pause()
        deletePhotos(listOf(path), before = {
            // it is read from its file all the time
            film?.release()
            film = null
        }) {
            if (isDestroyed) return@deletePhotos
            if (File(path).exists()) showFilm() else forget(path)
        }
    }

    /** The next one takes its place, and a story gets shorter. */
    private fun forget(path: String) {
        shownPath = null
        val at = binding.randomPager.currentItem
        val changed = HashMap<PlayUnit, PlayUnit>()
        val left = pages.filter { it.path != path }.map { page ->
            val unit = if (path in page.unit.paths) changed.getOrPut(page.unit) { page.unit.copy(paths = page.unit.paths - path) } else page.unit
            Page(page.path, unit, unit.paths.indexOf(page.path), page.round)
        }
        val before = pages.take(at).count { it.path == path }
        pages.clear()
        pages.addAll(left)
        if (pages.isEmpty() && bag != null) append(bag?.next() ?: return finish())
        if (pages.isEmpty()) return finish()
        binding.randomPager.adapter = null
        binding.randomPager.adapter = pagesAdapter
        val now = (at - before).coerceIn(0, pages.lastIndex)
        binding.randomPager.setCurrentItem(now, false)
        pageShown(now)
        showBars(true)
    }

    private fun toggleFire() {
        val path = current()?.path ?: return
        val value = !isOnFire
        showLiked(true, value)
        load({ setFire(this, listOf(path), value) }) {}
    }

    private fun toggleLike() {
        val path = current()?.path ?: return
        val value = !liked
        // the fire goes out with the heart
        showLiked(value, false)
        load({ Extras.setReaction(this, path, if (value) 1 else 0) }) {}
    }

    private fun setPlaying(value: Boolean) {
        isPlaying = value
        film?.isLooping = !value
        binding.randomAuto.setImageResource(if (value) R.drawable.ic_pause_plain_vector else R.drawable.ic_play_vector)
        if (value) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            toast(getString(R.string.auto_play_seconds, seconds))
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        schedule()
    }

    private fun pause() {
        if (isPlaying) setPlaying(false)
    }

    private fun chooseSeconds() {
        val items = ArrayList(listOf(2, 3, 5, 8, 10, 15, 20, 30).map { RadioItem(it, getString(R.string.auto_play_seconds, it)) })
        RadioGroupDialog(this, items, seconds) {
            seconds = it as Int
            setPlaying(true)
        }
    }

    private fun schedule() {
        timer.removeCallbacksAndMessages(null)
        // a film is shown to its end
        if (isPlaying && film == null) timer.postDelayed(::next, seconds * 1000L)
    }

    private fun showBars(show: Boolean) {
        areBarsShown = show
        barsTimer.removeCallbacksAndMessages(null)
        listOf(binding.randomTop, binding.randomBottom).forEach { bar ->
            bar.animate().cancel()
            if (show) bar.beVisible()
            bar.animate().alpha(if (show) 1f else 0f).setDuration(180).withEndAction { bar.beVisibleIf(areBarsShown) }.start()
        }
        if (show) barsTimer.postDelayed({ showBars(false) }, BARS_TIME)
    }

    /** Using a button keeps the bars for a while longer. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        if (areBarsShown && isStarted) {
            barsTimer.removeCallbacksAndMessages(null)
            barsTimer.postDelayed({ showBars(false) }, BARS_TIME)
        }
    }

    private fun next() {
        val position = binding.randomPager.currentItem + 1
        if (position < pages.size) {
            binding.randomPager.setCurrentItem(position, true)
        } else if (isStarted && comic != null) {
            pause()
            toast(R.string.comic_end)
        } else if (isStarted && bag == null) {
            finish()
        }
    }

    private fun previous() {
        val position = binding.randomPager.currentItem - 1
        if (position >= 0) binding.randomPager.setCurrentItem(position, true)
    }

    private fun logCurrent() {
        val path = shownPath ?: return
        val time = SystemClock.elapsedRealtime() - shownAt
        shownPath = null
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
        logCurrent()
        film?.play(false)
        timer.removeCallbacksAndMessages(null)
        barsTimer.removeCallbacksAndMessages(null)
    }

    override fun onResume() {
        super.onResume()
        if (isStarted) {
            shownPath = current()?.path
            shownAt = SystemClock.elapsedRealtime()
            film?.play(true)
            showFilmState()
            schedule()
            if (areBarsShown) showBars(true)
        }
    }

    private inner class PhotoPages : PagerAdapter() {
        override fun getCount() = pages.size

        override fun isViewFromObject(view: View, item: Any) = view === item

        override fun instantiateItem(container: ViewGroup, position: Int): Any {
            val view = GestureImageView(container.context)
            view.controller.settings.maxZoom = 4f
            view.controller.setOnGesturesListener(object : GestureController.OnGestureListener {
                override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
                    // the edges turn the page, anywhere else shows or hides the bars
                    when {
                        event.x < view.width * 0.2f -> previous()
                        event.x > view.width * 0.8f -> next()
                        else -> showBars(!areBarsShown)
                    }
                    return true
                }

                // no automatic page turning while a finger is on the photo
                override fun onDown(event: MotionEvent) = timer.removeCallbacksAndMessages(null)
                override fun onUpOrCancel(event: MotionEvent) = schedule()
                override fun onSingleTapUp(event: MotionEvent) = false
                override fun onLongPress(event: MotionEvent) {}
                override fun onDoubleTap(event: MotionEvent) = false
            })
            val page = FrameLayout(container.context).apply {
                tag = position
                addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            val path = pages[position].path
            fun show() = Glide.with(this@RandomActivity)
                .load(File(path))
                .downsample(DownsampleStrategy.AT_MOST)
                .override(MAX_SIDE)
                .fitCenter()
                .error(R.drawable.ic_vector_warning_colored)
                .into(view)
            if (canMove(path)) {
                load({ movingPicture(path) }) { picture ->
                    if (picture == null) {
                        show()
                    } else if (page.parent != null) {
                        // the zoom counts from its real size, and a GIF is often small
                        val fit = minOf(container.width.toFloat() / picture.intrinsicWidth, container.height.toFloat() / picture.intrinsicHeight)
                        view.controller.settings.maxZoom = maxOf(4f, fit * 4)
                        view.setImageDrawable(picture)
                    }
                }
            } else {
                show()
            }
            container.addView(page, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            return page
        }

        override fun destroyItem(container: ViewGroup, position: Int, item: Any) {
            val view = (item as ViewGroup).getChildAt(0) as ImageView
            view.dropMovingPicture()
            if (!isDestroyed) Glide.with(this@RandomActivity).clear(view)
            container.removeView(item)
        }
    }

    companion object {
        private const val STORY_ID = "story_id"
        private const val PATHS = "paths"
        private const val START_AT = "start_at"
        private const val SHUFFLE = "shuffle"
        private const val COMIC = "comic"
        private const val FIRST_PAGE = "first_page"
        private const val PLAY = "play"
        private const val MAX_SIDE = 2560
        private const val BARS_TIME = 3000L
        const val LIKED_COLOR = 0xFFFF4D5E.toInt()

        fun startRandom(context: Context, folder: String) =
            context.startActivity(Intent(context, RandomActivity::class.java).putExtra(SCOPE_FOLDER, folder))

        fun startStory(context: Context, id: String) =
            context.startActivity(Intent(context, RandomActivity::class.java).putExtra(STORY_ID, id))

        /** From [page], or from the beginning. */
        fun startComic(context: Context, folder: String, page: String? = null, play: Boolean = false) =
            context.startActivity(Intent(context, RandomActivity::class.java).putExtra(COMIC, folder).putExtra(FIRST_PAGE, page).putExtra(PLAY, play))

        /** Android limits how much an intent can carry, so only a window around the tapped photo is passed. */
        fun startList(context: Context, paths: List<String>, at: Int, shuffle: Boolean = false, play: Boolean = false) {
            val list = if (shuffle) paths.shuffled().take(LIMIT) else paths.drop((at - LIMIT / 2).coerceAtLeast(0)).take(LIMIT)
            val start = if (shuffle) 0 else at - (at - LIMIT / 2).coerceAtLeast(0)
            context.startActivity(
                Intent(context, RandomActivity::class.java)
                    .putStringArrayListExtra(PATHS, ArrayList(list))
                    .putExtra(START_AT, start)
                    .putExtra(SHUFFLE, shuffle)
                    .putExtra(PLAY, play)
            )
        }

        private const val LIMIT = 1000
    }
}
