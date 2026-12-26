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

/** Home page: manages the photo widgets on the home screen and adds new ones. */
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

    /** Ids of the placed widgets; tests override this with sample widgets. */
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
                .setFlags(0) // same task, so closing returns here
                .putExtra(PhotoWidget.EXTRA_PHOTO, key),
        )
    }

    /** The system removes the splash on the app's first frame, so hold that frame back briefly. */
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
            if (!isXiaomi()) return@launch // the system shows its own dialog, then onResume refreshes the list
            // Xiaomi adds the widget without any feedback, so check for it ourselves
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

    /** Xiaomi silently blocks pinning until the "Home screen shortcuts" permission is allowed. */
    private fun pinBlocked(): Boolean {
        if (!isXiaomi()) return false
        return try {
            // Xiaomi's own permission; Android has no public API to query it
            val mode = AppOpsManager::class.java
                .getMethod("checkOpNoThrow", Integer.TYPE, Integer.TYPE, String::class.java)
                .invoke(getSystemService(AppOpsManager::class.java), XIAOMI_SHORTCUT, Process.myUid(), packageName)
            mode != AppOpsManager.MODE_ALLOWED
        } catch (_: ReflectiveOperationException) {
            false // cannot tell, so just try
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
        const val SPLASH_MS = 600 // long enough for the fan-out animation
        const val XIAOMI_SHORTCUT = 10017
    }
}
