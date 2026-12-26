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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Home page: manages the photo widgets on the home screen and adds new ones. */
open class MainActivity : ComponentActivity() {

    private enum class Dialog { SIZE, RENAME, DELETE, PIN_HELP }

    /** Null until the first read finishes. */
    private var widgets by mutableStateOf<List<WidgetPhotos>?>(null)
    private var reading: Job? = null
    private var dialog by mutableStateOf<Dialog?>(null)
    private var dialogWidget by mutableStateOf<Int?>(null) // the widget to rename or delete
    private val snackbar = SnackbarHostState()

    override fun onCreate(state: Bundle?) {
        setTheme(R.style.AppTheme)
        enableEdgeToEdge()
        super.onCreate(state)
        dialog = state?.getString(STATE_DIALOG)?.let(Dialog::valueOf)
        dialogWidget = state?.getInt(STATE_WIDGET)
        setContent {
            FlipFrameTheme {
                HomeScreen(
                    widgets = widgets,
                    snackbar = snackbar,
                    onAdd = {
                        click()
                        dialog = Dialog.SIZE
                    },
                    onView = { id, key -> open(PhotoViewActivity::class.java, id, key) },
                    onEdit = { id -> open(PhotoEditActivity::class.java, id, null) },
                    onRename = {
                        click()
                        dialogWidget = it.id
                        dialog = Dialog.RENAME
                    },
                    onDelete = {
                        click()
                        dialogWidget = it.id
                        dialog = Dialog.DELETE
                    },
                )
                val close = { dialog = null }
                val widget = widgets?.find { it.id == dialogWidget }
                when (dialog) {
                    // The sheet may report its close late, when the pin help is already open
                    Dialog.SIZE -> SizeSheet(onClose = { if (dialog == Dialog.SIZE) close() }) {
                        click()
                        close()
                        pin(it)
                    }
                    // key: a name typed for one widget must never be restored for another
                    Dialog.RENAME -> if (widget != null) key(widget.id) {
                        RenameDialog(widget.name, close) { rename(widget.id, it) }
                    }
                    Dialog.DELETE -> if (widget != null) DeleteDialog(widget.name, close) { delete(widget.id) }
                    Dialog.PIN_HELP -> PinHelpDialog(onSettings = ::openPermissions, onClose = close)
                    null -> {}
                }
            }
        }
        if (state == null && Build.VERSION.SDK_INT >= 31) holdSplash()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putString(STATE_DIALOG, dialog?.name)
        dialogWidget?.let { state.putInt(STATE_WIDGET, it) }
    }

    /** Ids of the placed widgets; tests override this with sample widgets. */
    protected open fun widgetIds(): IntArray = WidgetSize.placedIds(this)

    /** Reads the list again; an older read still running is dropped, so the latest one wins. */
    private fun refresh() {
        reading?.cancel()
        val skip = deleting.toSet() // copied before reading, in case a delete finishes halfway through
        reading = lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) { readWidgets(skip) }
            widgets = list
            // The widget was removed from the home screen while its dialog was open
            val aboutWidget = dialog == Dialog.RENAME || dialog == Dialog.DELETE
            if (aboutWidget && list.none { it.id == dialogWidget }) dialog = null
        }
    }

    private fun readWidgets(skip: Set<Int>): List<WidgetPhotos> {
        val ids = widgetIds().sorted().filterNot { it in skip || PhotoStore.isHidden(this, it) }
        return ids.mapIndexed { index, id ->
            val (width, height) = PhotoWidget.size(this, id)
            WidgetPhotos(
                id = id,
                name = PhotoStore.name(this, id) ?: defaultName(index),
                aspect = width.toFloat() / height,
                photos = PhotoStore.keys(this, id).map { WidgetPhoto(it, PhotoStore.crop(this, it)) },
            )
        }
    }

    private fun defaultName(index: Int) = getString(R.string.widget_name, index + 1)

    private fun click() = Haptics.click(window.decorView)

    private fun confirm() = Haptics.confirm(window.decorView)

    private fun rename(id: Int, name: String) {
        confirm()
        dialog = null
        PhotoStore.rename(this, id, name)
        widgets = widgets?.mapIndexed { index, widget ->
            if (widget.id == id) widget.copy(name = name.trim().ifEmpty { defaultName(index) }) else widget
        }
        refresh()
    }

    private fun delete(id: Int) {
        confirm()
        dialog = null
        widgets = widgets?.filterNot { it.id == id }
        deleting += id
        val context = applicationContext
        background.launch {
            try {
                withContext(Dispatchers.IO) {
                    PhotoStore.hide(context, id)
                    PhotoWidget.update(context, id)
                }
            } finally {
                deleting -= id
            }
        }
        refresh() // the default names count up, so the others may change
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

    // ---- Pinning widgets

    private fun pin(size: WidgetSize) {
        if (pinBlocked()) {
            dialog = Dialog.PIN_HELP
            return
        }
        lifecycleScope.launch {
            // Compare ids from the system, not the list on screen: that one may be old and leaves out deleted widgets
            val before = withContext(Dispatchers.IO) { widgetIds().toSet() }
            val asked = AppWidgetManager.getInstance(this@MainActivity)
                .requestPinAppWidget(size.component(this@MainActivity), null, null)
            if (!asked) {
                snackbar.showSnackbar(getString(R.string.add_manual))
                return@launch
            }
            if (!isXiaomi()) return@launch // the system shows its own dialog, then onResume refreshes the list
            // Xiaomi adds the widget without any feedback, so check for it ourselves
            repeat(10) {
                delay(300)
                if (withContext(Dispatchers.IO) { widgetIds().any { it !in before } }) {
                    refresh()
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
        dialog = null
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
        const val STATE_DIALOG = "dialog"
        const val STATE_WIDGET = "widget"

        /** Outlives the activity, so closing the app does not stop a delete halfway. */
        val background = CoroutineScope(SupervisorJob() + Dispatchers.Main)

        /** Widgets still being deleted; only used on the main thread. */
        val deleting = mutableSetOf<Int>()
    }
}
