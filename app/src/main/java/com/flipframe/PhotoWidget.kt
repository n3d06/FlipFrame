package com.flipframe

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.RemoteViews
import androidx.annotation.WorkerThread
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** One photo, or a stack to flip by swiping up and down. Only redrawn when photos or size change, or on boot. */
open class PhotoWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        inBackground(ids) { update(context, it) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        inBackground(intArrayOf(id)) { resize(context, it) }

    override fun onDeleted(context: Context, ids: IntArray) {
        inBackground(ids) { PhotoStore.deleteAll(context, it) }
    }

    /** Decoding photos would block the main thread. goAsync keeps the process alive until the work is done. */
    private fun inBackground(ids: IntArray, work: (Int) -> Unit) {
        val pending: PendingResult? = goAsync() // null when not called by a broadcast
        worker.execute {
            try {
                for (id in ids) {
                    try {
                        work(id)
                    } catch (e: Exception) {
                        Log.e("PhotoWidget", "Cannot update widget $id", e) // the others still get their turn
                    }
                }
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        const val EXTRA_PHOTO = "photo"
        const val RADIUS = 24
        private const val DEFAULT_SIZE = 160

        private val STACKS = intArrayOf(
            R.layout.photo_stack_0, R.layout.photo_stack_1, R.layout.photo_stack_2, R.layout.photo_stack_3,
            R.layout.photo_stack_4, R.layout.photo_stack_5, R.layout.photo_stack_6, R.layout.photo_stack_7,
        )

        /** Shared by all widget types, so their work never overlaps. */
        internal val worker: ExecutorService = Executors.newSingleThreadExecutor()

        /** The size and density each widget was last drawn for. */
        private val drawn = HashMap<Int, Pair<Pair<Int, Int>, Int>>()

        private fun look(context: Context, id: Int) = size(context, id) to context.resources.displayMetrics.densityDpi

        /**
         * Android delivers the steps of a resize one by one, each after the previous is finished. The first already
         * draws the latest size, so the rest have nothing left to do.
         */
        @Synchronized
        private fun resize(context: Context, id: Int) {
            if (drawn[id] != look(context, id)) update(context, id)
        }

        /**
         * Synchronized, so an older drawing never replaces a newer one. Never on the main thread: Android waits there
         * for PhotoStackService while this lock is held, so the two would block each other.
         */
        @WorkerThread
        @Synchronized
        fun update(context: Context, id: Int) {
            drawn.remove(id) // stays unknown if drawing fails
            val look = look(context, id)
            val keys = PhotoStore.keys(context, id)
            val views = if (keys.size > 1) stack(context, id) else single(context, id, keys.firstOrNull())
            AppWidgetManager.getInstance(context).updateAppWidget(id, views)
            drawn[id] = look
        }

        private fun single(context: Context, id: Int, key: String?): RemoteViews {
            var views = RemoteViews(context.packageName, R.layout.photo_empty)
            if (key != null) {
                try {
                    val density = context.resources.displayMetrics.density
                    val (width, height) = size(context, id)
                    val photo = cut(
                        context, key, (width * density).roundToInt(), (height * density).roundToInt(), RADIUS * density,
                    )
                    views = RemoteViews(context.packageName, R.layout.photo)
                    views.setImageViewBitmap(R.id.image, photo)
                } catch (e: IOException) {
                    Log.w("PhotoWidget", "Cannot read the photo of widget $id", e)
                }
            }
            // With a photo: tap to view it. Without: tap to pick one.
            val target = if (key == null) PhotoEditActivity::class.java else PhotoViewActivity::class.java
            views.setOnClickPendingIntent(
                android.R.id.background,
                PendingIntent.getActivity(
                    context, 0, intent(context, target, id),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            return views
        }

        /**
         * Reloading a StackView that was already swiped leaves its photos hidden, so every update needs a new one.
         * The launcher only builds a new one when the layout id changes. Several ids take turns because updates in
         * quick succession may be merged. Nesting RemoteViews does not work: the launcher drops the photo list.
         */
        private fun stack(context: Context, id: Int): RemoteViews {
            val views = RemoteViews(context.packageName, STACKS[PhotoStore.nextTurn(context) % STACKS.size])
            // A new address each time, so the launcher reloads the list
            @Suppress("DEPRECATION") // the replacement only exists since Android 12
            views.setRemoteAdapter(
                R.id.stack,
                Intent(context, PhotoStackService::class.java)
                    .setData(Uri.parse("photo://$id/${System.currentTimeMillis()}"))
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
            )
            // Each photo adds its key to this template, so it has to be mutable
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            views.setPendingIntentTemplate(
                R.id.stack,
                PendingIntent.getActivity(
                    context, 1, intent(context, PhotoViewActivity::class.java, id),
                    PendingIntent.FLAG_UPDATE_CURRENT or mutable,
                ),
            )
            return views
        }

        @Throws(IOException::class)
        fun cut(context: Context, key: String, width: Int, height: Int, radius: Float): Bitmap {
            val crop = PhotoStore.crop(context, key)
            val photo = PhotoStore.loadForFrame(context, key, crop, width, height)
            return PhotoStore.render(photo, crop, width, height, radius)
        }

        /** Width and height (dp) in portrait. */
        fun size(context: Context, id: Int): Pair<Int, Int> {
            val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(id)
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
            return if (width > 0 && height > 0) width to height else DEFAULT_SIZE to DEFAULT_SIZE
        }

        fun intent(context: Context, activity: Class<*>, id: Int): Intent =
            Intent(context, activity)
                .setData(Uri.parse("photo://$id")) // keeps the widgets apart
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

// The same widget, only the initial size differs (see WidgetSize)
class TallPhotoWidget : PhotoWidget()
class WidePhotoWidget : PhotoWidget()
class LargePhotoWidget : PhotoWidget()
