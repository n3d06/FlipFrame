package com.flipframe

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.util.AttributeSet
import android.util.SparseArray
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.animation.DecelerateInterpolator
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/** Photo viewer: swipe to change photo, pinch or double tap to zoom, twist to rotate, drag vertically to close. */
class PhotoPager(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    interface Listener {
        /** This photo is needed; call [setPhoto] once it is loaded. */
        fun onNeedPhoto(index: Int)
        fun onPageChanged(index: Int)
        fun onTap()

        /** Vertical drag: 0 is at rest, 1 is fully gone. */
        fun onDrag(progress: Float)
        fun onDismiss()
    }

    /** What the current gesture does; chosen once, then kept. */
    private enum class Mode { NONE, PAN, PAGE, DROP }

    var index = 0
        private set

    private val density = resources.displayMetrics.density
    private val closeSpeed = 1000 * density // only a firm fling closes
    private val gap = 16 * density
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val photos = SparseArray<Bitmap>()
    private val glide = OverScroller(context)
    private val gestures = GestureDetector(context, Gestures())
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            if (mode != Mode.PAN) return false
            val next = (zoom * d.scaleFactor).coerceIn(0.7f, MAX_ZOOM)
            if (next == MAX_ZOOM && zoom < MAX_ZOOM) Haptics.tick(this@PhotoPager) // reached the limit
            zoomTo(next, d.focusX, d.focusY)
            return true
        }
    }).apply { isQuickScaleEnabled = false } // double tap already zooms

    private lateinit var listener: Listener
    private var count = 0
    private var dropY = 0f // offset while dragging to close
    private var pageX = 0f // offset while swiping to another photo
    private var zoom = 1f // 1 = fits the screen
    private var panX = 0f
    private var panY = 0f
    private var angle = 0f
    private var running: ValueAnimator? = null
    private var mode = Mode.NONE
    private var flung = false
    private var rotating = false
    private var fingerAngle = 0f

    fun start(count: Int, index: Int, listener: Listener) {
        this.count = count
        this.index = index
        this.listener = listener
        describe()
        loadAround()
    }

    fun setPhoto(i: Int, photo: Bitmap) {
        if (abs(i - index) > 1) return // already swiped far away
        photo.setHasMipMap(true)
        photos.put(i, photo)
        invalidate()
    }

    fun goTo(target: Int) {
        finishAnimation()
        if (target != index) Haptics.tick(this)
        when (abs(target - index)) {
            0 -> return
            1 -> slide(target - index)
            else -> show(target)
        }
    }

    fun rotate() {
        finishAnimation()
        animateTo(1f, 0f, 0f, quarter(angle) + 90)
    }

    private fun loadAround() {
        for (i in photos.size() - 1 downTo 0) {
            if (abs(photos.keyAt(i) - index) > 1) photos.removeAt(i)
        }
        for (i in intArrayOf(index, index + 1, index - 1)) {
            if (i in 0 until count && photos[i] == null) listener.onNeedPhoto(i)
        }
    }

    // ---- TalkBack

    /** The view is a live region (see photo_view.xml), so a new position is also spoken. */
    private fun describe() {
        contentDescription = context.getString(R.string.photo_of, index + 1, count)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isScrollable = count > 1
        if (index < count - 1) info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (index > 0) info.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean = when (action) {
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> step(1)
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> step(-1)
        else -> super.performAccessibilityAction(action, arguments)
    }

    private fun step(by: Int): Boolean {
        finishAnimation() // it may still be about to change the index
        if (index + by !in 0 until count) return false
        goTo(index + by)
        return true
    }

    // ---- Drawing

    override fun onDraw(canvas: Canvas) {
        for (i in index - 1..index + 1) {
            val photo: Bitmap = photos[i] ?: continue
            val x = (i - index) * (width + gap) + pageX
            if (abs(x) >= width + gap) continue
            canvas.save()
            if (i == index) {
                canvas.translate(width / 2f + x + panX, height / 2f + panY + dropY)
                canvas.rotate(angle)
                val scale = fit(photo, angle) * zoom * (1 - 0.3f * dropProgress()) // shrinks as it is dragged
                canvas.scale(scale, scale)
            } else {
                canvas.translate(width / 2f + x, height / 2f)
                val scale = fit(photo, 0f)
                canvas.scale(scale, scale)
            }
            canvas.drawBitmap(photo, -photo.width / 2f, -photo.height / 2f, paint)
            canvas.restore()
        }
    }

    private fun dropProgress() = min(1f, abs(dropY) / (height * 0.6f))

    private fun farEnough() = abs(dropY) > height / 6f

    private fun drop(y: Float) {
        dropY = y
        listener.onDrag(dropProgress())
    }

    private fun turnedWidth(photo: Bitmap, angle: Float): Float {
        val a = Math.toRadians(angle.toDouble())
        return (photo.width * abs(cos(a)) + photo.height * abs(sin(a))).toFloat()
    }

    private fun turnedHeight(photo: Bitmap, angle: Float) = turnedWidth(photo, angle + 90)

    private fun fit(photo: Bitmap, angle: Float) =
        min(width / turnedWidth(photo, angle), height / turnedHeight(photo, angle))

    private fun maxPanX(zoom: Float): Float {
        val photo: Bitmap = photos[index] ?: return 0f
        return max(0f, (turnedWidth(photo, angle) * fit(photo, angle) * zoom - width) / 2)
    }

    private fun maxPanY(zoom: Float): Float {
        val photo: Bitmap = photos[index] ?: return 0f
        return max(0f, (turnedHeight(photo, angle) * fit(photo, angle) * zoom - height) / 2)
    }

    private fun limit(value: Float, most: Float) = value.coerceIn(-most, most)

    private fun quarter(angle: Float) = (angle / 90).roundToInt() * 90f

    private fun zoomedPan(pan: Float, focus: Float, size: Int, next: Float): Float {
        val f = focus - size / 2f
        return f - (f - pan) * next / zoom
    }

    private fun zoomTo(next: Float, focusX: Float, focusY: Float) {
        panX = limit(zoomedPan(panX, focusX, width, next), maxPanX(next))
        panY = limit(zoomedPan(panY, focusY, height, next), maxPanY(next))
        zoom = next
        invalidate()
    }

    // ---- Touch

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            finishAnimation()
            glide.forceFinished(true)
            flung = false
            rotating = false
            mode = Mode.NONE
        } else if (action == MotionEvent.ACTION_POINTER_DOWN && mode == Mode.NONE) {
            mode = Mode.PAN // two fingers: zoom, rotate, move
        }
        pinch.onTouchEvent(event)
        turn(event, action)
        gestures.onTouchEvent(event)
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) settle()
        return true
    }

    private fun turn(event: MotionEvent, action: Int) {
        if (event.pointerCount != 2 || mode != Mode.PAN) return
        val now = Math.toDegrees(
            atan2((event.getY(1) - event.getY(0)).toDouble(), (event.getX(1) - event.getX(0)).toDouble()),
        ).toFloat()
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            rotating = false
            fingerAngle = now
        } else if (action == MotionEvent.ACTION_MOVE) {
            val delta = (now - fingerAngle + 540) % 360 - 180
            if (!rotating && abs(delta) < ROTATE_START) return
            if (rotating) angle += delta
            rotating = true
            fingerAngle = now
            panX = limit(panX, maxPanX(zoom))
            panY = limit(panY, maxPanY(zoom))
            invalidate()
        }
    }

    private inner class Gestures : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (mode == Mode.NONE) mode = choose(dx, dy)
            when (mode) {
                Mode.PAN -> {
                    panX = limit(panX - dx, maxPanX(zoom))
                    panY = limit(panY - dy, maxPanY(zoom))
                }
                Mode.PAGE -> {
                    val end = (index == 0 && pageX - dx > 0) || (index == count - 1 && pageX - dx < 0)
                    pageX -= if (end) dx * 0.35f else dx // resist at the first and last photo
                }
                else -> {
                    val before = farEnough()
                    drop(dropY - dy)
                    if (farEnough() != before) Haptics.tick(this@PhotoPager) // crossed the point where letting go closes
                }
            }
            invalidate()
            return true
        }

        private fun choose(dx: Float, dy: Float): Mode {
            val sideways = abs(dx) > abs(dy)
            if (zoom <= 1.01f) return if (sideways) Mode.PAGE else Mode.DROP
            // While zoomed in, only change photo when dragging past the edge
            val atEdge = abs(panX - dx) > maxPanX(zoom) + 0.5f
            return if (sideways && atEdge) Mode.PAGE else Mode.PAN
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            when (mode) {
                Mode.PAN -> if (zoom > 1.01f && !rotating) {
                    val maxX = maxPanX(zoom).roundToInt()
                    val maxY = maxPanY(zoom).roundToInt()
                    glide.fling(
                        panX.roundToInt(), panY.roundToInt(), vx.roundToInt(), vy.roundToInt(),
                        -maxX, maxX, -maxY, maxY,
                    )
                    postInvalidateOnAnimation()
                }
                Mode.PAGE -> flung = pageX * vx > 0
                Mode.DROP -> flung = dropY * vy > 0 && abs(vy) > closeSpeed
                Mode.NONE -> Unit
            }
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            Haptics.click(this@PhotoPager)
            if (zoom > 1.01f) {
                animateTo(1f, 0f, 0f, angle)
            } else {
                animateTo(
                    DOUBLE_TAP_ZOOM,
                    limit(zoomedPan(panX, e.x, width, DOUBLE_TAP_ZOOM), maxPanX(DOUBLE_TAP_ZOOM)),
                    limit(zoomedPan(panY, e.y, height, DOUBLE_TAP_ZOOM), maxPanY(DOUBLE_TAP_ZOOM)),
                    angle,
                )
            }
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            listener.onTap()
            return true
        }
    }

    override fun computeScroll() {
        if (glide.computeScrollOffset()) {
            panX = glide.currX.toFloat()
            panY = glide.currY.toFloat()
            postInvalidateOnAnimation()
        }
    }

    /** Finger up: change photo or spring back, and snap the rotation to a multiple of 90°. */
    private fun settle() {
        if (dropY != 0f) {
            val from = dropY
            val leave = flung || farEnough()
            val to = if (leave) sign(from) * height else 0f
            play(if (leave) 180 else 220, { drop(from + (to - from) * it) }) { if (leave) listener.onDismiss() }
        } else if (pageX != 0f) {
            val step = if (flung || abs(pageX) > width / 4f) (if (pageX < 0) 1 else -1) else 0
            val turn = step != 0 && index + step in 0 until count
            if (turn) Haptics.tick(this)
            slide(if (turn) step else 0)
        } else if (rotating) {
            Haptics.tick(this)
            animateTo(1f, 0f, 0f, quarter(angle))
        } else if (zoom < 1) {
            animateTo(1f, 0f, 0f, angle)
        }
    }

    private fun slide(step: Int) {
        val from = pageX
        val to = -step * (width + gap)
        play(220, { pageX = from + (to - from) * it }) {
            pageX = 0f
            if (step != 0) show(index + step)
        }
    }

    private fun show(target: Int) {
        index = target
        zoom = 1f
        panX = 0f
        panY = 0f
        angle = 0f
        describe()
        loadAround()
        listener.onPageChanged(index)
        invalidate()
    }

    private fun animateTo(toZoom: Float, toX: Float, toY: Float, toAngle: Float) {
        val z = zoom
        val x = panX
        val y = panY
        val a = angle
        play(250, {
            zoom = z + (toZoom - z) * it
            panX = x + (toX - x) * it
            panY = y + (toY - y) * it
            angle = a + (toAngle - a) * it
        }) { angle %= 360 }
    }

    private fun play(duration: Long, step: (Float) -> Unit, end: () -> Unit) {
        finishAnimation()
        glide.forceFinished(true)
        running = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener {
                step(it.animatedValue as Float)
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) {
                    running = null
                    end()
                    invalidate()
                }
            })
            start()
        }
    }

    private fun finishAnimation() {
        running?.end()
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        finishAnimation()
        zoom = 1f
        panX = 0f
        panY = 0f
        pageX = 0f
    }

    private companion object {
        const val MAX_ZOOM = 6f
        const val DOUBLE_TAP_ZOOM = 2.5f
        const val ROTATE_START = 12f // degrees, so a pinch does not rotate by accident
    }
}
