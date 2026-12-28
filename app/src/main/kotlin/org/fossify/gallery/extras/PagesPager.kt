package org.fossify.gallery.extras

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import androidx.viewpager.widget.ViewPager
import org.fossify.commons.views.MyViewPager
import kotlin.math.abs
import kotlin.math.sign

/** Turns pages sideways, or up and down when it [isVertical], like readers of manga do. */
class PagesPager(context: Context, attrs: AttributeSet) : MyViewPager(context, attrs) {
    var isVertical = false
        set(value) {
            field = value
            // the pages still lie side by side, they are only shown one under another
            setPageTransformer(false, if (!value) null else PageTransformer { page, position ->
                page.translationX = -position * page.width
                page.translationY = position * page.height
            })
        }

    private var isDragged = false
    private var startY = 0f
    private var startItem = 0
    private var speed: VelocityTracker? = null

    init {
        addOnPageChangeListener(object : SimpleOnPageChangeListener() {
            override fun onPageScrollStateChanged(state: Int) {
                if (state == ViewPager.SCROLL_STATE_DRAGGING) isDragged = true
            }
        })
    }

    /** The pager only drags the page. Whether it turns is decided here, by what the finger really did. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!isVertical) return super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            isDragged = false
            startY = event.y
            startItem = currentItem
            speed?.recycle()
            speed = VelocityTracker.obtain()
        }
        speed?.addMovement(event)
        val way = event.y - startY
        val result = super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP && isDragged) {
            turn(way)
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            speed?.recycle()
            speed = null
        }
        return result
    }

    private fun turn(way: Float) {
        val dp = resources.displayMetrics.density
        val flick = speed?.run {
            computeCurrentVelocity(1000)
            yVelocity
        } ?: 0f
        val isFlicked = abs(flick) > FLICK * dp && abs(way) > SHORTEST * dp
        val isTurned = if (isFlicked) sign(flick) == sign(way) else abs(way) > height * ENOUGH
        val last = (adapter?.count ?: 0) - 1
        val target = if (!isTurned) startItem else if (way < 0) startItem + 1 else startItem - 1
        setCurrentItem(target.coerceIn(0, last.coerceAtLeast(0)), true)
    }

    override fun onInterceptTouchEvent(event: MotionEvent) = if (isVertical) turned(event) { super.onInterceptTouchEvent(it) } else super.onInterceptTouchEvent(event)

    override fun onTouchEvent(event: MotionEvent) = if (isVertical) turned(event) { super.onTouchEvent(it) } else super.onTouchEvent(event)

    /**
     * Up and down become left and right. A new event, because one from the screen also carries earlier points, which cannot be turned.
     * Both directions are made smaller alike, so a finger going a little askew still counts as going up.
     */
    private fun turned(event: MotionEvent, use: (MotionEvent) -> Boolean): Boolean {
        if (width == 0 || height == 0) return use(event)
        val scale = width.toFloat() / height
        val fingers = Array(event.pointerCount) { i -> MotionEvent.PointerProperties().also { event.getPointerProperties(i, it) } }
        val places = Array(event.pointerCount) { i ->
            MotionEvent.PointerCoords().also {
                it.x = event.getY(i) * scale
                it.y = event.getX(i) * scale
                it.pressure = event.getPressure(i)
                it.size = event.getSize(i)
            }
        }
        val copy = MotionEvent.obtain(
            event.downTime, event.eventTime, event.action, event.pointerCount, fingers, places,
            event.metaState, event.buttonState, 1f, 1f, event.deviceId, event.edgeFlags, event.source, event.flags
        )
        return use(copy).also { copy.recycle() }
    }

    private companion object {
        // dp a second, dp, and a part of the screen
        const val FLICK = 150
        const val SHORTEST = 16
        const val ENOUGH = 0.12f
    }
}
