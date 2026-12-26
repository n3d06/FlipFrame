package com.flipframe

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.view.DragEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Edits the photos of one widget: add with the system picker (no permission needed), crop, rotate,
 * delete and reorder. Nothing is saved until Done is tapped.
 */
class PhotoEditActivity : Activity() {

    /** The state right before an action. */
    private class Step(val photos: Map<String, PhotoStore.Crop>, val current: String?, val dirty: Boolean)

    private var photos = LinkedHashMap<String, PhotoStore.Crop>() // in flip order
    private var id = AppWidgetManager.INVALID_APPWIDGET_ID
    private var current: String? = null // photo being cropped
    private var moved = false // the open photo was repositioned
    private var dirty = false // there are unsaved changes
    private val pending = ArrayList<Uri>() // picked photos still being read
    private var picking = false // the system picker is open
    private var restored = emptySet<String>() // photos from before the activity was recreated
    private var short = false // no room for the hint and a separate row of tools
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

        arrange(resources.configuration)

        val keys = state?.getStringArrayList(KEYS)
        if (keys != null) {
            restore(state, keys)
        } else {
            for (key in PhotoStore.keys(this, id)) addPhoto(key, PhotoStore.crop(this, key))
        }
        if (photos.isNotEmpty()) {
            val open = if (keys != null) state.getString(CURRENT) else intent.getStringExtra(PhotoWidget.EXTRA_PHOTO)
            select(if (open != null && open in photos) open else photos.keys.first())
        } else if (state == null) {
            pick()
        }
        refresh()
        // Last: the photos already in the list go first
        state?.getStringArrayList(PENDING)?.let { uris -> read(uris.map(Uri::parse)) }
    }

    private fun onClick(button: Int, action: () -> Unit) =
        findViewById<View>(button).setOnClickListener {
            Haptics.click(it)
            action()
        }

    // ---- Survive being recreated, such as when the font size changes or memory runs low

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        val crops = photos.map { (key, crop) -> if (moved && key == current) cropView.crop() else crop }
        out.putStringArrayList(KEYS, ArrayList(photos.keys))
        out.putFloatArray(CROPS, crops.flatMap { listOf(it.centerX, it.centerY, it.width) }.toFloatArray())
        out.putIntArray(TURNS, crops.map { it.turn }.toIntArray())
        out.putString(CURRENT, current)
        out.putBoolean(DIRTY, dirty)
        out.putBoolean(PICKING, picking)
        out.putStringArrayList(PENDING, pending.mapTo(ArrayList()) { it.toString() })
    }

    private fun restore(state: Bundle, keys: List<String>) {
        val crops = state.getFloatArray(CROPS) ?: return
        val turns = state.getIntArray(TURNS) ?: return
        restored = keys.toSet()
        dirty = state.getBoolean(DIRTY)
        picking = state.getBoolean(PICKING)
        keys.forEachIndexed { i, key ->
            addPhoto(key, PhotoStore.Crop(crops[3 * i], crops[3 * i + 1], crops[3 * i + 2], turns[i]))
        }
    }

    // ---- Short windows, such as a phone on its side

    override fun onConfigurationChanged(config: Configuration) {
        super.onConfigurationChanged(config)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
        arrange(config)
        refresh()
    }

    /** A short window hides the hint and moves the tools into the top row, so the photo keeps enough room. */
    private fun arrange(config: Configuration) {
        short = config.screenHeightDp < SHORT
        val beside = short && config.screenWidthDp >= TOOLS_BESIDE // otherwise the buttons would not fit in one row
        val top = findViewById<LinearLayout>(R.id.top)
        val tools = findViewById<LinearLayout>(R.id.tools)
        val hint = findViewById<View>(R.id.hint)
        val done = findViewById<View>(R.id.done)

        top.layoutParams = top.layoutParams.apply { height = dp(if (short) 56 else 72) }
        // Invisible, not gone: it still pushes Done to the end
        findViewById<View>(R.id.title).visibility =
            if (beside && config.screenWidthDp < TITLE_BESIDE) View.INVISIBLE else View.VISIBLE
        val parent = if (beside) top else hint.parent as LinearLayout
        if (tools.parent != parent) {
            (tools.parent as ViewGroup).removeView(tools)
            if (beside) {
                parent.addView(
                    tools, parent.indexOfChild(done),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT),
                )
            } else {
                parent.addView(
                    tools, parent.indexOfChild(hint) + 1,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)),
                )
            }
        }
        for (i in 0 until tools.childCount) margins(tools.getChildAt(i), if (beside) 4 else 14, if (beside) 4 else 14)
        margins(findViewById(R.id.cancel), 12, if (beside) 4 else 12)
        margins(done, if (beside) 4 else 12, 12)
    }

    private fun margins(view: View, start: Int, end: Int) {
        view.layoutParams = (view.layoutParams as ViewGroup.MarginLayoutParams).apply {
            marginStart = dp(start)
            marginEnd = dp(end)
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun resultIntent() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)

    // ---- Add photos

    private fun room() = MAX_PHOTOS - photos.size - pending.size

    private fun showMax() =
        Toast.makeText(this, getString(R.string.photo_max, MAX_PHOTOS), Toast.LENGTH_LONG).show()

    private fun pick() {
        if (picking) return
        val room = room()
        if (room <= 0) {
            showMax()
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
        picking = true
    }

    @Deprecated("The only way in a plain Activity")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        picking = false
        val uris = if (result == RESULT_OK) uris(data) else emptyList()
        if (uris.isEmpty()) {
            if (photos.isEmpty() && !dirty && pending.isEmpty()) finish() // went back without picking anything
            return
        }
        val room = room()
        if (uris.size > room) showMax() // the picker of Android 12 and older has no limit
        read(uris.take(room))
    }

    /** Copies picked photos into the app, then adds them. */
    private fun read(uris: List<Uri>) {
        pending += uris
        var first = true
        for (uri in uris) {
            worker.execute {
                if (isDestroyed && !isFinishing) return@execute // the recreated activity reads it again
                val key = try {
                    PhotoStore.add(this, id, PhotoStore.read(contentResolver, uri))
                } catch (e: IOException) {
                    fail(e)
                } catch (e: SecurityException) {
                    fail(e)
                }
                onUi {
                    pending.remove(uri)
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
        thumb.accessibilityDelegate = moveActions
        thumb.setOnLongClickListener {
            Haptics.grab(it)
            it.startDragAndDrop(null, Thumb.shadow(it), it, 0)
            it.alpha = 0.3f
            true
        }
        showThumb(key)
    }

    private fun showThumb(key: String) {
        load(key, dp(THUMB * 2)) { strip.findViewWithTag<ImageView>(key)?.setImageBitmap(it) }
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
        cropView.isEnabled = false // still shows the previous photo, which must not be moved now
        load(key, PhotoStore.MAX_SIDE) { photo ->
            val crop = photos[key]
            if (key != current || crop == null) return@load // another photo was selected meanwhile
            val (width, height) = PhotoWidget.size(this, id)
            cropView.setPhoto(photo, crop, width.toFloat() / height)
            cropView.isEnabled = true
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
        dirty = true
        takeOut(key)
    }

    private fun takeOut(key: String) {
        val keys = photos.keys.toList()
        val index = keys.indexOf(key)
        photos.remove(key)
        strip.removeView(strip.findViewWithTag(key))
        if (key == current) {
            moved = false
            current = null
            val next = keys.getOrNull(index + 1) ?: keys.getOrNull(index - 1)
            if (next == null) cropView.setPhoto(null, PhotoStore.Crop.whole(0), 1f) else select(next)
        }
        refresh()
    }

    // ---- Reorder

    private fun reorder(event: DragEvent): Boolean {
        val thumb = event.localState as? View ?: return false
        if (thumb.tag as? String !in photos) return true // removed while being dragged, because it cannot be read
        when (event.action) {
            DragEvent.ACTION_DRAG_LOCATION -> {
                val cell = strip.width / (photos.size + 1) // the last cell is the + button
                val target = (event.x.toInt() / cell).coerceIn(0, photos.size - 1)
                if (target != strip.indexOfChild(thumb)) {
                    moveThumb(thumb, target)
                    Haptics.tick(strip)
                }
                val scroll = strip.parent as HorizontalScrollView
                val x = event.x - scroll.scrollX
                if (x < cell / 2f) scroll.smoothScrollBy(-cell, 0)
                else if (x > scroll.width - cell / 2f) scroll.smoothScrollBy(cell, 0)
            }
            DragEvent.ACTION_DRAG_ENDED -> {
                thumb.alpha = 1f
                keepOrder()
            }
        }
        return true
    }

    private fun moveThumb(thumb: View, target: Int) {
        strip.removeView(thumb)
        strip.addView(thumb, target)
    }

    /** Takes over the order of the strip. */
    private fun keepOrder() {
        val order = List(strip.childCount) { strip.getChildAt(it).tag as? String }.filterNotNull()
        if (order == photos.keys.toList()) return
        remember()
        dirty = true
        photos = order.associateWithTo(LinkedHashMap()) { photos.getValue(it) }
        refresh()
    }

    /** Reordering without dragging, for TalkBack. */
    private val moveActions = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            val index = strip.indexOfChild(host)
            if (index > 0) info.addAction(action(R.string.move_earlier))
            if (index < photos.size - 1) info.addAction(action(R.string.move_later))
        }

        override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean = when (action) {
            R.string.move_earlier -> shift(host, -1)
            R.string.move_later -> shift(host, 1)
            else -> super.performAccessibilityAction(host, action, args)
        }

        // The string's resource id doubles as the action id: it is unique and in the range Android allows
        private fun action(label: Int) = AccessibilityAction(label, getString(label))
    }

    private fun shift(thumb: View, by: Int): Boolean {
        val index = strip.indexOfChild(thumb)
        val target = index + by
        if (index < 0 || target !in 0 until photos.size) return false
        // Only the thumbnail that was moved speaks its new position
        for (i in 0 until strip.childCount) {
            strip.getChildAt(i).accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE
        }
        thumb.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        moveThumb(strip.getChildAt(target), index) // moves the neighbor, so this one keeps TalkBack's focus
        Haptics.tick(strip)
        keepOrder()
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
                if (strip.indexOfChild(thumb) != index) moveThumb(thumb, index)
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
        val adding = pending.isNotEmpty()
        Thumb.number(strip)
        for (button in intArrayOf(R.id.rotate, R.id.reset, R.id.remove)) {
            findViewById<View>(button).apply {
                isEnabled = any
                alpha = if (any) 1f else 0.35f
            }
        }
        findViewById<View>(R.id.undo).apply {
            isEnabled = past.isNotEmpty() && !adding
            alpha = if (isEnabled) 1f else 0.35f
        }
        findViewById<View>(R.id.loading).visibility = if (adding) View.VISIBLE else View.GONE
        findViewById<View>(R.id.none).visibility = if (any || adding) View.GONE else View.VISIBLE
        findViewById<View>(R.id.done).isEnabled = !adding
        findViewById<TextView>(R.id.hint).apply {
            visibility = if (short) View.GONE else if (any) View.VISIBLE else View.INVISIBLE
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
            try {
                PhotoStore.commit(this, id, result)
            } catch (e: IOException) {
                Log.w("PhotoEdit", "Cannot save", e)
                onUi {
                    Toast.makeText(this, R.string.photo_save_error, Toast.LENGTH_LONG).show()
                    refresh() // Done can be tapped again
                }
                return@execute
            }
            PhotoWidget.update(applicationContext, id)
            onUi {
                setResult(RESULT_OK, resultIntent())
                finish()
            }
        }
    }

    private fun load(key: String, maxSide: Int, show: (Bitmap) -> Unit) {
        val turn = photos.getValue(key).turn
        worker.execute {
            if (isDestroyed) return@execute
            try {
                val photo = PhotoStore.load(this, key, maxSide, turn)
                onUi { if (photos[key]?.turn == turn) show(photo) } // not rotated again or deleted meanwhile
            } catch (e: IOException) {
                Log.w("PhotoEdit", "Cannot read photo $key", e)
                onUi { if (key in photos) unreadable(key) }
            }
        }
    }

    private fun unreadable(key: String) {
        Toast.makeText(this, R.string.photo_error, Toast.LENGTH_LONG).show()
        if (key in restored) {
            takeOut(key)
        } else if (key == current) {
            cropView.setPhoto(null, photos.getValue(key), 1f) // rather than leaving the previous photo there
        }
    }

    /** The work outlives the activity, but there is nothing left to show then. */
    private fun onUi(action: () -> Unit) = runOnUiThread { if (!isDestroyed) action() }

    private fun fail(e: Exception): Nothing? {
        Log.w("PhotoEdit", "Photo error", e)
        onUi { Toast.makeText(this, R.string.photo_error, Toast.LENGTH_LONG).show() }
        return null
    }

    override fun onDestroy() {
        // Left without Done: drop the photos that were just added. When only being recreated they are still needed.
        if (isFinishing && id != AppWidgetManager.INVALID_APPWIDGET_ID) {
            worker.execute { PhotoStore.prune(applicationContext, id) }
        }
        super.onDestroy()
    }

    private companion object {
        const val PICK = 1
        const val MAX_PHOTOS = 10
        const val MAX_STEPS = 50
        const val THUMB = 56

        // Window sizes in dp
        const val SHORT = 480
        const val TOOLS_BESIDE = 360
        const val TITLE_BESIDE = 600

        // Saved state
        const val KEYS = "keys"
        const val CROPS = "crops"
        const val TURNS = "turns"
        const val CURRENT = "current"
        const val DIRTY = "dirty"
        const val PICKING = "picking"
        const val PENDING = "pending"

        /**
         * Shared by all editors and never shut down, so work can always be queued. One thread keeps the order, even
         * after the activity is recreated: photos still being read are done before the prune that may delete them.
         */
        val worker = ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, LinkedBlockingQueue()).apply {
            allowCoreThreadTimeOut(true)
        }
    }
}
