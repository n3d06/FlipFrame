package com.flipframe

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import com.flipframe.PhotoStore.Crop
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.max
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Native graphics: real WebP files, ImageDecoder and drawing instead of stubs
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoStoreTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val prefs: SharedPreferences = context.getSharedPreferences("photo", Context.MODE_PRIVATE)
    private val crop = Crop(0.3f, 0.6f, 0.5f, 3)

    private fun file(key: String) = File(context.filesDir, "photo_$key.webp")
    private fun touch(key: String) = key.also { file(it).writeText("photo") }
    private fun files() = context.filesDir.list().orEmpty().filter { it.endsWith(".webp") }.toSet()

    @Test
    fun readsWhatInstalledVersionsStored() {
        touch("7_a")
        touch("7_b")
        prefs.edit().putString("7.list", "7_b,7_gone,7_a").putString("7.name", "Family")
            .putFloat("7_b.x", 0.3f).putFloat("7_b.y", 0.6f).putFloat("7_b.w", 0.5f).putInt("7_b.r", 3).commit()

        assertEquals(listOf("7_b", "7_a"), PhotoStore.keys(context, 7))
        assertEquals("Family", PhotoStore.name(context, 7))
        assertEquals(crop, PhotoStore.crop(context, "7_b"))
        assertEquals(Crop.whole(0), PhotoStore.crop(context, "7_a"))
    }

    @Test
    fun storesUnderTheSameNamesAndTypes() {
        touch("7_a")
        PhotoStore.commit(context, 7, linkedMapOf("7_a" to crop))
        PhotoStore.rename(context, 7, " Family ")
        PhotoStore.nextTurn(context)

        val expected = mapOf<String, Any>(
            "7.list" to "7_a", "7.name" to "Family", "turn" to 1,
            "7_a.x" to 0.3f, "7_a.y" to 0.6f, "7_a.w" to 0.5f, "7_a.r" to 3,
        )
        assertEquals(expected, prefs.all)
    }

    @Test
    fun addWritesTheWholePhotoOutsideTheList() {
        val key = PhotoStore.add(context, 7, picture(60, 40))

        assertTrue(key.startsWith("7_"))
        assertEquals(setOf("photo_$key.webp"), files())
        val photo = PhotoStore.load(context, key)
        assertEquals(60 to 40, photo.width to photo.height)
        assertEquals(emptyList<String>(), PhotoStore.keys(context, 7))
    }

    @Test
    fun addLeavesNoFileWhenCompressReturnsFalse() {
        val tooWide = Bitmap.createBitmap(16384, 1, Bitmap.Config.ARGB_8888) // WebP ends at 16383
        assertThrows(IOException::class.java) { PhotoStore.add(context, 7, tooWide) }
        assertEquals(emptySet<String>(), files())
    }

    @Test
    fun addLeavesNoFileWhenCompressThrows() {
        val recycled = picture(4, 4).apply { recycle() }
        assertThrows(IOException::class.java) { PhotoStore.add(context, 7, recycled) }
        assertEquals(emptySet<String>(), files())
    }

    @Test
    fun pruneOnlyDeletesUnlistedPhotosOfThatWidget() {
        for (key in listOf("7_a", "7_b", "77_a")) touch(key)
        PhotoStore.commit(context, 7, linkedMapOf("7_a" to crop, "7_b" to crop))
        prefs.edit().putString("7.list", "7_a").commit()

        PhotoStore.prune(context, 7)

        assertEquals(setOf("photo_7_a.webp", "photo_77_a.webp"), files())
        assertTrue(prefs.contains("7_a.x"))
        for (field in listOf("x", "y", "w", "r")) assertFalse(prefs.contains("7_b.$field"))
    }

    @Test
    fun hiddenWidgetReturnsOnCommit() {
        touch("7_a")
        PhotoStore.commit(context, 7, mapOf("7_a" to crop))
        PhotoStore.hide(context, 7)
        assertTrue(prefs.getBoolean("7.hidden", false))
        assertTrue(PhotoStore.isHidden(context, 7))
        assertEquals(emptySet<String>(), files())

        touch("7_b")
        PhotoStore.commit(context, 7, mapOf("7_b" to crop))
        assertFalse(PhotoStore.isHidden(context, 7))
        assertEquals(listOf("7_b"), PhotoStore.keys(context, 7))
    }

    @Test
    fun failedCommitKeepsTheOldState() {
        touch("7_a")
        touch("7_b")
        PhotoStore.commit(context, 7, linkedMapOf("7_a" to crop, "7_b" to crop))
        touch("7_c")
        val before = prefs.all.toMap()

        // A folder in place of the file makes Android's own write fail; the .bak is what it falls back to
        val stored = File(context.dataDir, "shared_prefs/photo.xml")
        val backup = File(stored.path + ".bak")
        assertTrue(stored.renameTo(backup))
        val saved = backup.readText()
        assertTrue(File(stored, "blocked").mkdirs())

        val changed = linkedMapOf("7_c" to Crop.whole(1), "7_a" to Crop.whole(2))
        assertThrows(IOException::class.java) { PhotoStore.commit(context, 7, changed) }

        assertEquals(setOf("photo_7_a.webp", "photo_7_b.webp", "photo_7_c.webp"), files())
        assertEquals(before, prefs.all)
        assertEquals(saved, backup.readText())
        // Closing the editor prunes: only the photo that was never saved may go
        PhotoStore.prune(context, 7)
        assertEquals(setOf("photo_7_a.webp", "photo_7_b.webp"), files())

        assertTrue(stored.deleteRecursively())
        PhotoStore.commit(context, 7, mapOf("7_a" to crop))
        assertEquals(listOf("7_a"), PhotoStore.keys(context, 7))
    }

    @Test
    fun clampKeepsTheFrameCovered() {
        assertEquals(0f, PhotoStore.clamp(5f, -10f), 0f)
        assertEquals(-10f, PhotoStore.clamp(-15f, -10f), 0f)
        assertEquals(-4f, PhotoStore.clamp(-4f, -10f), 0f)
        assertEquals(0f, PhotoStore.clamp(-1f, 0.01f), 0f) // rounding can make the photo a hair too small
    }

    @Test
    fun cutFramesLikeAFullSizeRender() {
        val crops = listOf(Crop.whole(0), Crop(0.35f, 0.6f, 0.5f, 0), Crop(0.9f, 0.1f, 0.7f, 0))
        for ((w, h) in listOf(1200 to 800, 700 to 1300)) {
            val key = PhotoStore.add(context, 7, picture(w, h))
            for (turn in 0..3) for (base in crops) for ((width, height) in listOf(120 to 200, 210 to 90)) {
                val crop = base.copy(turn = turn)
                PhotoStore.commit(context, 7, mapOf(key to crop))
                val full = PhotoStore.render(PhotoStore.load(context, key), crop, width, height, 0f)
                val cut = PhotoWidget.cut(context, key, width, height, 0f)
                val worst = difference(full, cut)
                assertTrue("$w x $h, $crop in $width x $height differs by $worst", worst <= 6)
            }
            PhotoStore.deleteAll(context, 7)
        }
    }

    @Test
    fun decodesNoMoreAndNoLessThanTheFrameNeeds() {
        val key = PhotoStore.add(context, 7, picture(1200, 800))
        fun size(crop: Crop, width: Int, height: Int) =
            PhotoStore.loadForFrame(context, key, crop, width, height).let { it.width to it.height }

        assertEquals(300 to 200, size(Crop.whole(0), 300, 100))
        assertEquals(600 to 400, size(Crop.whole(0).copy(width = 0.5f), 300, 100))
        assertEquals(200 to 300, size(Crop.whole(1), 200, 100)) // on its side
        assertEquals(1200 to 800, size(Crop.whole(0).copy(width = 0.1f), 300, 100)) // never enlarged
    }

    @Test
    fun renderRoundsTheCorners() {
        val result = PhotoStore.render(picture(300, 300), Crop.whole(0), 100, 100, 24f)
        assertEquals(0, Color.alpha(result.getPixel(0, 0)))
        assertArrayEquals(
            intArrayOf(255, 255), intArrayOf(Color.alpha(result.getPixel(50, 0)), Color.alpha(result.getPixel(50, 50))),
        )
    }

    /** Red grows to the right and green downwards, so every place and direction has its own color. */
    private fun picture(width: Int, height: Int): Bitmap {
        val pixels = IntArray(width * height) { Color.rgb(it % width * 255 / width, it / width * 255 / height, 128) }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun difference(a: Bitmap, b: Bitmap): Int {
        assertEquals(a.width to a.height, b.width to b.height)
        var worst = 0
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            worst = max(worst, max(abs(Color.red(p) - Color.red(q)), abs(Color.green(p) - Color.green(q))))
        }
        return worst
    }
}
