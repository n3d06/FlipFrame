package com.flipframe

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.ImageView
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBroadcastPendingResult
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoWidgetTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val prefs = context.getSharedPreferences("photo", Context.MODE_PRIVATE)
    private val manager = AppWidgetManager.getInstance(context)
    private val widget = PhotoWidget()
    private lateinit var ids: IntArray

    @Before
    fun placeWidgets() {
        ids = shadowOf(manager).createWidgets(PhotoWidget::class.java, R.layout.photo_empty, 2)
        waitForWorker()
    }

    private fun waitForWorker() = PhotoWidget.worker.submit {}.get(20, TimeUnit.SECONDS)

    private fun pendingResult(): BroadcastReceiver.PendingResult = ReflectionHelpers.callStaticMethod(
        ShadowBroadcastPendingResult::class.java, "create",
        ClassParameter.from(Int::class.javaPrimitiveType, 0), ClassParameter.from(String::class.java, null),
        ClassParameter.from(Bundle::class.java, null), ClassParameter.from(Boolean::class.javaPrimitiveType, false),
    )

    /** Delivers a broadcast like Android does and tells whether the widget reported it as finished. */
    private fun broadcast(intent: Intent) {
        val result = pendingResult()
        ReflectionHelpers.callInstanceMethod<Unit>(
            BroadcastReceiver::class.java, widget, "setPendingResult",
            ClassParameter.from(BroadcastReceiver.PendingResult::class.java, result),
        )
        widget.onReceive(context, intent)
        waitForWorker()
        assertTrue("finish() was not called", shadowOf(result).future.isDone)
    }

    private fun addPhoto(id: Int): String {
        val key = PhotoStore.add(context, id, Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888))
        PhotoStore.commit(context, id, PhotoStore.keys(context, id).plus(key).associateWith { PhotoStore.Crop.whole(0) })
        return key
    }

    private fun shown(id: Int): ImageView? = shadowOf(manager).getViewFor(id).findViewById(R.id.image)

    private fun resize(id: Int, width: Int, height: Int) = manager.updateAppWidgetOptions(
        id,
        Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, height)
        },
    )

    private fun optionsChanged(id: Int) = Intent(AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, Bundle())

    @Test
    fun oneBrokenWidgetDoesNotStopTheOthers() {
        addPhoto(ids[1])
        prefs.edit().putInt("${ids[0]}.list", 1).commit() // the wrong type, so reading it throws

        broadcast(Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids))

        assertNotNull(shown(ids[1]))
    }

    @Test
    fun repeatedResizesDrawOnlyTheLatestSize() {
        val id = ids[0]
        addPhoto(id)
        PhotoWidget.update(context, id)
        resize(id, 100, 120)
        waitForWorker()
        broadcast(optionsChanged(id))
        val first = shown(id)!!.drawable
        assertEquals(100 to 120, first.intrinsicWidth to first.intrinsicHeight)

        broadcast(optionsChanged(id))
        assertTrue("drawn again for the same size", first === shown(id)!!.drawable)

        resize(id, 80, 90)
        waitForWorker()
        broadcast(optionsChanged(id))
        assertEquals(80 to 90, shown(id)!!.drawable.let { it.intrinsicWidth to it.intrinsicHeight })
    }

    @Test
    fun deletingTheWidgetDeletesItsPhotos() {
        val key = addPhoto(ids[0])
        val other = addPhoto(ids[1])

        broadcast(
            Intent(AppWidgetManager.ACTION_APPWIDGET_DELETED).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, ids[0]),
        )

        assertNull(prefs.getString("${ids[0]}.list", null))
        assertEquals(false, File(context.filesDir, "photo_$key.webp").exists())
        assertEquals(true, File(context.filesDir, "photo_$other.webp").exists())
    }

    @Test
    fun stackCardsAreNumberedInFlipOrder() {
        val keys = List(3) { addPhoto(ids[0]) }
        val factory = Robolectric.buildService(PhotoStackService::class.java).create().get()
            .onGetViewFactory(Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, ids[0]))
        factory.onDataSetChanged()

        // Swiping up shows the previous position, so the photos run backwards from position 0
        val spoken = List(3) { factory.getViewAt(it).apply(context, FrameLayout(context)).contentDescription }
        assertEquals(listOf("Photo 1 of 3", "Photo 3 of 3", "Photo 2 of 3"), spoken)
        assertEquals(listOf(keys[0], keys[2], keys[1]).map { it.hashCode().toLong() }, List(3, factory::getItemId))
    }
}
