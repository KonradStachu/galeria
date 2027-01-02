package org.fossify.gallery.extras

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.viewpager.widget.PagerAdapter
import androidx.viewpager.widget.ViewPager
import com.bumptech.glide.Glide
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.handleDeletePasswordProtection
import org.fossify.commons.extensions.isExternalStorageManager
import org.fossify.commons.extensions.isVideoFast
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.isRPlus
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import org.fossify.gallery.dialogs.GrantAllFilesDialog
import org.fossify.gallery.dialogs.PickDirectoryDialog
import java.io.File

/**
 * A closer look at one photo while others stay selected. Swiping leads to the photos next to it, below are the tags.
 * A tap outside the photo closes it. [closed] gets the photo shown last.
 *
 * A tap on a tag takes it off, and another one brings it back, since nothing is written before closing. Then [tagsTaken] gets
 * what is gone from which photo. Taking off the tag the screen is [about] is the same as choosing the photo there.
 *
 * Films are played there, and below them, like below a GIF, are the frames the agent looks at. A tap on one shows it large.
 * A comic shows its cover and the pages the agent judges it by. A tap on the cover opens it for reading.
 *
 * With [moved] the photo can go to another folder. It stays on the screen then, and [moved] gets its old and new path.
 */
class PeekDialog(
    private val activity: BaseSimpleActivity, photos: List<String>, start: Int, private val isSelected: (String) -> Boolean = { false },
    private val toggle: ((String) -> Unit)? = null, private val about: String? = null, private val canChangeTags: Boolean = true,
    private val canOpen: Boolean = false, private val tagsTaken: (Map<String, Set<String>>) -> Unit = {}, private val moved: ((String, String) -> Unit)? = null, private val closed: (String) -> Unit = {}
) : Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar) {

    private val paths = ArrayList(photos)
    private val dp = activity.resources.displayMetrics.density
    private val photoWidth = (activity.resources.displayMetrics.widthPixels * 0.94f).toInt()
    private val photoHeight = (activity.resources.displayMetrics.heightPixels * 0.6f).toInt()
    private val tagsByPath = HashMap<String, List<TagRow>>()
    private val pager = ViewPager(activity)
    private val chips = ChipGroup(activity).apply { id = R.id.peek_tags }
    private val above = View(activity)
    private val select = MaterialButton(activity)
    private val cancel = MaterialButton(activity)
    private val taken = HashMap<String, LinkedHashSet<String>>()
    private var isMoving = false
    private val move = ImageView(activity)
    private val hint = MyTextView(activity).apply {
        setText(R.string.peek_tags_help)
        setTextColor(0xB3FFFFFF.toInt())
        gravity = Gravity.CENTER
        beGone()
    }
    private var film: PeekFilm? = null

    // a frame shown large over the film
    private var still: ImageView? = null
    private val frames = LinearLayout(activity).apply {
        id = R.id.peek_frames
        gravity = Gravity.CENTER
    }
    private val framesTitle = MyTextView(activity).apply {
        setTextColor(0xB3FFFFFF.toInt())
        gravity = Gravity.CENTER
    }
    private val framesHolder = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(framesTitle)
        addView(frames)
        beGone()
    }
    private val closeWithScreen = object : DefaultLifecycleObserver {
        override fun onDestroy(owner: LifecycleOwner) = dismiss()

        override fun onStop(owner: LifecycleOwner) {
            film?.play(false)
        }

        override fun onStart(owner: LifecycleOwner) {
            if (still == null) film?.play(true)
        }
    }

    private var quietUntil = SystemClock.uptimeMillis() + QUIET

    /** A finger losing touch for a moment would otherwise count as a tap outside the photo. */
    fun fingerLifted() {
        quietUntil = SystemClock.uptimeMillis() + QUIET
    }

    private fun closeByTap() {
        if (SystemClock.uptimeMillis() > quietUntil) dismiss()
    }

    private val path get() = paths[pager.currentItem]

    init {
        pager.id = R.id.peek_pager
        pager.pageMargin = (16 * dp).toInt()
        pager.adapter = Pages()
        pager.setCurrentItem(start, false)
        pager.addOnPageChangeListener(object : ViewPager.SimpleOnPageChangeListener() {
            override fun onPageSelected(position: Int) {
                update()
                showMoving()
            }
        })
        select.apply {
            id = R.id.peek_select
            minHeight = (48 * dp).toInt()
            setTextColor(0xFFFFFFFF.toInt())
            beVisibleIf(toggle != null)
            setOnClickListener {
                toggle?.invoke(path)
                update()
            }
        }
        cancel.apply {
            id = R.id.peek_cancel
            minHeight = (48 * dp).toInt()
            setText(org.fossify.commons.R.string.cancel)
            setTextColor(0xFFFFFFFF.toInt())
            backgroundTintList = ColorStateList.valueOf(GREY)
            setOnClickListener { dismiss() }
        }
        val side = (12 * dp).toInt()
        move.apply {
            id = R.id.peek_move
            setImageResource(R.drawable.ic_folder_move_vector)
            setColorFilter(0xFFFFFFFF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(GREY)
            }
            setPadding(side, side, side, side)
            contentDescription = activity.getString(org.fossify.commons.R.string.move_to)
            TooltipCompat.setTooltipText(this, contentDescription)
            setOnClickListener { askWhereTo() }
        }
        val full = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        // a long list of tags scrolls instead of pushing the photo away
        val tags = ScrollView(activity).apply {
            setPadding(side, 0, side, 0)
            // the empty space around the tags closes like the rest of the background
            isFillViewport = true
            chips.setOnClickListener { closeByTap() }
            addView(chips)
            isScrollbarFadingEnabled = false
        }
        setContentView(object : LinearLayout(activity) {
            /** Many tags get also the empty space above the photo. What still does not fit scrolls. */
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                val space = above.layoutParams as LayoutParams
                space.weight = 1f
                val width = MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight - 2 * side
                chips.measure(MeasureSpec.makeMeasureSpec(maxOf(0, width), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                val needed = chips.measuredHeight
                super.onMeasure(widthSpec, heightSpec)
                if (needed > tags.measuredHeight) {
                    space.weight = 0f
                    super.onMeasure(widthSpec, heightSpec)
                }
            }
        }.apply {
            id = R.id.peek_outside
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(0xCC000000.toInt())
            addView(above, LinearLayout.LayoutParams(full, 0, 1f))
            addView(pager, LinearLayout.LayoutParams(full, photoHeight))
            addView(LinearLayout(activity).apply {
                addView(select, LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = side })
                addView(cancel, LinearLayout.LayoutParams(wrap, wrap))
                addView(move, LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt()).apply { marginStart = side })
            }, LinearLayout.LayoutParams(wrap, wrap).apply { setMargins(0, side, 0, side / 2) })
            addView(framesHolder, LinearLayout.LayoutParams(full, wrap).apply { setMargins(side, 0, side, side / 2) })
            addView(hint, LinearLayout.LayoutParams(full, wrap).apply { setMargins(side, 0, side, side / 2) })
            addView(tags, LinearLayout.LayoutParams(full, 0, 3f))
            setOnClickListener { closeByTap() }
            // the last tags would end up under the bar at the bottom of the screen
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        })
        window?.let { WindowCompat.setDecorFitsSystemWindows(it, false) }
        activity.lifecycle.addObserver(closeWithScreen)
        setOnDismissListener {
            activity.lifecycle.removeObserver(closeWithScreen)
            film?.release()
            film = null
            save()
            closed(path)
        }
        update()
        // the pages are there only after the first layout
        pager.post(::showMoving)
    }

    private fun showMoving() {
        film?.release()
        film = null
        hideStill()
        frames.removeAllViews()
        framesHolder.beGone()
        val shown = path
        if (!isShowing) return
        if (File(shown).isDirectory) {
            activity.load({ Agent.pagesSeen(ComicOrder.pages(activity, shown)) }) { pages ->
                if (isShowing && shown == path) showFrames(R.string.peek_pages, pages.map { page -> { view: ImageView, size: Int -> view.showPhoto(page, size) } })
            }
            return
        }
        if (fileTagOf(shown) == null) return
        val page = pager.findViewWithTag<FrameLayout>(pager.currentItem) ?: return
        val photo = page.findViewById<ImageView>(R.id.peek_photo)
        if (shown.isVideoFast()) {
            film = PeekFilm(activity, page, photo, shown, photoWidth, photoHeight)
            // a pause to look closer
            page.findViewById<View>(R.id.peek_film).setOnClickListener { film?.let { it.play(!it.isPlaying) } }
        }
        // not for every film passed by while swiping
        pager.postDelayed({
            if (isShowing && shown == path) activity.load({ framesOf(shown, FRAME_SIDE) }) { pictures ->
                if (isShowing && shown == path) showFrames(R.string.peek_frames, pictures.map { picture -> { view: ImageView, _: Int -> view.setImageBitmap(picture) } })
            }
        }, 300)
    }

    /** Each of [pictures] puts itself into a view of the given size. */
    private fun showFrames(title: Int, pictures: List<(ImageView, Int) -> Unit>) {
        framesTitle.setText(title)
        frames.removeAllViews()
        framesHolder.beVisibleIf(pictures.isNotEmpty())
        pictures.forEach { picture ->
            frames.addView(ImageView(activity).apply {
                picture(this, 200)
                scaleType = ImageView.ScaleType.CENTER_CROP
                setOnClickListener { showStill(picture) }
            }, LinearLayout.LayoutParams((52 * dp).toInt(), (52 * dp).toInt()).apply { setMargins((2 * dp).toInt(), 0, (2 * dp).toInt(), 0) })
        }
    }

    /** The film waits until the frame is tapped. */
    private fun showStill(picture: (ImageView, Int) -> Unit) {
        val page = pager.findViewWithTag<FrameLayout>(pager.currentItem) ?: return
        hideStill()
        film?.play(false)
        still = ImageView(activity).apply {
            id = R.id.peek_still
            picture(this, maxOf(photoWidth, photoHeight))
            setBackgroundColor(0xFF000000.toInt())
            scaleType = ImageView.ScaleType.FIT_CENTER
            setOnClickListener {
                hideStill()
                film?.play(true)
            }
            page.addView(this, FrameLayout.LayoutParams(photoWidth, photoHeight, Gravity.CENTER))
        }
    }

    private fun hideStill() {
        still?.let { (it.parent as? ViewGroup)?.removeView(it) }
        still = null
    }

    private fun askWhereTo() {
        if (isRPlus() && !isExternalStorageManager()) {
            GrantAllFilesDialog(activity)
            return
        }
        activity.handleDeletePasswordProtection {
            PickDirectoryDialog(activity, "", true, false, true, false) { moveTo(it) }
        }
    }

    fun moveTo(folder: String) {
        val old = path
        if (isMoving || File(old).parent.equals(folder, true)) return
        isMoving = true
        activity.load({ FolderMatcher.moveOne(activity, old, folder) }) { new ->
            isMoving = false
            if (new == null) {
                activity.toast(org.fossify.commons.R.string.unknown_error_occurred)
                if (!isShowing) save()
                return@load
            }
            paths[paths.indexOf(old)] = new
            taken.remove(old)?.let { taken[new] = it }
            tagsByPath.remove(old)?.let { tagsByPath[new] = it }
            activity.toast(activity.getString(R.string.peek_moved, File(folder).name))
            moved?.invoke(old, new)
            if (isShowing) {
                update()
                // a film is read from its file all the time
                if (new == path) showMoving()
            } else if (new in taken) {
                save()
            }
        }
    }

    private fun save() {
        // the file is on its way, so its tags are changed after that
        if (isMoving) return
        val gone = taken.filterValues { it.isNotEmpty() }
        if (gone.isNotEmpty()) activity.load({ gone.forEach { (path, tags) -> Extras.changeTags(activity, listOf(path), emptySet(), tags) } }) { tagsTaken(gone) }
    }

    private fun isTaken(tag: String) = if (tag == about && toggle != null) isSelected(path) else taken[path]?.contains(tag) == true

    private fun tapTag(tag: String) {
        if (tag == about && toggle != null) {
            toggle.invoke(path)
        } else {
            val here = taken.getOrPut(path) { LinkedHashSet() }
            if (!here.remove(tag)) here.add(tag)
        }
        update()
    }

    private fun update() {
        // "cancel" would sound as if the tags came back
        cancel.setText(if (taken.values.any { it.isNotEmpty() }) R.string.peek_done else org.fossify.commons.R.string.cancel)
        val shown = path
        move.beVisibleIf(moved != null && !File(shown).isDirectory)
        val isOn = isSelected(shown)
        select.setText(if (isOn) R.string.peek_unselect else R.string.peek_select)
        select.backgroundTintList = ColorStateList.valueOf(if (isOn) GREY else GREEN)
        val known = tagsByPath[shown]
        showTags(known)
        if (known == null) activity.load({
            main = Extras.dao(activity).mainTags().toSet()
            kinds = TagKinds.of(activity)
            Extras.tagsOf(activity, listOf(shown))[shown].orEmpty()
        }) {
            tagsByPath[shown] = it
            if (isShowing && shown == path) showTags(it)
        }
    }

    private var main = emptySet<String>()
    private var kinds: TagKinds? = null

    /** Null while they are still being read. */
    private fun showTags(tags: List<TagRow>?) {
        chips.removeAllViews()
        // the own ones first
        tags?.sortedWith(compareBy({ it.source == TAG_FROM_AGENT }, { it.tag }))?.forEach {
            val isOff = isTaken(it.tag)
            chips.addView(activity.makeChip(if (isOff) "✕ ${it.tag}" else it.tag, if (isOff) ChipLook.EXCLUDED else lookOf(it, main), kinds?.of(it.tag)).apply {
                // "video" and "gif" would be back at the next start
                if (canChangeTags && it.source != TAG_FROM_FILE) setOnClickListener { _ -> tapTag(it.tag) } else isClickable = false
                if (isOff) setTextColor(0xB3FFFFFF.toInt())
            })
        }
        hint.beVisibleIf(canChangeTags && tags.orEmpty().any { it.source != TAG_FROM_FILE })
        if (tags?.isEmpty() == true) chips.addView(MyTextView(activity).apply {
            setText(R.string.peek_no_tags)
            setTextColor(0xB3FFFFFF.toInt())
        })
    }

    private inner class Pages : PagerAdapter() {
        override fun getCount() = paths.size

        override fun isViewFromObject(view: View, item: Any) = view === item

        override fun instantiateItem(container: ViewGroup, position: Int): Any {
            val photo = ImageView(activity).apply {
                id = R.id.peek_photo
                contentDescription = File(paths[position]).name
                adjustViewBounds = true
                // taps on the photo itself do not close it
                isClickable = true
                // all of the screen, where two fingers can zoom in
                val shown = paths[position]
                if (File(shown).isDirectory) {
                    setOnClickListener { RandomActivity.startComic(activity, shown) }
                } else if (canOpen) {
                    setOnClickListener {
                        val photos = paths.filter { !it.isVideoFast() && !File(it).isDirectory }
                        // the file may have been moved since
                        photos.indexOf(paths[position]).let { if (it != -1) RandomActivity.startList(activity, photos, it) }
                    }
                }
            }
            val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
            val page = FrameLayout(activity).apply {
                tag = position
                addView(photo, FrameLayout.LayoutParams(wrap, wrap, Gravity.CENTER))
                setOnClickListener { closeByTap() }
            }
            fun show(path: String) = Glide.with(activity).load(File(path)).override(photoWidth, photoHeight).fitCenter().error(R.drawable.ic_vector_warning_colored).into(photo)
            val file = paths[position]
            if (File(file).isDirectory) {
                activity.load({ ComicOrder.pages(activity, file).firstOrNull()?.path }) { cover -> if (cover != null && isShowing) show(cover) }
            } else if (canMove(file)) {
                activity.load({ movingPicture(file) }) { picture ->
                    if (picture == null) {
                        show(file)
                        return@load
                    }
                    if (!isShowing || page.parent == null) return@load
                    val scale = minOf(photoWidth.toFloat() / picture.intrinsicWidth, photoHeight.toFloat() / picture.intrinsicHeight)
                    photo.layoutParams = FrameLayout.LayoutParams((picture.intrinsicWidth * scale).toInt(), (picture.intrinsicHeight * scale).toInt(), Gravity.CENTER)
                    photo.setImageDrawable(picture)
                }
            } else {
                show(file)
            }
            container.addView(page)
            return page
        }

        override fun destroyItem(container: ViewGroup, position: Int, item: Any) {
            val page = item as FrameLayout
            val photo = page.findViewById<ImageView>(R.id.peek_photo)
            photo.dropMovingPicture()
            if (!activity.isDestroyed) Glide.with(activity).clear(photo)
            container.removeView(page)
        }
    }

    private companion object {
        const val QUIET = 500L

        // as large as the agent sees them
        const val FRAME_SIDE = 448
        const val GREY = 0xFF424242.toInt()
    }
}
