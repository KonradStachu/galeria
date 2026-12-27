package org.fossify.gallery.extras

import android.app.Dialog
import android.content.res.ColorStateList
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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
import org.fossify.commons.views.MyTextView
import org.fossify.gallery.R
import java.io.File

/**
 * A closer look at one photo while others stay selected. Swiping leads to the photos next to it, below are the tags.
 * A tap outside the photo closes it. [closed] gets the photo shown last.
 *
 * A tap on a tag takes it off, and another one brings it back, since nothing is written before closing. Then [tagsTaken] gets
 * what is gone from which photo. Taking off the tag the screen is [about] is the same as choosing the photo there.
 */
class PeekDialog(
    private val activity: BaseSimpleActivity, private val paths: List<String>, start: Int, private val isSelected: (String) -> Boolean = { false },
    private val toggle: ((String) -> Unit)? = null, private val about: String? = null, private val canChangeTags: Boolean = true,
    private val canOpen: Boolean = false, private val tagsTaken: (Map<String, Set<String>>) -> Unit = {}, private val closed: (String) -> Unit = {}
) : Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar) {

    private val dp = activity.resources.displayMetrics.density
    private val photoWidth = (activity.resources.displayMetrics.widthPixels * 0.94f).toInt()
    private val photoHeight = (activity.resources.displayMetrics.heightPixels * 0.6f).toInt()
    private val tagsByPath = HashMap<String, List<TagRow>>()
    private val pager = ViewPager(activity)
    private val chips = ChipGroup(activity).apply { id = R.id.peek_tags }
    private val select = MaterialButton(activity)
    private val cancel = MaterialButton(activity)
    private val taken = HashMap<String, LinkedHashSet<String>>()
    private val hint = MyTextView(activity).apply {
        setText(R.string.peek_tags_help)
        setTextColor(0xB3FFFFFF.toInt())
        gravity = Gravity.CENTER
        beGone()
    }
    private val closeWithScreen = object : DefaultLifecycleObserver {
        override fun onDestroy(owner: LifecycleOwner) = dismiss()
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
            override fun onPageSelected(position: Int) = update()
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
        val full = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val side = (12 * dp).toInt()
        // a long list of tags scrolls instead of pushing the photo away
        val tags = ScrollView(activity).apply {
            setPadding(side, 0, side, 0)
            // the empty space around the tags closes like the rest of the background
            isFillViewport = true
            chips.setOnClickListener { closeByTap() }
            addView(chips)
        }
        setContentView(LinearLayout(activity).apply {
            id = R.id.peek_outside
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(0xCC000000.toInt())
            addView(View(activity), LinearLayout.LayoutParams(full, 0, 1f))
            addView(pager, LinearLayout.LayoutParams(full, photoHeight))
            addView(LinearLayout(activity).apply {
                addView(select, LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = side })
                addView(cancel, LinearLayout.LayoutParams(wrap, wrap))
            }, LinearLayout.LayoutParams(wrap, wrap).apply { setMargins(0, side, 0, side / 2) })
            addView(hint, LinearLayout.LayoutParams(full, wrap).apply { setMargins(side, 0, side, side / 2) })
            addView(tags, LinearLayout.LayoutParams(full, 0, 3f))
            setOnClickListener { closeByTap() }
        })
        activity.lifecycle.addObserver(closeWithScreen)
        setOnDismissListener {
            activity.lifecycle.removeObserver(closeWithScreen)
            save()
            closed(path)
        }
        update()
    }

    private fun save() {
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
        val isOn = isSelected(shown)
        select.setText(if (isOn) R.string.peek_unselect else R.string.peek_select)
        select.backgroundTintList = ColorStateList.valueOf(if (isOn) GREY else GREEN)
        val known = tagsByPath[shown]
        showTags(known)
        if (known == null) activity.load({
            main = Extras.dao(activity).mainTags().toSet()
            Extras.tagsOf(activity, listOf(shown))[shown].orEmpty()
        }) {
            tagsByPath[shown] = it
            if (isShowing && shown == path) showTags(it)
        }
    }

    private var main = emptySet<String>()

    /** Null while they are still being read. */
    private fun showTags(tags: List<TagRow>?) {
        chips.removeAllViews()
        // the own ones first
        tags?.sortedWith(compareBy({ it.source == TAG_FROM_AGENT }, { it.tag }))?.forEach {
            val isOff = isTaken(it.tag)
            chips.addView(activity.makeChip(if (isOff) "✕ ${it.tag}" else it.tag, if (isOff) ChipLook.EXCLUDED else lookOf(it, main)).apply {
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
                if (canOpen) setOnClickListener { RandomActivity.startList(activity, paths, position) }
            }
            val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
            val page = FrameLayout(activity).apply {
                tag = position
                addView(photo, FrameLayout.LayoutParams(wrap, wrap, Gravity.CENTER))
                setOnClickListener { closeByTap() }
            }
            Glide.with(activity).load(File(paths[position])).override(photoWidth, photoHeight).fitCenter().error(R.drawable.ic_vector_warning_colored).into(photo)
            container.addView(page)
            return page
        }

        override fun destroyItem(container: ViewGroup, position: Int, item: Any) {
            val page = item as FrameLayout
            if (!activity.isDestroyed) Glide.with(activity).clear(page.getChildAt(0))
            container.removeView(page)
        }
    }

    private companion object {
        const val QUIET = 500L
        const val GREY = 0xFF424242.toInt()
    }
}
