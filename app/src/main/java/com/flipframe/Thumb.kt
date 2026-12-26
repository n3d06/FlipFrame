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

/** Ảnh nhỏ bo góc, có viền khi được chọn. Dùng chung cho trình xem và trình sửa. */
object Thumb {

    private const val RADIUS = 12 // như thumb.xml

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
            contentDescription = context.getString(R.string.photo_position, position + 1)
        }
        strip.addView(thumb, position, LinearLayout.LayoutParams(size, size).apply {
            marginEnd = (8 * density).roundToInt()
        })
        return thumb
    }

    /** Bản sao đi theo ngón tay khi kéo. Bản mặc định của Android bỏ mất phần bo góc. */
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

    /** Đánh dấu ảnh đang chọn và cuộn dải để nhìn thấy nó. */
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
