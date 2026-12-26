package com.flipframe;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import java.io.IOException;
import java.util.List;

/** Cấp từng ảnh đã cắt sẵn cho chồng ảnh trên màn hình chính. */
public class PhotoStackService extends RemoteViewsService {

    /** Hệ thống giới hạn tổng bộ nhớ ảnh của một widget; vượt mức này thì giảm độ nét. */
    private static final float MAX_BYTES = 12 * 1024 * 1024;
    private static final float CARD = 0.9f; // StackView chừa 10% cho mép các ảnh phía sau

    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        return new Factory(getApplicationContext(), intent.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID));
    }

    private static final class Factory implements RemoteViewsFactory {
        private final Context context;
        private final int id;
        private List<String> keys = List.of();
        private int width;
        private int height;
        private float radius;

        Factory(Context context, int id) {
            this.context = context;
            this.id = id;
        }

        @Override
        public void onCreate() { }

        @Override
        public void onDataSetChanged() {
            keys = PhotoStore.keys(context, id);
            int[] size = PhotoWidget.size(context, id);
            float scale = context.getResources().getDisplayMetrics().density * CARD;
            float bytes = 4 * size[0] * scale * size[1] * scale * Math.max(1, keys.size());
            scale *= Math.min(1, (float) Math.sqrt(MAX_BYTES / bytes));
            width = Math.round(size[0] * scale);
            height = Math.round(size[1] * scale);
            radius = PhotoWidget.RADIUS * scale;
        }

        @Override
        public RemoteViews getViewAt(int position) {
            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.photo_card);
            if (position >= keys.size()) return views;
            String key = keys.get(index(position));
            try {
                views.setImageViewBitmap(R.id.image, PhotoWidget.cut(context, key, width, height, radius));
            } catch (IOException e) {
                Log.w("PhotoStack", "Không đọc được ảnh " + key, e);
            }
            views.setOnClickFillInIntent(R.id.image, new Intent().putExtra(PhotoWidget.EXTRA_PHOTO, key));
            return views;
        }

        /** StackView vuốt lên là lùi vị trí, nên xếp ngược để vuốt lên ra ảnh kế tiếp. */
        private int index(int position) {
            return (keys.size() - position) % keys.size();
        }

        @Override
        public RemoteViews getLoadingView() {
            return new RemoteViews(context.getPackageName(), R.layout.photo_card);
        }

        @Override
        public int getCount() {
            return keys.size();
        }

        @Override
        public int getViewTypeCount() {
            return 1;
        }

        @Override
        public long getItemId(int position) {
            return position < keys.size() ? keys.get(index(position)).hashCode() : position;
        }

        @Override
        public boolean hasStableIds() {
            return true;
        }

        @Override
        public void onDestroy() { }
    }
}
