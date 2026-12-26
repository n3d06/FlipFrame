package com.flipframe

import android.app.AppOpsManager
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Trang chính: quản lý các widget ảnh đang có trên màn hình chính và thêm widget mới. */
open class MainActivity : ComponentActivity() {

    private var widgets by mutableStateOf(emptyList<WidgetPhotos>())
    private var choosingSize by mutableStateOf(false)
    private var renaming by mutableStateOf<WidgetPhotos?>(null)
    private var deleting by mutableStateOf<WidgetPhotos?>(null)
    private var pinHelp by mutableStateOf(false)
    private val snackbar = SnackbarHostState()

    override fun onCreate(state: Bundle?) {
        setTheme(R.style.AppTheme)
        enableEdgeToEdge()
        super.onCreate(state)
        widgets = readWidgets()
        setContent {
            FlipFrameTheme {
                HomeScreen(
                    widgets = widgets,
                    snackbar = snackbar,
                    onAdd = {
                        click()
                        choosingSize = true
                    },
                    onView = { id, key -> open(PhotoViewActivity::class.java, id, key) },
                    onEdit = { id -> open(PhotoEditActivity::class.java, id, null) },
                    onRename = {
                        click()
                        renaming = it
                    },
                    onDelete = {
                        click()
                        deleting = it
                    },
                )
                if (choosingSize) {
                    SizeSheet(onClose = { choosingSize = false }) {
                        click()
                        choosingSize = false
                        pin(it)
                    }
                }
                renaming?.let { widget ->
                    RenameDialog(widget.name, onClose = { renaming = null }) { rename(widget.id, it) }
                }
                deleting?.let { widget ->
                    DeleteDialog(widget.name, onClose = { deleting = null }) { delete(widget.id) }
                }
                if (pinHelp) PinHelpDialog(onSettings = ::openPermissions, onClose = { pinHelp = false })
            }
        }
        if (state == null && Build.VERSION.SDK_INT >= 31) holdSplash()
    }

    override fun onResume() {
        super.onResume()
        widgets = readWidgets()
    }

    /** Mã các widget đang đặt; bản thử nghiệm thay bằng widget mẫu. */
    protected open fun widgetIds(): IntArray = WidgetSize.placedIds(this)

    private fun readWidgets() = widgetIds().sorted().filterNot { PhotoStore.isHidden(this, it) }.mapIndexed { index, id ->
        val (width, height) = PhotoWidget.size(this, id)
        WidgetPhotos(
            id = id,
            name = PhotoStore.name(this, id) ?: getString(R.string.widget_name, index + 1),
            aspect = width.toFloat() / height,
            photos = PhotoStore.keys(this, id).map { WidgetPhoto(it, PhotoStore.crop(this, it)) },
        )
    }

    private fun click() = Haptics.click(window.decorView)

    private fun confirm() = Haptics.confirm(window.decorView)

    private fun rename(id: Int, name: String) {
        confirm()
        renaming = null
        PhotoStore.rename(this, id, name)
        widgets = readWidgets()
    }

    private fun delete(id: Int) {
        confirm()
        deleting = null
        PhotoStore.hide(this, id)
        lifecycleScope.launch(Dispatchers.IO) { PhotoWidget.update(applicationContext, id) }
        widgets = readWidgets()
    }

    private fun open(activity: Class<*>, id: Int, key: String?) {
        click()
        startActivity(
            PhotoWidget.intent(this, activity, id)
                .setFlags(0) // cùng chồng màn hình, để đóng xong quay lại đây
                .putExtra(PhotoWidget.EXTRA_PHOTO, key),
        )
    }

    /** Hệ thống gỡ splash khi app vẽ khung hình đầu tiên, nên hoãn khung hình đó một chút. */
    private fun holdSplash() {
        val content = findViewById<View>(android.R.id.content)
        val end = SystemClock.uptimeMillis() + SPLASH_MS
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (SystemClock.uptimeMillis() < end) return false
                content.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    // ---- Ghim widget

    private fun pin(size: WidgetSize) {
        if (pinBlocked()) {
            pinHelp = true
            return
        }
        val before = widgets.size
        val asked = AppWidgetManager.getInstance(this)
            .requestPinAppWidget(size.component(this), null, null)
        lifecycleScope.launch {
            if (!asked) {
                snackbar.showSnackbar(getString(R.string.add_manual))
                return@launch
            }
            if (!isXiaomi()) return@launch // hệ thống tự hiện hộp xác nhận, xong thì onResume cập nhật
            // Máy Xiaomi thêm mà không báo gì, nên tự xem widget mới đã có chưa
            repeat(10) {
                delay(300)
                widgets = readWidgets()
                if (widgets.size > before) {
                    confirm()
                    snackbar.showSnackbar(getString(R.string.added))
                    return@launch
                }
            }
            snackbar.showSnackbar(getString(R.string.add_manual))
        }
    }

    /** Máy Xiaomi chặn ngầm việc thêm ra màn hình chính cho đến khi bật quyền "Lối tắt màn hình chính". */
    private fun pinBlocked(): Boolean {
        if (!isXiaomi()) return false
        return try {
            // Quyền riêng của Xiaomi, Android không có hàm công khai để hỏi
            val mode = AppOpsManager::class.java
                .getMethod("checkOpNoThrow", Integer.TYPE, Integer.TYPE, String::class.java)
                .invoke(getSystemService(AppOpsManager::class.java), XIAOMI_SHORTCUT, Process.myUid(), packageName)
            mode != AppOpsManager.MODE_ALLOWED
        } catch (_: ReflectiveOperationException) {
            false // không hỏi được thì cứ thử thêm
        }
    }

    private fun isXiaomi() = Build.MANUFACTURER.equals("xiaomi", ignoreCase = true)

    private fun openPermissions() {
        pinHelp = false
        val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        try {
            startActivity(Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", packageName))
        } catch (_: ActivityNotFoundException) {
            startActivity(appInfo)
        } catch (_: SecurityException) {
            startActivity(appInfo)
        }
    }

    private companion object {
        const val SPLASH_MS = 600 // đủ cho hiệu ứng xòe ảnh chạy hết
        const val XIAOMI_SHORTCUT = 10017
    }
}
