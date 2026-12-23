package org.fossify.gallery.extras

import android.content.Context
import android.util.AttributeSet
import org.fossify.commons.views.MySquareImageView

/** A square thumbnail that can take the shape of a comic cover. */
class CoverImageView(context: Context, attrs: AttributeSet) : MySquareImageView(context, attrs) {
    var isCover = false
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (isCover) setMeasuredDimension(measuredWidth, (measuredWidth * 1.45f).toInt())
    }
}
