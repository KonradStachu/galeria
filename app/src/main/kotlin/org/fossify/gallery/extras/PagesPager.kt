package org.fossify.gallery.extras

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import org.fossify.commons.views.MyViewPager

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

    override fun onInterceptTouchEvent(event: MotionEvent) = if (isVertical) turned(event) { super.onInterceptTouchEvent(it) } else super.onInterceptTouchEvent(event)

    override fun onTouchEvent(event: MotionEvent) = if (isVertical) turned(event) { super.onTouchEvent(it) } else super.onTouchEvent(event)

    private fun turned(event: MotionEvent, use: (MotionEvent) -> Boolean): Boolean {
        if (width == 0 || height == 0) return use(event)
        val x = event.x
        val y = event.y
        event.setLocation(y / height * width, x / width * height)
        return use(event).also { event.setLocation(x, y) }
    }
}
