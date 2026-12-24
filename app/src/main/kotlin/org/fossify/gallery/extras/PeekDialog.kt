package org.fossify.gallery.extras

import android.app.Dialog
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.bumptech.glide.Glide
import com.google.android.material.button.MaterialButton
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.gallery.R
import java.io.File

/** A closer look at one photo while others stay selected. A tap outside the photo closes it. */
class PeekDialog(activity: BaseSimpleActivity, path: String, isSelected: Boolean, toggle: () -> Unit, private val closed: () -> Unit) :
    Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar) {

    private val owner = activity
    private val closeWithScreen = object : DefaultLifecycleObserver {
        override fun onDestroy(owner: LifecycleOwner) = dismiss()
    }

    init {
        val dp = activity.resources.displayMetrics.density
        val width = (activity.resources.displayMetrics.widthPixels * 0.94f).toInt()
        val height = (activity.resources.displayMetrics.heightPixels * 0.6f).toInt()
        val photo = ImageView(activity).apply {
            id = R.id.peek_photo
            contentDescription = File(path).name
            adjustViewBounds = true
            minimumHeight = (120 * dp).toInt()
            // taps on the photo itself do not close it
            isClickable = true
        }
        val select = MaterialButton(activity).apply {
            id = R.id.peek_select
            minHeight = (48 * dp).toInt()
            backgroundTintList = ColorStateList.valueOf(if (isSelected) 0xFF424242.toInt() else 0xFF2E7D32.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setText(if (isSelected) R.string.peek_unselect else R.string.peek_select)
            setOnClickListener {
                toggle()
                dismiss()
            }
        }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
            addView(photo, LinearLayout.LayoutParams(wrap, wrap))
            addView(select, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = (12 * dp).toInt() })
        }
        setContentView(FrameLayout(activity).apply {
            id = R.id.peek_outside
            setBackgroundColor(0xB3000000.toInt())
            addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            setOnClickListener { dismiss() }
        })
        Glide.with(activity).load(File(path)).override(width, height).fitCenter().error(R.drawable.ic_vector_warning_colored).into(photo)
        activity.lifecycle.addObserver(closeWithScreen)
        setOnDismissListener {
            owner.lifecycle.removeObserver(closeWithScreen)
            closed()
        }
    }
}
