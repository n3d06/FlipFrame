package com.flipframe

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/** Shows the widget's photos below the status bar. Tap once to hide or show the buttons. */
class PhotoViewActivity : Activity(), PhotoPager.Listener {

    private val worker = Executors.newSingleThreadExecutor()
    private var keys = emptyList<String>()
    private var controlsShown = true
    private lateinit var pager: PhotoPager
    private lateinit var backdrop: View
    private lateinit var controls: View
    private lateinit var strip: LinearLayout

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        keys = PhotoStore.keys(this, id)
        if (keys.isEmpty()) {
            finish()
            return
        }
        setContentView(R.layout.photo_view)
        pager = findViewById(R.id.pager)
        backdrop = findViewById(R.id.backdrop)
        controls = findViewById(R.id.controls)
        strip = findViewById(R.id.thumbs)
        keepClearOfBars()
        findViewById<View>(R.id.close).setOnClickListener {
            Haptics.click(it)
            finish()
        }
        findViewById<View>(R.id.rotate).setOnClickListener {
            Haptics.click(it)
            pager.rotate()
        }
        findViewById<View>(R.id.edit).setOnClickListener {
            Haptics.click(it)
            val edit = PhotoWidget.intent(this, PhotoEditActivity::class.java, id)
                .setFlags(0) // same task, so finishing the edit returns here
                .putExtra(PhotoWidget.EXTRA_PHOTO, keys[pager.index])
            startActivityForResult(edit, EDIT)
        }

        // Recreated, such as after an edit: stay on the photo being viewed, if it still exists
        val viewed = state?.getString(PhotoWidget.EXTRA_PHOTO)?.takeIf { it in keys }
        val first = max(0, keys.indexOf(viewed ?: intent.getStringExtra(PhotoWidget.EXTRA_PHOTO)))
        pager.start(keys.size, first, this)
        if (keys.size > 1) keys.indices.forEach(::addThumb)
        Thumb.number(strip)
        onPageChanged(first)
    }

    private fun addThumb(index: Int) {
        val thumb = Thumb.add(strip, keys[index], index, THUMB)
        thumb.setOnClickListener { pager.goTo(index) }
        val side = (THUMB * 2 * resources.displayMetrics.density).roundToInt()
        load(keys[index], side, thumb::setImageBitmap)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        if (keys.isNotEmpty()) out.putString(PhotoWidget.EXTRA_PHOTO, keys[pager.index])
    }

    /** Photos and buttons never cover the status bar; the bottom buttons avoid the navigation bar. */
    @Suppress("DEPRECATION") // branch for Android 10 and older
    private fun keepClearOfBars() {
        val content = findViewById<View>(R.id.content)
        val bottom = findViewById<View>(R.id.bottom)
        content.setOnApplyWindowInsetsListener { _, insets ->
            val below: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                content.setPadding(bars.left, bars.top, bars.right, 0)
                below = bars.bottom
            } else {
                content.setPadding(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, 0,
                )
                below = insets.systemWindowInsetBottom
            }
            bottom.setPadding(0, bottom.paddingTop, 0, below)
            insets
        }
    }

    @Deprecated("The only way in a plain Activity")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (request == EDIT && result == RESULT_OK) recreate() // the list of photos may have changed
    }

    private fun load(key: String, maxSide: Int, show: (Bitmap) -> Unit, failed: () -> Unit = {}) {
        if (worker.isShutdown) return // the pager's last animation can end after onDestroy
        worker.execute {
            try {
                val photo = PhotoStore.load(this, key, maxSide)
                runOnUiThread { if (!isDestroyed) show(photo) }
            } catch (e: IOException) {
                Log.w("PhotoView", "Cannot read photo $key", e)
                runOnUiThread { if (!isDestroyed) failed() }
            }
        }
    }

    override fun onNeedPhoto(index: Int) = load(
        keys[index], PhotoStore.MAX_SIDE, { pager.setPhoto(index, it) },
    ) {
        // Neighbors are loaded early; the pager asks again, and this shows, once such a photo is on screen
        if (index == pager.index) Toast.makeText(this, R.string.photo_error, Toast.LENGTH_LONG).show()
    }

    override fun onPageChanged(index: Int) {
        findViewById<TextView>(R.id.counter).apply {
            text = getString(R.string.photo_counter, index + 1, keys.size)
            visibility = if (keys.size > 1) View.VISIBLE else View.INVISIBLE
        }
        Thumb.select(strip, keys[index])
    }

    override fun onTap() {
        controlsShown = !controlsShown
        if (controlsShown) controls.visibility = View.VISIBLE
        controls.animate().alpha(if (controlsShown) 1f else 0f).setDuration(180).withEndAction {
            controls.visibility = if (controlsShown) View.VISIBLE else View.INVISIBLE
        }
    }

    override fun onDrag(progress: Float) {
        backdrop.alpha = 1 - progress
        if (controlsShown) controls.alpha = max(0f, 1 - progress * 4)
    }

    override fun onDismiss() {
        finish()
        @Suppress("DEPRECATION") // the replacement only exists since Android 14
        overridePendingTransition(0, 0) // the photo has already slid out
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private companion object {
        const val EDIT = 1
        const val THUMB = 48
    }
}
