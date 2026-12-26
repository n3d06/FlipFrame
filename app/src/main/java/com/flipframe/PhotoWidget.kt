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
import java.io.IOException
import kotlin.math.roundToInt

/** Một ảnh, hoặc một chồng ảnh vuốt lên xuống để lật. Chỉ vẽ lại khi đổi ảnh, đổi cỡ hoặc khởi động máy. */
open class PhotoWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) update(context, id)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        update(context, id)

    override fun onDeleted(context: Context, ids: IntArray) {
        for (id in ids) PhotoStore.deleteAll(context, id)
    }

    companion object {
        const val EXTRA_PHOTO = "photo"
        const val RADIUS = 24
        private const val DEFAULT_SIZE = 160

        private val STACKS = intArrayOf(
            R.layout.photo_stack_0, R.layout.photo_stack_1, R.layout.photo_stack_2, R.layout.photo_stack_3,
            R.layout.photo_stack_4, R.layout.photo_stack_5, R.layout.photo_stack_6, R.layout.photo_stack_7,
        )

        fun update(context: Context, id: Int) {
            val keys = PhotoStore.keys(context, id)
            val views = if (keys.size > 1) stack(context, id) else single(context, id, keys.firstOrNull())
            AppWidgetManager.getInstance(context).updateAppWidget(id, views)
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
                    Log.w("PhotoWidget", "Không đọc được ảnh của widget $id", e)
                }
            }
            // Có ảnh: chạm để xem to. Chưa có: chạm để chọn.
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
         * StackView đã vuốt mà nạp lại danh sách thì ảnh bị ẩn luôn, nên mỗi lần cập nhật phải dựng cái mới.
         * Launcher chỉ dựng mới khi mã giao diện đổi. Xoay vòng nhiều mã vì vài lần cập nhật liền nhau có
         * thể bị gộp làm một. Không lồng vào khung khác được: launcher sẽ bỏ danh sách ảnh.
         */
        private fun stack(context: Context, id: Int): RemoteViews {
            val views = RemoteViews(context.packageName, STACKS[PhotoStore.nextTurn(context) % STACKS.size])
            // Địa chỉ mới mỗi lần để launcher nạp lại danh sách
            @Suppress("DEPRECATION") // cách thay thế chỉ có từ Android 12
            views.setRemoteAdapter(
                R.id.stack,
                Intent(context, PhotoStackService::class.java)
                    .setData(Uri.parse("anh://$id/${System.currentTimeMillis()}"))
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
            )
            // Từng ảnh điền thêm khóa của mình vào mẫu này nên nó phải sửa được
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
        fun cut(context: Context, key: String, width: Int, height: Int, radius: Float): Bitmap =
            PhotoStore.render(PhotoStore.load(context, key), PhotoStore.crop(context, key), width, height, radius)

        /** Rộng, cao (dp) khi màn hình dọc. */
        fun size(context: Context, id: Int): Pair<Int, Int> {
            val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(id)
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
            return if (width > 0 && height > 0) width to height else DEFAULT_SIZE to DEFAULT_SIZE
        }

        fun intent(context: Context, activity: Class<*>, id: Int): Intent =
            Intent(context, activity)
                .setData(Uri.parse("anh://$id")) // tách riêng từng widget
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

// Cùng một widget, chỉ khác cỡ ban đầu (xem WidgetSize)
class TallPhotoWidget : PhotoWidget()
class WidePhotoWidget : PhotoWidget()
class LargePhotoWidget : PhotoWidget()
