package com.flipframe

import android.content.ContentResolver
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Ảnh của từng widget, thu gọn và cất trong bộ nhớ riêng của app, kèm vùng đã căn.
 * Mỗi ảnh có một khóa; danh sách khóa của widget giữ thứ tự lật.
 */
object PhotoStore {

    const val MAX_SIDE = 2048

    /**
     * Vùng nhìn thấy sau khi xoay, tính theo tỉ lệ của ảnh nên không phụ thuộc cỡ widget.
     * [turn] là số lần xoay 90° theo chiều kim đồng hồ.
     */
    data class Crop(val centerX: Float, val centerY: Float, val width: Float, val turn: Int) {
        companion object {
            /** Cả tấm ảnh, căn giữa. */
            fun whole(turn: Int) = Crop(0.5f, 0.5f, 1f, turn)
        }
    }

    fun keys(context: Context, id: Int): List<String> =
        prefs(context).getString("$id.list", null).orEmpty().split(",")
            .filter { it.isNotEmpty() && file(context, it).exists() }

    /** Đọc ảnh vừa chọn, tự xoay đúng chiều và thu về tối đa 2048 px. */
    @Throws(IOException::class)
    fun read(resolver: ContentResolver, uri: Uri): Bitmap =
        decode(ImageDecoder.createSource(resolver, uri), MAX_SIDE)

    @Throws(IOException::class)
    fun load(context: Context, key: String, maxSide: Int = MAX_SIDE, turn: Int = crop(context, key).turn): Bitmap {
        val photo = decode(ImageDecoder.createSource(file(context, key)), maxSide)
        if (turn == 0) return photo
        val matrix = Matrix().apply { setRotate(turn * 90f) }
        return Bitmap.createBitmap(photo, 0, 0, photo.width, photo.height, matrix, true)
    }

    private fun decode(source: ImageDecoder.Source, maxSide: Int): Bitmap =
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val scale = min(1f, maxSide.toFloat() / max(w, h))
            decoder.setTargetSize(max(1, (w * scale).roundToInt()), max(1, (h * scale).roundToInt()))
        }

    /** Cất ảnh mới; chưa thuộc widget cho đến khi [commit]. */
    @Throws(IOException::class)
    fun add(context: Context, id: Int, photo: Bitmap): String {
        val key = "${id}_${System.nanoTime().toString(16)}"
        @Suppress("DEPRECATION") // WEBP_LOSSY chỉ có từ Android 11
        file(context, key).outputStream().use { photo.compress(Bitmap.CompressFormat.WEBP, 95, it) }
        return key
    }

    fun commit(context: Context, id: Int, photos: Map<String, Crop>) {
        val editor = prefs(context).edit()
        editor.putString("$id.list", photos.keys.joinToString(",")).remove("$id.hidden")
        for ((key, crop) in photos) {
            editor.putFloat("$key.x", crop.centerX)
                .putFloat("$key.y", crop.centerY)
                .putFloat("$key.w", crop.width)
                .putInt("$key.r", crop.turn)
        }
        editor.apply()
        prune(context, id)
    }

    /** Xóa ảnh không còn trong danh sách: ảnh đã bỏ, hoặc mới thêm mà không bấm Xong. */
    fun prune(context: Context, id: Int) = deleteExcept(context, id, keys(context, id))

    fun deleteAll(context: Context, id: Int) {
        deleteExcept(context, id, emptyList())
        prefs(context).edit().remove("$id.list").remove("$id.name").remove("$id.hidden").apply()
    }

    /** Tên người dùng đặt cho widget, hoặc null. */
    fun name(context: Context, id: Int): String? = prefs(context).getString("$id.name", null)

    fun rename(context: Context, id: Int, name: String) =
        prefs(context).edit().putString("$id.name", name.trim().ifEmpty { null }).apply()

    /**
     * Xóa ảnh và ẩn widget khỏi app. Android không cho app gỡ khung widget ngoài màn hình chính; nếu người
     * dùng chọn lại ảnh cho khung đó thì nó hiện lại (xem [commit]).
     */
    fun hide(context: Context, id: Int) {
        deleteAll(context, id)
        prefs(context).edit().putBoolean("$id.hidden", true).apply()
    }

    fun isHidden(context: Context, id: Int) = prefs(context).getBoolean("$id.hidden", false)

    private fun deleteExcept(context: Context, id: Int, keep: List<String>) {
        val editor = prefs(context).edit()
        for (name in context.filesDir.list().orEmpty()) {
            if (!name.startsWith("photo_${id}_") || !name.endsWith(".webp")) continue
            val key = name.removeSurrounding("photo_", ".webp")
            if (key in keep) continue
            file(context, key).delete()
            for (field in listOf("x", "y", "w", "r")) editor.remove("$key.$field")
        }
        editor.apply()
    }

    fun crop(context: Context, key: String): Crop = prefs(context).run {
        Crop(getFloat("$key.x", 0.5f), getFloat("$key.y", 0.5f), getFloat("$key.w", 1f), getInt("$key.r", 0))
    }

    /** Cắt sẵn ảnh đúng số điểm ảnh của widget, bo góc luôn, để launcher chỉ việc vẽ. */
    fun render(photo: Bitmap, crop: Crop, width: Int, height: Int, radius: Float): Bitmap {
        val cover = max(width.toFloat() / photo.width, height.toFloat() / photo.height)
        val scale = max(cover, width / (crop.width * photo.width))
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate(
                clamp(width / 2f - crop.centerX * photo.width * scale, width - photo.width * scale),
                clamp(height / 2f - crop.centerY * photo.height * scale, height - photo.height * scale),
            )
        }
        photo.setHasMipMap(true) // thu nhỏ nhiều vẫn mịn
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
        }
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(result).drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
        return result
    }

    /** Giữ ảnh luôn phủ kín khung: vị trí nằm giữa [lowest] (âm) và 0. */
    fun clamp(offset: Float, lowest: Float): Float = max(min(offset, 0f), min(lowest, 0f))

    /** Số đếm tăng dần, nhớ cả khi app bị tắt. */
    @Synchronized
    fun nextTurn(context: Context): Int {
        val turn = (prefs(context).getInt("turn", 0) + 1) and 0xFFFF
        prefs(context).edit().putInt("turn", turn).apply()
        return turn
    }

    private fun file(context: Context, key: String) = File(context.filesDir, "photo_$key.webp")

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("photo", Context.MODE_PRIVATE)
}
