package com.flipframe

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.math.max
import kotlin.math.roundToInt

/** A rounded thumbnail with a border when selected. Shared by the viewer and the editor. */
object Thumb {

    private const val RADIUS = 12 // same as thumb.xml

    fun add(strip: LinearLayout, key: String, position: Int, sizeDp: Int): ImageView {
        val context = strip.context
        val density = context.resources.displayMetrics.density
        val size = (sizeDp * density).roundToInt()
        val thumb = ImageView(context).apply {
            tag = key
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundResource(R.drawable.thumb)
            foreground = context.getDrawable(R.drawable.thumb_border)
            clipToOutline = true
        }
        strip.addView(thumb, position, LinearLayout.LayoutParams(size, size).apply {
            marginEnd = (8 * density).roundToInt()
        })
        return thumb
    }

    /** Labels every thumbnail with its place. Call after the strip changed. */
    fun number(strip: LinearLayout) {
        val thumbs = List(strip.childCount) { strip.getChildAt(it) }.filter { it.tag is String } // not the + button
        thumbs.forEachIndexed { index, thumb ->
            thumb.contentDescription = strip.context.getString(R.string.photo_of, index + 1, thumbs.size)
        }
    }

    /** The copy that follows the finger while dragging. Android's default one loses the rounded corners. */
    fun shadow(thumb: View): View.DragShadowBuilder {
        val copy = Bitmap.createBitmap(thumb.width, thumb.height, Bitmap.Config.ARGB_8888)
        thumb.draw(Canvas(copy))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(copy, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        val radius = RADIUS * thumb.resources.displayMetrics.density
        return object : View.DragShadowBuilder(thumb) {
            override fun onDrawShadow(canvas: Canvas) =
                canvas.drawRoundRect(0f, 0f, copy.width.toFloat(), copy.height.toFloat(), radius, radius, paint)
        }
    }

    /** Marks the selected photo and scrolls the strip to show it. */
    fun select(strip: LinearLayout, key: String) {
        for (i in 0 until strip.childCount) {
            val thumb = strip.getChildAt(i)
            thumb.isSelected = key == thumb.tag
            if (thumb.isSelected) {
                val scroll = strip.parent as View
                scroll.post { scroll.scrollTo(max(0, thumb.left - (scroll.width - thumb.width) / 2), 0) }
            }
        }
    }
}
