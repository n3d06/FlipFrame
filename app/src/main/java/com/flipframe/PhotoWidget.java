package com.flipframe;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.widget.RemoteViews;

import java.io.IOException;
import java.util.List;

/** Một ảnh, hoặc một chồng ảnh vuốt lên xuống để lật. Chỉ vẽ lại khi đổi ảnh, đổi cỡ hoặc khởi động máy. */
public class PhotoWidget extends AppWidgetProvider {

    static final String EXTRA_PHOTO = "photo";

    private static final int DEFAULT_SIZE = 160;
    static final int RADIUS = 24;

    private static final int[] STACKS = {
            R.layout.photo_stack_0, R.layout.photo_stack_1, R.layout.photo_stack_2, R.layout.photo_stack_3,
            R.layout.photo_stack_4, R.layout.photo_stack_5, R.layout.photo_stack_6, R.layout.photo_stack_7};

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) update(context, id);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        update(context, id);
    }

    @Override
    public void onDeleted(Context context, int[] ids) {
        for (int id : ids) PhotoStore.deleteAll(context, id);
    }

    static void update(Context context, int id) {
        List<String> keys = PhotoStore.keys(context, id);
        int[] size = size(context, id);
        RemoteViews views = keys.size() > 1 ? stack(context, id) : build(context, id, size[0], size[1]);
        if (keys.size() <= 1) {
            // Có ảnh: chạm để xem to. Chưa có: chạm để chọn.
            Class<?> target = keys.isEmpty() ? PhotoEditActivity.class : PhotoViewActivity.class;
            views.setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(context, 0,
                    intent(context, target, id), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        }
        AppWidgetManager.getInstance(context).updateAppWidget(id, views);
    }

    /**
     * StackView đã vuốt mà nạp lại danh sách thì ảnh bị ẩn luôn, nên mỗi lần cập nhật phải dựng cái mới.
     * Launcher chỉ dựng mới khi mã giao diện đổi. Xoay vòng nhiều mã vì vài lần cập nhật liền nhau có
     * thể bị gộp làm một. Không lồng vào khung khác được: launcher sẽ bỏ danh sách ảnh.
     */
    private static RemoteViews newStack(Context context) {
        return new RemoteViews(context.getPackageName(), STACKS[PhotoStore.nextTurn(context) % STACKS.length]);
    }

    private static RemoteViews stack(Context context, int id) {
        RemoteViews views = newStack(context);
        // Địa chỉ mới mỗi lần để launcher nạp lại danh sách
        views.setRemoteAdapter(R.id.stack, new Intent(context, PhotoStackService.class)
                .setData(Uri.parse("anh://" + id + "/" + System.currentTimeMillis()))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id));
        // Từng ảnh điền thêm khóa của mình vào mẫu này nên nó phải sửa được
        int mutable = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        views.setPendingIntentTemplate(R.id.stack, PendingIntent.getActivity(context, 1,
                intent(context, PhotoViewActivity.class, id), PendingIntent.FLAG_UPDATE_CURRENT | mutable));
        return views;
    }

    static RemoteViews build(Context context, int id, int widthDp, int heightDp) {
        List<String> keys = PhotoStore.keys(context, id);
        if (!keys.isEmpty()) {
            try {
                float density = context.getResources().getDisplayMetrics().density;
                RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.photo);
                views.setImageViewBitmap(R.id.image, cut(context, keys.get(0),
                        Math.round(widthDp * density), Math.round(heightDp * density), RADIUS * density));
                return views;
            } catch (IOException e) {
                Log.w("PhotoWidget", "Không đọc được ảnh của widget " + id, e);
            }
        }
        return new RemoteViews(context.getPackageName(), R.layout.photo_empty);
    }

    static Bitmap cut(Context context, String key, int width, int height, float radius) throws IOException {
        return PhotoStore.render(PhotoStore.load(context, key), PhotoStore.crop(context, key), width, height, radius);
    }

    /** Rộng, cao (dp) khi màn hình dọc. */
    static int[] size(Context context, int id) {
        Bundle options = AppWidgetManager.getInstance(context).getAppWidgetOptions(id);
        int width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0);
        int height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0);
        return width > 0 && height > 0 ? new int[]{width, height} : new int[]{DEFAULT_SIZE, DEFAULT_SIZE};
    }

    static Intent intent(Context context, Class<?> activity, int id) {
        return new Intent(context, activity)
                .setData(Uri.parse("anh://" + id)) // tách riêng từng widget
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
}
