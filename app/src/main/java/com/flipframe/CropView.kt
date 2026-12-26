package com.flipframe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** Drag and pinch to position a photo inside a frame with the widget's aspect ratio. */
class CropView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    /** Called once per gesture, just before the crop starts to change. */
    var onEdit: () -> Unit = {}

    private val density = resources.displayMetrics.density
    private val photoPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shade = Paint().apply { color = 0xA6000000.toInt() }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = 0xFFFFFFFF.toInt()
    }
    private val grid = Paint().apply {
        strokeWidth = density
        color = 0x80FFFFFF.toInt()
    }
    private val outside = Path()
    private val frame = RectF()
    private val photoMatrix = Matrix()

    private var photo: Bitmap? = null
    private var initial = PhotoStore.Crop.whole(0)
    private var touching = false
    private var edited = false // onEdit was already called for this gesture
    private var aspect = 1f
    private var scale = 1f
    private var photoX = 0f // photo position relative to the frame corner
    private var photoY = 0f

    private val drag = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            startEdit()
            place(scale, photoX - dx, photoY - dy)
            return true
        }
    })

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val cover = cover()
            val next = (scale * d.scaleFactor).coerceIn(cover, cover * MAX_ZOOM)
            val limit = next == cover || next == cover * MAX_ZOOM
            if (limit && next != scale) Haptics.tick(this@CropView) // reached the limit
            val k = next / scale
            val fx = d.focusX - frame.left
            val fy = d.focusY - frame.top
            startEdit()
            place(next, fx - (fx - photoX) * k, fy - (fy - photoY) * k)
            return true
        }
    })

    fun setPhoto(photo: Bitmap?, crop: PhotoStore.Crop, aspect: Float) {
        this.photo = photo
        this.initial = crop
        this.aspect = aspect
        reset()
        invalidate()
    }

    fun crop(): PhotoStore.Crop {
        val photo = photo ?: return initial
        val w = photo.width * scale
        val h = photo.height * scale
        return PhotoStore.Crop(
            (frame.width() / 2 - photoX) / w, (frame.height() / 2 - photoY) / h, frame.width() / w, initial.turn,
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) = reset()

    private fun reset() {
        val photo = photo ?: return
        if (width == 0) return
        val margin = 28 * density
        val w = min(width - 2 * margin, (height - 2 * margin) * aspect)
        val h = w / aspect
        frame.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
        outside.reset()
        outside.fillType = Path.FillType.EVEN_ODD
        outside.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        outside.addRoundRect(frame, 24 * density, 24 * density, Path.Direction.CW)
        val s = max(cover(), w / (initial.width * photo.width))
        place(s, w / 2 - initial.centerX * photo.width * s, h / 2 - initial.centerY * photo.height * s)
    }

    private fun cover(): Float {
        val photo = photo ?: return 1f
        return max(frame.width() / photo.width, frame.height() / photo.height)
    }

    private fun place(scale: Float, x: Float, y: Float) {
        val photo = photo ?: return
        this.scale = scale
        photoX = PhotoStore.clamp(x, frame.width() - photo.width * scale)
        photoY = PhotoStore.clamp(y, frame.height() - photo.height * scale)
        invalidate()
    }

    private fun startEdit() {
        if (edited) return
        edited = true
        onEdit()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (photo == null) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN) edited = false
        pinch.onTouchEvent(event)
        drag.onTouchEvent(event)
        touching = event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL
        invalidate()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val photo = photo ?: return
        photoMatrix.setScale(scale, scale)
        photoMatrix.postTranslate(frame.left + photoX, frame.top + photoY)
        canvas.drawBitmap(photo, photoMatrix, photoPaint)
        canvas.drawPath(outside, shade)
        if (touching) {
            for (i in 1..2) {
                val x = frame.left + frame.width() * i / 3
                val y = frame.top + frame.height() * i / 3
                canvas.drawLine(x, frame.top, x, frame.bottom, grid)
                canvas.drawLine(frame.left, y, frame.right, y, grid)
            }
        }
        canvas.drawRoundRect(frame, 24 * density, 24 * density, border)
    }

    private companion object {
        const val MAX_ZOOM = 8f
    }
}
