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
import android.util.Size
import java.io.File
import java.io.IOException
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The photos of each widget, downscaled and kept in the app's private storage, with their crops.
 * Each photo has a key; the widget's list of keys holds the flip order.
 */
object PhotoStore {

    const val MAX_SIDE = 2048
    private val FIELDS = listOf("x", "y", "w", "r") // of a stored crop, see commit

    /**
     * The visible area after rotation, as fractions of the photo, so it does not depend on widget size.
     * [turn] is the number of clockwise 90° rotations.
     */
    data class Crop(val centerX: Float, val centerY: Float, val width: Float, val turn: Int) {
        companion object {
            /** The whole photo, centered. */
            fun whole(turn: Int) = Crop(0.5f, 0.5f, 1f, turn)
        }
    }

    fun keys(context: Context, id: Int): List<String> =
        prefs(context).getString("$id.list", null).orEmpty().split(",")
            .filter { it.isNotEmpty() && file(context, it).exists() }

    /** Reads a picked photo, upright and at most 2048 px. */
    @Throws(IOException::class)
    fun read(resolver: ContentResolver, uri: Uri): Bitmap =
        decode(ImageDecoder.createSource(resolver, uri)) { w, h -> within(MAX_SIDE, w, h) }

    @Throws(IOException::class)
    fun load(context: Context, key: String, maxSide: Int = MAX_SIDE, turn: Int = crop(context, key).turn): Bitmap =
        turned(decode(ImageDecoder.createSource(file(context, key))) { w, h -> within(maxSide, w, h) }, turn)

    /** Like [load], but only as large as [render] needs for this frame. */
    @Throws(IOException::class)
    fun loadForFrame(context: Context, key: String, crop: Crop, width: Int, height: Int): Bitmap {
        val photo = decode(ImageDecoder.createSource(file(context, key))) { w, h ->
            // The file is not rotated yet, the crop and the frame are
            val scale = if (crop.turn % 2 == 0) scale(w, h, crop, width, height) else scale(h, w, crop, width, height)
            // Rounded up, so render never has to enlarge it
            Size(min(w, ceil(w * scale).toInt()), min(h, ceil(h * scale).toInt()))
        }
        return turned(photo, crop.turn)
    }

    private fun turned(photo: Bitmap, turn: Int): Bitmap {
        if (turn == 0) return photo
        val matrix = Matrix().apply { setRotate(turn * 90f) }
        return Bitmap.createBitmap(photo, 0, 0, photo.width, photo.height, matrix, true)
    }

    private fun within(maxSide: Int, w: Int, h: Int): Size {
        val scale = min(1f, maxSide.toFloat() / max(w, h))
        return Size((w * scale).roundToInt(), (h * scale).roundToInt())
    }

    private fun decode(source: ImageDecoder.Source, target: (width: Int, height: Int) -> Size): Bitmap =
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val size = target(info.size.width, info.size.height)
            decoder.setTargetSize(max(1, size.width), max(1, size.height))
        }

    /** Stores a new photo; it does not belong to the widget until [commit]. */
    @Throws(IOException::class)
    fun add(context: Context, id: Int, photo: Bitmap): String {
        val key = "${id}_${System.nanoTime().toString(16)}"
        val file = file(context, key)
        try {
            file.outputStream().use {
                @Suppress("DEPRECATION") // WEBP_LOSSY only exists since Android 11
                if (!photo.compress(Bitmap.CompressFormat.WEBP, 95, it)) throw IOException("Cannot write $file")
                it.flush()
                it.fd.sync() // a full disk may only show up here
            }
        } catch (e: Exception) {
            file.delete()
            throw e as? IOException ?: IOException("Cannot write $file", e)
        }
        return key
    }

    /** Saves the list and the crops, then deletes the photos no longer used. If saving fails, nothing changes. */
    @Throws(IOException::class)
    fun commit(context: Context, id: Int, photos: Map<String, Crop>) {
        val before = prefs(context).all
        val editor = prefs(context).edit()
        editor.putString("$id.list", photos.keys.joinToString(",")).remove("$id.hidden")
        for ((key, crop) in photos) {
            editor.putFloat("$key.x", crop.centerX)
                .putFloat("$key.y", crop.centerY)
                .putFloat("$key.w", crop.width)
                .putInt("$key.r", crop.turn)
        }
        if (!editor.commit()) {
            restore(context, id, photos.keys, before)
            throw IOException("Cannot save the photos of widget $id")
        }
        prune(context, id)
    }

    /** A failed commit still changes the values in memory, and the next [prune] would delete photos based on them. */
    private fun restore(context: Context, id: Int, keys: Set<String>, before: Map<String, *>) {
        val editor = prefs(context).edit()
        val names = listOf("$id.list", "$id.hidden") + keys.flatMap { key -> FIELDS.map { "$key.$it" } }
        for (name in names) {
            when (val value = before[name]) {
                is String -> editor.putString(name, value)
                is Boolean -> editor.putBoolean(name, value)
                is Float -> editor.putFloat(name, value)
                is Int -> editor.putInt(name, value)
                else -> editor.remove(name)
            }
        }
        editor.apply()
    }

    /** Deletes photos that are not in the list: removed, or added without tapping Done. */
    fun prune(context: Context, id: Int) = deleteExcept(context, id, keys(context, id))

    fun deleteAll(context: Context, id: Int) {
        deleteExcept(context, id, emptyList())
        prefs(context).edit().remove("$id.list").remove("$id.name").remove("$id.hidden").apply()
    }

    /** The name the user gave the widget, or null. */
    fun name(context: Context, id: Int): String? = prefs(context).getString("$id.name", null)

    fun rename(context: Context, id: Int, name: String) =
        prefs(context).edit().putString("$id.name", name.trim().ifEmpty { null }).apply()

    /**
     * Deletes the photos and hides the widget in the app. Android does not let an app remove a widget from the
     * home screen; if the user picks photos for it again, it comes back (see [commit]).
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
            for (field in FIELDS) editor.remove("$key.$field")
        }
        editor.apply()
    }

    fun crop(context: Context, key: String): Crop = prefs(context).run {
        Crop(getFloat("$key.x", 0.5f), getFloat("$key.y", 0.5f), getFloat("$key.w", 1f), getInt("$key.r", 0))
    }

    /** How much [render] scales an upright photo of [w] x [h]. */
    private fun scale(w: Int, h: Int, crop: Crop, width: Int, height: Int): Float {
        val cover = max(width.toFloat() / w, height.toFloat() / h)
        return max(cover, width / (crop.width * w))
    }

    /** Cuts the photo to the widget's exact pixels, rounded corners included, so the launcher only has to draw it. */
    fun render(photo: Bitmap, crop: Crop, width: Int, height: Int, radius: Float): Bitmap {
        val scale = scale(photo.width, photo.height, crop, width, height)
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate(
                clamp(width / 2f - crop.centerX * photo.width * scale, width - photo.width * scale),
                clamp(height / 2f - crop.centerY * photo.height * scale, height - photo.height * scale),
            )
        }
        photo.setHasMipMap(true) // stays smooth when scaled down a lot
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
        }
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(result).drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
        return result
    }

    /** Keeps the frame covered: the position stays between [lowest] (negative) and 0. */
    fun clamp(offset: Float, lowest: Float): Float = max(min(offset, 0f), min(lowest, 0f))

    /** A counter that survives the app being killed. */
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
