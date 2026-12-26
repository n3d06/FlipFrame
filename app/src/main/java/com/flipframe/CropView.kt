package com.flipframe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Bundle
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import kotlin.math.abs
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
    private var changed = false // the user moved this photo since setPhoto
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
        changed = false
        edited = false // a gesture still going on now edits the new photo
        reset()
        invalidate()
    }

    fun crop(): PhotoStore.Crop {
        val photo = photo ?: return initial
        if (frame.isEmpty) return initial // not laid out yet
        val w = photo.width * scale
        val h = photo.height * scale
        return PhotoStore.Crop(
            (frame.width() / 2 - photoX) / w, (frame.height() / 2 - photoY) / h, frame.width() / w, initial.turn,
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        if (changed) initial = crop() // still measured with the old frame
        reset()
    }

    private fun reset() {
        val photo = photo ?: return
        if (width == 0 || height == 0) return
        val margin = min(28 * density, min(width, height) / 10f) // a small window keeps most of its room for the photo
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
        changed = true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (photo == null || !isEnabled) {
            touching = false
            invalidate()
            return false
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) edited = false
        pinch.onTouchEvent(event)
        drag.onTouchEvent(event)
        touching = event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL
        invalidate()
        return true
    }

    // ---- TalkBack

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (photo == null || !isEnabled) return
        // The string's resource id doubles as the action id: it is unique and in the range Android allows
        for (label in intArrayOf(
            R.string.zoom_in, R.string.zoom_out,
            R.string.move_left, R.string.move_right, R.string.move_up, R.string.move_down,
        )) info.addAction(AccessibilityAction(label, context.getString(label)))
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean = when (action) {
        R.string.zoom_in -> nudge(ZOOM_STEP, 0f, 0f)
        R.string.zoom_out -> nudge(1 / ZOOM_STEP, 0f, 0f)
        R.string.move_left -> nudge(1f, -MOVE_STEP, 0f)
        R.string.move_right -> nudge(1f, MOVE_STEP, 0f)
        R.string.move_up -> nudge(1f, 0f, -MOVE_STEP)
        R.string.move_down -> nudge(1f, 0f, MOVE_STEP)
        else -> super.performAccessibilityAction(action, arguments)
    }

    /** Zooms around the center and moves the photo by a fraction of the frame. False if it is already at the limit. */
    private fun nudge(zoom: Float, dx: Float, dy: Float): Boolean {
        val photo = photo ?: return false
        if (!isEnabled || frame.isEmpty) return false
        val cover = cover()
        val next = if (zoom == 1f) scale else (scale * zoom).coerceIn(cover, cover * MAX_ZOOM)
        val k = next / scale
        val halfW = frame.width() / 2
        val halfH = frame.height() / 2
        val x = PhotoStore.clamp(
            halfW - (halfW - photoX) * k + dx * frame.width(), frame.width() - photo.width * next,
        )
        val y = PhotoStore.clamp(
            halfH - (halfH - photoY) * k + dy * frame.height(), frame.height() - photo.height * next,
        )
        if (abs(k - 1) < 0.001f && abs(x - photoX) < 0.5f && abs(y - photoY) < 0.5f) return false // no empty undo step
        edited = false // every action is its own step
        startEdit()
        place(next, x, y)
        Haptics.tick(this)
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
        const val ZOOM_STEP = 1.25f
        const val MOVE_STEP = 0.1f // of the frame
    }
}
