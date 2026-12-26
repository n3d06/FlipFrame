package com.flipframe;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Xem ảnh của widget, nằm gọn dưới thanh trạng thái. Chạm một cái để ẩn hoặc hiện các nút. */
public class PhotoViewActivity extends Activity implements PhotoPager.Listener {

    private static final int EDIT = 1;
    private static final int THUMB = 44;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private List<String> keys;
    private PhotoPager pager;
    private View backdrop;
    private View controls;
    private LinearLayout strip;
    private boolean controlsShown = true;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int id = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID);
        keys = PhotoStore.keys(this, id);
        if (keys.isEmpty()) {
            finish();
            return;
        }
        setContentView(R.layout.photo_view);
        pager = findViewById(R.id.pager);
        backdrop = findViewById(R.id.backdrop);
        controls = findViewById(R.id.controls);
        strip = findViewById(R.id.thumbs);
        keepClearOfBars();
        findViewById(R.id.close).setOnClickListener(v -> finish());
        findViewById(R.id.rotate).setOnClickListener(v -> pager.rotate());
        findViewById(R.id.edit).setOnClickListener(v -> startActivityForResult(
                PhotoWidget.intent(this, PhotoEditActivity.class, id)
                        .setFlags(0) // cùng chồng màn hình, để sửa xong quay lại đây
                        .putExtra(PhotoWidget.EXTRA_PHOTO, keys.get(pager.index())), EDIT));

        int first = Math.max(0, keys.indexOf(getIntent().getStringExtra(PhotoWidget.EXTRA_PHOTO)));
        pager.start(keys.size(), first, this);
        if (keys.size() > 1) {
            for (int i = 0; i < keys.size(); i++) addThumb(i);
        }
        onPageChanged(first);
    }

    private void addThumb(int index) {
        String key = keys.get(index);
        ImageView thumb = Thumb.add(strip, key, index, THUMB);
        thumb.setOnClickListener(v -> pager.goTo(index));
        int side = Math.round(THUMB * 2 * getResources().getDisplayMetrics().density);
        load(key, side, thumb::setImageBitmap);
    }

    /** Ảnh và nút không bao giờ đè lên thanh trạng thái; các nút dưới tránh thanh điều hướng. */
    private void keepClearOfBars() {
        View content = findViewById(R.id.content);
        View bottom = findViewById(R.id.bottom);
        content.setOnApplyWindowInsetsListener((v, insets) -> {
            int left, above, right, below;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = bars.left;
                above = bars.top;
                right = bars.right;
                below = bars.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft();
                above = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
                below = insets.getSystemWindowInsetBottom();
            }
            content.setPadding(left, above, right, 0);
            bottom.setPadding(0, bottom.getPaddingTop(), 0, below);
            return insets;
        });
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == EDIT && result == RESULT_OK) recreate(); // danh sách ảnh có thể đã khác
    }

    private interface Shower {
        void show(Bitmap photo);
    }

    private void load(String key, int maxSide, Shower shower) {
        worker.execute(() -> {
            try {
                Bitmap photo = PhotoStore.load(this, key, maxSide, PhotoStore.crop(this, key).turn);
                runOnUiThread(() -> shower.show(photo));
            } catch (IOException e) {
                Log.w("PhotoView", "Không đọc được ảnh " + key, e);
            }
        });
    }

    @Override
    public void onNeedPhoto(int index) {
        load(keys.get(index), PhotoStore.MAX_SIDE, photo -> pager.setPhoto(index, photo));
    }

    @Override
    public void onPageChanged(int index) {
        TextView counter = findViewById(R.id.counter);
        counter.setText(getString(R.string.photo_counter, index + 1, keys.size()));
        counter.setVisibility(keys.size() > 1 ? View.VISIBLE : View.INVISIBLE);
        Thumb.select(strip, keys.get(index));
    }

    @Override
    public void onTap() {
        controlsShown = !controlsShown;
        if (controlsShown) controls.setVisibility(View.VISIBLE);
        controls.animate().alpha(controlsShown ? 1 : 0).setDuration(180)
                .withEndAction(() -> controls.setVisibility(controlsShown ? View.VISIBLE : View.INVISIBLE));
    }

    @Override
    public void onDrag(float progress) {
        backdrop.setAlpha(1 - progress);
        if (controlsShown) controls.setAlpha(Math.max(0, 1 - progress * 4));
    }

    @Override
    public void onDismiss() {
        finish();
        overridePendingTransition(0, 0); // ảnh đã trượt ra rồi
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
