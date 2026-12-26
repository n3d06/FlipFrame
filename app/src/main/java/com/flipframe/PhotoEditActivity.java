package com.flipframe;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Log;
import android.view.DragEvent;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedDispatcher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Sửa bộ ảnh của một widget: thêm bằng trình chọn của hệ thống (không cần quyền), căn khung, xoay,
 * xóa, đổi thứ tự. Chỉ khi bấm Xong mới lưu.
 */
public class PhotoEditActivity extends Activity {

    private static final int PICK = 1;
    private static final int MAX_PHOTOS = 10;
    private static final int THUMB = 56;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Map<String, PhotoStore.Crop> photos = new LinkedHashMap<>(); // theo thứ tự lật
    private int id;
    private String current; // ảnh đang căn
    private boolean moved; // người dùng đã căn lại ảnh đang mở
    private boolean dirty; // có gì đó chưa lưu
    private int adding; // số ảnh đang được đọc vào
    private CropView cropView;
    private LinearLayout strip;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        id = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish();
            return;
        }
        setResult(RESULT_CANCELED, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id));
        setContentView(R.layout.photo_edit);
        cropView = findViewById(R.id.crop);
        cropView.setOnEdit(() -> moved = dirty = true);
        strip = findViewById(R.id.thumbs);
        strip.setOnDragListener((v, event) -> reorder(event));
        findViewById(R.id.cancel).setOnClickListener(v -> leave());
        findViewById(R.id.done).setOnClickListener(v -> save());
        findViewById(R.id.add).setOnClickListener(v -> pick());
        findViewById(R.id.rotate).setOnClickListener(v -> replaceCrop(photos.get(current).turn + 1));
        findViewById(R.id.reset).setOnClickListener(v -> replaceCrop(0));
        findViewById(R.id.remove).setOnClickListener(v -> remove());
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::leave);
        }

        for (String key : PhotoStore.keys(this, id)) addPhoto(key, PhotoStore.crop(this, key));
        if (!photos.isEmpty()) {
            String tapped = getIntent().getStringExtra(PhotoWidget.EXTRA_PHOTO);
            select(photos.containsKey(tapped) ? tapped : photos.keySet().iterator().next());
        } else if (state == null) {
            pick();
        }
        refresh();
    }

    // ---- Thêm ảnh

    private void pick() {
        int room = MAX_PHOTOS - photos.size() - adding;
        if (room <= 0) {
            Toast.makeText(this, getString(R.string.photo_max, MAX_PHOTOS), Toast.LENGTH_LONG).show();
            return;
        }
        Intent intent;
        if (Build.VERSION.SDK_INT >= 33) {
            intent = new Intent(MediaStore.ACTION_PICK_IMAGES);
            if (room > 1) intent.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, room); // chỉ nhận số từ 2
        } else {
            intent = new Intent(Intent.ACTION_GET_CONTENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }
        startActivityForResult(intent.setType("image/*"), PICK);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        List<Uri> uris = new ArrayList<>();
        if (result == RESULT_OK && data != null) {
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
        }
        if (uris.isEmpty()) {
            if (photos.isEmpty() && !dirty) finish(); // bấm quay lại mà chưa chọn gì
            return;
        }
        int room = MAX_PHOTOS - photos.size() - adding;
        boolean[] first = {true};
        for (Uri uri : uris.subList(0, Math.min(room, uris.size()))) {
            adding++;
            worker.execute(() -> {
                String key = null;
                try {
                    key = PhotoStore.add(this, id, PhotoStore.read(getContentResolver(), uri));
                } catch (IOException | SecurityException e) {
                    fail(e);
                }
                String added = key;
                runOnUiThread(() -> {
                    adding--;
                    if (added != null) {
                        dirty = true;
                        addPhoto(added, PhotoStore.Crop.whole(0));
                        if (first[0]) select(added);
                        first[0] = false;
                    }
                    refresh();
                });
            });
        }
        refresh();
    }

    private void addPhoto(String key, PhotoStore.Crop crop) {
        ImageView thumb = Thumb.add(strip, key, photos.size(), THUMB);
        photos.put(key, crop);
        thumb.setOnClickListener(v -> select(key));
        thumb.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            v.startDragAndDrop(null, Thumb.shadow(v), v, 0);
            v.setAlpha(0.3f);
            return true;
        });
        showThumb(key);
    }

    private void showThumb(String key) {
        int side = Math.round(THUMB * 2 * getResources().getDisplayMetrics().density);
        load(key, side, photo -> {
            ImageView thumb = strip.findViewWithTag(key);
            if (thumb != null) thumb.setImageBitmap(photo);
        });
    }

    // ---- Căn, xoay, xóa

    private void select(String key) {
        if (key.equals(current)) return;
        keepCrop();
        current = key;
        Thumb.select(strip, key);
        open();
    }

    private void open() {
        String key = current;
        moved = false;
        load(key, PhotoStore.MAX_SIDE, photo -> {
            if (!key.equals(current)) return; // đã chuyển sang ảnh khác
            int[] size = PhotoWidget.size(this, id);
            cropView.setPhoto(photo, photos.get(key), (float) size[0] / size[1]);
        });
    }

    /** Ghi lại chỗ vừa căn; ảnh không động tới thì giữ nguyên số cũ. */
    private void keepCrop() {
        if (moved && photos.containsKey(current)) photos.put(current, cropView.crop());
        moved = false;
    }

    private void replaceCrop(int turn) {
        photos.put(current, PhotoStore.Crop.whole(turn % 4));
        dirty = true;
        open();
        showThumb(current);
    }

    private void remove() {
        List<String> keys = new ArrayList<>(photos.keySet());
        int index = keys.indexOf(current);
        photos.remove(current);
        strip.removeView(strip.findViewWithTag(current));
        dirty = true;
        moved = false;
        current = null;
        if (photos.isEmpty()) cropView.setPhoto(null, PhotoStore.Crop.whole(0), 1);
        else select(keys.get(index + 1 < keys.size() ? index + 1 : index - 1));
        refresh();
    }

    // ---- Đổi thứ tự

    private boolean reorder(DragEvent event) {
        View thumb = (View) event.getLocalState();
        if (thumb == null) return false;
        if (event.getAction() == DragEvent.ACTION_DRAG_LOCATION) {
            int cell = strip.getWidth() / (photos.size() + 1); // ô cuối là dấu +
            int target = Math.max(0, Math.min((int) event.getX() / cell, photos.size() - 1));
            if (target != strip.indexOfChild(thumb)) {
                strip.removeView(thumb);
                strip.addView(thumb, target);
            }
            HorizontalScrollView scroll = (HorizontalScrollView) strip.getParent();
            float x = event.getX() - scroll.getScrollX();
            if (x < cell / 2f) scroll.smoothScrollBy(-cell, 0);
            else if (x > scroll.getWidth() - cell / 2f) scroll.smoothScrollBy(cell, 0);
        } else if (event.getAction() == DragEvent.ACTION_DRAG_ENDED) {
            thumb.setAlpha(1);
            Map<String, PhotoStore.Crop> sorted = new LinkedHashMap<>();
            for (int i = 0; i < strip.getChildCount(); i++) {
                Object key = strip.getChildAt(i).getTag();
                if (key instanceof String && photos.containsKey(key)) sorted.put((String) key, photos.get(key));
            }
            if (!new ArrayList<>(sorted.keySet()).equals(new ArrayList<>(photos.keySet()))) dirty = true;
            photos = sorted;
        }
        return true;
    }

    // ---- Lưu hoặc bỏ

    private void refresh() {
        boolean any = !photos.isEmpty();
        for (int button : new int[]{R.id.rotate, R.id.reset, R.id.remove}) {
            findViewById(button).setEnabled(any);
            findViewById(button).setAlpha(any ? 1 : 0.35f);
        }
        findViewById(R.id.loading).setVisibility(adding > 0 ? View.VISIBLE : View.GONE);
        findViewById(R.id.none).setVisibility(any || adding > 0 ? View.GONE : View.VISIBLE);
        findViewById(R.id.done).setEnabled(adding == 0);
        TextView hint = findViewById(R.id.hint);
        hint.setVisibility(any ? View.VISIBLE : View.INVISIBLE);
        hint.setText(photos.size() > 1
                ? getString(R.string.photo_hint) + "\n" + getString(R.string.photo_hint_order)
                : getString(R.string.photo_hint));
    }

    private void leave() {
        if (!dirty) {
            finish();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.photo_discard)
                .setPositiveButton(R.string.photo_discard_yes, (d, w) -> finish())
                .setNegativeButton(R.string.photo_discard_no, null)
                .show();
    }

    @Override
    @SuppressWarnings("deprecation")
    @SuppressLint("GestureBackNavigation") // chỉ cho Android 12 trở xuống; máy mới dùng callback ở onCreate
    public void onBackPressed() {
        leave();
    }

    private void save() {
        keepCrop();
        findViewById(R.id.done).setEnabled(false);
        Map<String, PhotoStore.Crop> result = new LinkedHashMap<>(photos);
        worker.execute(() -> {
            PhotoStore.commit(this, id, result);
            PhotoWidget.update(getApplicationContext(), id);
            runOnUiThread(() -> {
                setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id));
                finish();
            });
        });
    }

    private interface Shower {
        void show(Bitmap photo);
    }

    private void load(String key, int maxSide, Shower shower) {
        int turn = photos.get(key).turn;
        worker.execute(() -> {
            try {
                Bitmap photo = PhotoStore.load(this, key, maxSide, turn);
                runOnUiThread(() -> {
                    PhotoStore.Crop crop = photos.get(key);
                    if (crop != null && crop.turn == turn) shower.show(photo); // chưa bị xoay tiếp hay xóa
                });
            } catch (IOException e) {
                fail(e);
            }
        });
    }

    private void fail(Exception e) {
        Log.w("PhotoEdit", "Lỗi ảnh", e);
        runOnUiThread(() -> Toast.makeText(this, R.string.photo_error, Toast.LENGTH_LONG).show());
    }

    @Override
    protected void onDestroy() {
        // Thoát mà không bấm Xong: bỏ các ảnh vừa thêm
        if (isFinishing() && id != AppWidgetManager.INVALID_APPWIDGET_ID) {
            worker.execute(() -> PhotoStore.prune(getApplicationContext(), id));
        }
        worker.shutdown();
        super.onDestroy();
    }
}
