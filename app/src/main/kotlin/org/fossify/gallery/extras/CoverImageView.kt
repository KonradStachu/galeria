package org.fossify.gallery.extras

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.AttributeSet
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation
import org.fossify.commons.views.MySquareImageView
import java.security.MessageDigest
import kotlin.math.roundToInt

/** A square thumbnail that can take the shape of a comic cover. */
class CoverImageView(context: Context, attrs: AttributeSet) : MySquareImageView(context, attrs) {
    var isCover = false
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    /** What it is going to have: used again for another folder it still has the old shape, and a picture made for that would be cut. */
    val nextHeight get() = if (isHorizontalScrolling || width == 0) 0 else if (isCover) heightFor(width) else width

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (isCover) setMeasuredDimension(measuredWidth, heightFor(measuredWidth))
    }

    private fun heightFor(width: Int) = (width * 1.45f).toInt()
}

/** The whole cover, as large as fits. Only of a strip, much taller than any page, there is just the beginning. */
class WholeCover : BitmapTransformation() {
    override fun transform(pool: BitmapPool, picture: Bitmap, width: Int, height: Int): Bitmap {
        val isStrip = picture.height > picture.width * STRIP
        val scale = if (isStrip) width.toFloat() / picture.width else minOf(width.toFloat() / picture.width, height.toFloat() / picture.height)
        val wide = (picture.width * scale).roundToInt().coerceIn(1, width)
        val tall = (picture.height * scale).roundToInt().coerceIn(1, height)
        val part = Rect(0, 0, picture.width, if (isStrip) (tall / scale).roundToInt().coerceIn(1, picture.height) else picture.height)
        return pool.get(wide, tall, Bitmap.Config.ARGB_8888).also {
            it.setHasAlpha(picture.hasAlpha())
            Canvas(it).drawBitmap(picture, part, Rect(0, 0, wide, tall), Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
        }
    }

    override fun updateDiskCacheKey(digest: MessageDigest) = digest.update(ID.toByteArray())

    override fun equals(other: Any?) = other is WholeCover

    override fun hashCode() = ID.hashCode()

    private companion object {
        const val ID = "org.fossify.gallery.extras.WholeCover"
        const val STRIP = 2.2f
    }
}
