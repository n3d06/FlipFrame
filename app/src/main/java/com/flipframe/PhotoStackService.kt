package com.flipframe

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Provides the pre-cut photos for the stack on the home screen. */
class PhotoStackService : RemoteViewsService() {

    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(
        applicationContext,
        intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID),
    )

    private class Factory(private val context: Context, private val id: Int) : RemoteViewsFactory {
        private var keys = emptyList<String>()
        private var width = 0
        private var height = 0
        private var radius = 0f
        private var dpi = 0 // a downscaled photo gets a lower density, so it still shows at full size

        override fun onCreate() = Unit

        override fun onDataSetChanged() {
            keys = PhotoStore.keys(context, id)
            val (w, h) = PhotoWidget.size(context, id)
            val metrics = context.resources.displayMetrics
            val full = metrics.density * CARD
            val bytes = 4 * w * full * h * full * max(1, keys.size)
            val shrink = min(1f, sqrt(MAX_BYTES / bytes))
            val scale = full * shrink
            width = (w * scale).roundToInt()
            height = (h * scale).roundToInt()
            dpi = (metrics.densityDpi * shrink).roundToInt()
            radius = PhotoWidget.RADIUS * scale
        }

        override fun getViewAt(position: Int): RemoteViews {
            val views = loadingView
            val index = indexAt(position) ?: return views
            val key = keys[index]
            try {
                val photo = PhotoWidget.cut(context, key, width, height, radius).apply { density = dpi }
                views.setImageViewBitmap(R.id.image, photo)
            } catch (e: IOException) {
                Log.w("PhotoStack", "Cannot read photo $key", e)
            }
            views.setContentDescription(R.id.image, context.getString(R.string.photo_of, index + 1, keys.size))
            views.setOnClickFillInIntent(R.id.image, Intent().putExtra(PhotoWidget.EXTRA_PHOTO, key))
            return views
        }

        /** Swiping up in a StackView goes back one position, so reverse the order to get the next photo. */
        private fun indexAt(position: Int): Int? =
            if (position < keys.size) (keys.size - position) % keys.size else null

        override fun getLoadingView() = RemoteViews(context.packageName, R.layout.photo_card)
        override fun getCount() = keys.size
        override fun getViewTypeCount() = 1
        override fun getItemId(position: Int) = indexAt(position)?.let { keys[it].hashCode().toLong() } ?: position.toLong()
        override fun hasStableIds() = true
        override fun onDestroy() = Unit
    }

    private companion object {
        /** The system limits the bitmap memory of one widget; above this, reduce sharpness. */
        const val MAX_BYTES = 12f * 1024 * 1024
        const val CARD = 0.9f // StackView keeps 10% for the edges of the photos behind
    }
}
