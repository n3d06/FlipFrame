package com.flipframe

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.view.DragEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Edits the photos of one widget: add with the system picker (no permission needed), crop, rotate,
 * delete and reorder. Nothing is saved until Done is tapped.
 */
class PhotoEditActivity : Activity() {

    /** The state right before an action. */
    private class Step(val photos: Map<String, PhotoStore.Crop>, val current: String?, val dirty: Boolean)

    private val worker = Executors.newSingleThreadExecutor()
    private var photos = LinkedHashMap<String, PhotoStore.Crop>() // in flip order
    private var id = AppWidgetManager.INVALID_APPWIDGET_ID
    private var current: String? = null // photo being cropped
    private var moved = false // the open photo was repositioned
    private var dirty = false // there are unsaved changes
    private var adding = 0 // photos still being read
    private val past = ArrayDeque<Step>() // undo history, latest last
    private lateinit var cropView: CropView
    private lateinit var strip: LinearLayout

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        setResult(RESULT_CANCELED, resultIntent())
        setContentView(R.layout.photo_edit)
        cropView = findViewById(R.id.crop)
        cropView.onEdit = {
            remember()
            moved = true
            dirty = true
        }
        strip = findViewById(R.id.thumbs)
        strip.setOnDragListener { _, event -> reorder(event) }
        onClick(R.id.cancel) { leave() }
        findViewById<View>(R.id.done).setOnClickListener {
            Haptics.confirm(it)
            save()
        }
        onClick(R.id.add) { pick() }
        onClick(R.id.undo) { undo() }
        onClick(R.id.rotate) { photos[current]?.let { replaceCrop(it.turn + 1) } }
        onClick(R.id.reset) { replaceCrop(0) }
        onClick(R.id.remove) { remove() }
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { leave() }
        }

        for (key in PhotoStore.keys(this, id)) addPhoto(key, PhotoStore.crop(this, key))
        if (photos.isNotEmpty()) {
            val tapped = intent.getStringExtra(PhotoWidget.EXTRA_PHOTO)
            select(if (tapped != null && tapped in photos) tapped else photos.keys.first())
        } else if (state == null) {
            pick()
        }
        refresh()
    }

    private fun onClick(button: Int, action: () -> Unit) =
        findViewById<View>(button).setOnClickListener {
            Haptics.click(it)
            action()
        }

    private fun resultIntent() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)

    // ---- Add photos

    private fun room() = MAX_PHOTOS - photos.size - adding

    private fun pick() {
        val room = room()
        if (room <= 0) {
            Toast.makeText(this, getString(R.string.photo_max, MAX_PHOTOS), Toast.LENGTH_LONG).show()
            return
        }
        val pick = if (Build.VERSION.SDK_INT >= 33) {
            Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                if (room > 1) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, room) // only accepts 2 or more
            }
        } else {
            Intent(Intent.ACTION_GET_CONTENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(pick.setType("image/*"), PICK)
    }

    @Deprecated("The only way in a plain Activity")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val uris = if (result == RESULT_OK) uris(data) else emptyList()
        if (uris.isEmpty()) {
            if (photos.isEmpty() && !dirty) finish() // went back without picking anything
            return
        }
        var first = true
        for (uri in uris.take(room())) {
            adding++
            worker.execute {
                val key = try {
                    PhotoStore.add(this, id, PhotoStore.read(contentResolver, uri))
                } catch (e: IOException) {
                    fail(e)
                } catch (e: SecurityException) {
                    fail(e)
                }
                runOnUiThread {
                    adding--
                    if (key != null) {
                        if (first) remember() // one batch is one step
                        dirty = true
                        addPhoto(key, PhotoStore.Crop.whole(0))
                        if (first) select(key)
                        first = false
                    }
                    refresh()
                }
            }
        }
        refresh()
    }

    private fun uris(data: Intent?): List<Uri> {
        val clip = data?.clipData ?: return listOfNotNull(data?.data)
        return List(clip.itemCount) { clip.getItemAt(it).uri }
    }

    private fun addPhoto(key: String, crop: PhotoStore.Crop) {
        photos[key] = crop
        addThumb(key, photos.size - 1)
    }

    private fun addThumb(key: String, position: Int) {
        val thumb = Thumb.add(strip, key, position, THUMB)
        thumb.setOnClickListener {
            if (key != current) Haptics.tick(it)
            select(key)
        }
        thumb.setOnLongClickListener {
            Haptics.grab(it)
            it.startDragAndDrop(null, Thumb.shadow(it), it, 0)
            it.alpha = 0.3f
            true
        }
        showThumb(key)
    }

    private fun showThumb(key: String) {
        val side = (THUMB * 2 * resources.displayMetrics.density).roundToInt()
        load(key, side) { strip.findViewWithTag<ImageView>(key)?.setImageBitmap(it) }
    }

    // ---- Crop, rotate, delete

    private fun select(key: String) {
        if (key == current) return
        keepCrop()
        current = key
        Thumb.select(strip, key)
        open(key)
    }

    private fun open(key: String) {
        moved = false
        load(key, PhotoStore.MAX_SIDE) { photo ->
            val crop = photos[key]
            if (key != current || crop == null) return@load // another photo was selected meanwhile
            val (width, height) = PhotoWidget.size(this, id)
            cropView.setPhoto(photo, crop, width.toFloat() / height)
        }
    }

    /** Stores the current crop; an untouched photo keeps its exact old values. */
    private fun keepCrop() {
        val key = current
        if (moved && key != null && key in photos) photos[key] = cropView.crop()
        moved = false
    }

    private fun replaceCrop(turn: Int) {
        val key = current ?: return
        remember()
        photos[key] = PhotoStore.Crop.whole(turn % 4)
        dirty = true
        open(key)
        showThumb(key)
    }

    private fun remove() {
        val key = current ?: return
        remember()
        val keys = photos.keys.toList()
        val index = keys.indexOf(key)
        photos.remove(key)
        strip.removeView(strip.findViewWithTag(key))
        dirty = true
        moved = false
        current = null
        val next = keys.getOrNull(index + 1) ?: keys.getOrNull(index - 1)
        if (next == null) cropView.setPhoto(null, PhotoStore.Crop.whole(0), 1f) else select(next)
        refresh()
    }

    // ---- Reorder

    private fun reorder(event: DragEvent): Boolean {
        val thumb = event.localState as? View ?: return false
        when (event.action) {
            DragEvent.ACTION_DRAG_LOCATION -> {
                val cell = strip.width / (photos.size + 1) // the last cell is the + button
                val target = (event.x.toInt() / cell).coerceIn(0, photos.size - 1)
                if (target != strip.indexOfChild(thumb)) {
                    strip.removeView(thumb)
                    strip.addView(thumb, target)
                    Haptics.tick(strip)
                }
                val scroll = strip.parent as HorizontalScrollView
                val x = event.x - scroll.scrollX
                if (x < cell / 2f) scroll.smoothScrollBy(-cell, 0)
                else if (x > scroll.width - cell / 2f) scroll.smoothScrollBy(cell, 0)
            }
            DragEvent.ACTION_DRAG_ENDED -> {
                thumb.alpha = 1f
                val order = List(strip.childCount) { strip.getChildAt(it).tag as? String }.filterNotNull()
                if (order != photos.keys.toList()) {
                    remember()
                    dirty = true
                    photos = order.associateWithTo(LinkedHashMap()) { photos.getValue(it) }
                }
            }
        }
        return true
    }

    // ---- Undo

    /** Call right before every action. Deleted photos stay on disk until saving, so they can come back. */
    private fun remember() {
        keepCrop()
        past.addLast(Step(LinkedHashMap(photos), current, dirty))
        if (past.size > MAX_STEPS) past.removeFirst()
        refresh()
    }

    private fun undo() {
        val step = past.removeLastOrNull() ?: return
        val before = photos
        photos = LinkedHashMap(step.photos)
        dirty = step.dirty
        moved = false
        for (key in before.keys - photos.keys) strip.removeView(strip.findViewWithTag(key))
        photos.keys.forEachIndexed { index, key ->
            val thumb: View? = strip.findViewWithTag(key)
            if (thumb == null) {
                addThumb(key, index)
            } else {
                if (strip.indexOfChild(thumb) != index) {
                    strip.removeView(thumb)
                    strip.addView(thumb, index)
                }
                if (before[key]?.turn != photos[key]?.turn) showThumb(key)
            }
        }
        current = null
        if (step.current != null) select(step.current) else cropView.setPhoto(null, PhotoStore.Crop.whole(0), 1f)
        refresh()
    }

    // ---- Save or discard

    private fun refresh() {
        val any = photos.isNotEmpty()
        for (button in intArrayOf(R.id.rotate, R.id.reset, R.id.remove)) {
            findViewById<View>(button).apply {
                isEnabled = any
                alpha = if (any) 1f else 0.35f
            }
        }
        findViewById<View>(R.id.undo).apply {
            isEnabled = past.isNotEmpty() && adding == 0
            alpha = if (isEnabled) 1f else 0.35f
        }
        findViewById<View>(R.id.loading).visibility = if (adding > 0) View.VISIBLE else View.GONE
        findViewById<View>(R.id.none).visibility = if (any || adding > 0) View.GONE else View.VISIBLE
        findViewById<View>(R.id.done).isEnabled = adding == 0
        findViewById<TextView>(R.id.hint).apply {
            visibility = if (any) View.VISIBLE else View.INVISIBLE
            text = listOfNotNull(
                getString(R.string.photo_hint),
                if (photos.size > 1) getString(R.string.photo_hint_order) else null,
            ).joinToString("\n")
        }
    }

    private fun leave() {
        if (!dirty) {
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.photo_discard)
            .setPositiveButton(R.string.photo_discard_yes) { _, _ -> finish() }
            .setNegativeButton(R.string.photo_discard_no, null)
            .show()
    }

    @SuppressLint("GestureBackNavigation") // only for Android 12 and older; newer versions use the callback in onCreate
    @Deprecated("Newer versions use the callback in onCreate")
    override fun onBackPressed() = leave()

    private fun save() {
        keepCrop()
        findViewById<View>(R.id.done).isEnabled = false
        val result = LinkedHashMap(photos)
        worker.execute {
            PhotoStore.commit(this, id, result)
            PhotoWidget.update(applicationContext, id)
            runOnUiThread {
                setResult(RESULT_OK, resultIntent())
                finish()
            }
        }
    }

    private fun load(key: String, maxSide: Int, show: (Bitmap) -> Unit) {
        val turn = photos.getValue(key).turn
        worker.execute {
            try {
                val photo = PhotoStore.load(this, key, maxSide, turn)
                runOnUiThread { if (photos[key]?.turn == turn) show(photo) } // not rotated again or deleted meanwhile
            } catch (e: IOException) {
                fail(e)
            }
        }
    }

    private fun fail(e: Exception): Nothing? {
        Log.w("PhotoEdit", "Photo error", e)
        runOnUiThread { Toast.makeText(this, R.string.photo_error, Toast.LENGTH_LONG).show() }
        return null
    }

    override fun onDestroy() {
        // Left without Done: drop the photos that were just added
        if (isFinishing && id != AppWidgetManager.INVALID_APPWIDGET_ID) {
            worker.execute { PhotoStore.prune(applicationContext, id) }
        }
        worker.shutdown()
        super.onDestroy()
    }

    private companion object {
        const val PICK = 1
        const val MAX_PHOTOS = 10
        const val MAX_STEPS = 50
        const val THUMB = 56
    }
}
