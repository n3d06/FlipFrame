package com.flipframe;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Ảnh của từng widget, thu gọn và cất trong bộ nhớ riêng của app, kèm vùng đã căn.
 * Mỗi ảnh có một khóa; danh sách khóa của widget giữ thứ tự lật.
 */
final class PhotoStore {

    static final int MAX_SIDE = 2048;

    /** Vùng nhìn thấy sau khi xoay, tính theo tỉ lệ của ảnh nên không phụ thuộc cỡ widget. */
    static final class Crop {
        final float centerX;
        final float centerY;
        final float width;
        final int turn; // số lần xoay 90° theo chiều kim đồng hồ

        Crop(float centerX, float centerY, float width, int turn) {
            this.centerX = centerX;
            this.centerY = centerY;
            this.width = width;
            this.turn = turn;
        }

        /** Cả tấm ảnh, căn giữa. */
        static Crop whole(int turn) {
            return new Crop(0.5f, 0.5f, 1, turn);
        }
    }

    private PhotoStore() { }

    static List<String> keys(Context context, int id) {
        String saved = prefs(context).getString(id + ".list", null);
        List<String> keys = new ArrayList<>();
        // Bản cũ chỉ có một ảnh, khóa là chính id của widget
        for (String key : saved == null ? List.of(String.valueOf(id)) : Arrays.asList(saved.split(","))) {
            if (file(context, key).exists()) keys.add(key);
        }
        return keys;
    }

    /** Đọc ảnh vừa chọn, tự xoay đúng chiều và thu về tối đa 2048 px. */
    static Bitmap read(ContentResolver resolver, Uri uri) throws IOException {
        return decode(ImageDecoder.createSource(resolver, uri), MAX_SIDE);
    }

    static Bitmap load(Context context, String key) throws IOException {
        return load(context, key, MAX_SIDE, crop(context, key).turn);
    }

    static Bitmap load(Context context, String key, int maxSide, int turn) throws IOException {
        Bitmap photo = decode(ImageDecoder.createSource(file(context, key)), maxSide);
        if (turn == 0) return photo;
        Matrix matrix = new Matrix();
        matrix.setRotate(turn * 90);
        return Bitmap.createBitmap(photo, 0, 0, photo.getWidth(), photo.getHeight(), matrix, true);
    }

    private static Bitmap decode(ImageDecoder.Source source, int maxSide) throws IOException {
        return ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            int w = info.getSize().getWidth();
            int h = info.getSize().getHeight();
            float scale = Math.min(1f, (float) maxSide / Math.max(w, h));
            decoder.setTargetSize(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)));
        });
    }

    /** Cất ảnh mới; chưa thuộc widget cho đến khi commit. */
    static String add(Context context, int id, Bitmap photo) throws IOException {
        String key = id + "_" + Long.toHexString(System.nanoTime());
        try (FileOutputStream out = new FileOutputStream(file(context, key))) {
            photo.compress(Bitmap.CompressFormat.WEBP, 95, out);
        }
        return key;
    }

    static void commit(Context context, int id, Map<String, Crop> photos) {
        SharedPreferences.Editor editor = prefs(context).edit();
        editor.putString(id + ".list", String.join(",", photos.keySet()));
        photos.forEach((key, crop) -> editor
                .putFloat(key + ".x", crop.centerX)
                .putFloat(key + ".y", crop.centerY)
                .putFloat(key + ".w", crop.width)
                .putInt(key + ".r", crop.turn));
        editor.apply();
        prune(context, id);
    }

    /** Xóa ảnh không còn trong danh sách: ảnh đã bỏ, hoặc mới thêm mà không bấm Xong. */
    static void prune(Context context, int id) {
        deleteExcept(context, id, keys(context, id));
    }

    static void deleteAll(Context context, int id) {
        deleteExcept(context, id, List.of());
        prefs(context).edit().remove(id + ".list").apply();
    }

    private static void deleteExcept(Context context, int id, List<String> keep) {
        String[] names = context.getFilesDir().list();
        if (names == null) return;
        SharedPreferences.Editor editor = prefs(context).edit();
        for (String name : names) {
            if (!name.startsWith("photo_") || !name.endsWith(".webp")) continue;
            String key = name.substring(6, name.length() - 5);
            boolean mine = key.equals(String.valueOf(id)) || key.startsWith(id + "_");
            if (!mine || keep.contains(key)) continue;
            file(context, key).delete();
            editor.remove(key + ".x").remove(key + ".y").remove(key + ".w").remove(key + ".r");
        }
        editor.apply();
    }

    static Crop crop(Context context, String key) {
        SharedPreferences prefs = prefs(context);
        return new Crop(prefs.getFloat(key + ".x", 0.5f), prefs.getFloat(key + ".y", 0.5f),
                prefs.getFloat(key + ".w", 1f), prefs.getInt(key + ".r", 0));
    }

    /** Cắt sẵn ảnh đúng số điểm ảnh của widget, bo góc luôn, để launcher chỉ việc vẽ. */
    static Bitmap render(Bitmap photo, Crop crop, int width, int height, float radius) {
        float cover = Math.max((float) width / photo.getWidth(), (float) height / photo.getHeight());
        float scale = Math.max(cover, width / (crop.width * photo.getWidth()));
        Matrix matrix = new Matrix();
        matrix.setScale(scale, scale);
        matrix.postTranslate(
                clamp(width / 2f - crop.centerX * photo.getWidth() * scale, width - photo.getWidth() * scale),
                clamp(height / 2f - crop.centerY * photo.getHeight() * scale, height - photo.getHeight() * scale));

        BitmapShader shader = new BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        shader.setLocalMatrix(matrix);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        paint.setShader(shader);
        photo.setHasMipMap(true); // thu nhỏ nhiều vẫn mịn
        Bitmap result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        new Canvas(result).drawRoundRect(0, 0, width, height, radius, radius, paint);
        return result;
    }

    /** Giữ ảnh luôn phủ kín khung: vị trí nằm giữa min (âm) và 0. */
    static float clamp(float offset, float min) {
        return Math.max(Math.min(offset, 0), Math.min(min, 0));
    }

    /** Số đếm tăng dần, nhớ cả khi app bị tắt. */
    static synchronized int nextTurn(Context context) {
        int turn = prefs(context).getInt("turn", 0) + 1 & 0xFFFF;
        prefs(context).edit().putInt("turn", turn).apply();
        return turn;
    }

    private static File file(Context context, String key) {
        return new File(context.getFilesDir(), "photo_" + key + ".webp");
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("photo", Context.MODE_PRIVATE);
    }
}
