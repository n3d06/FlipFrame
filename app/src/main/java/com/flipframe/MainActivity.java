package com.flipframe;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.appwidget.AppWidgetManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.provider.Settings;
import android.widget.Toast;

/** Ghim widget ra màn hình chính. */
public class MainActivity extends Activity {

    private static final int XIAOMI_SHORTCUT = 10017;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.main);
        findViewById(R.id.add).setOnClickListener(v -> pin());
    }

    private void pin() {
        if (pinBlocked()) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.pin_blocked)
                    .setMessage(R.string.pin_blocked_help)
                    .setPositiveButton(R.string.pin_settings, (d, w) -> openPermissions())
                    .setNegativeButton(R.string.photo_close, null)
                    .show();
            return;
        }
        boolean asked = AppWidgetManager.getInstance(this)
                .requestPinAppWidget(new ComponentName(this, PhotoWidget.class), null, null);
        if (!asked) {
            Toast.makeText(this, R.string.add_manual, Toast.LENGTH_LONG).show();
        } else if (isXiaomi()) {
            Toast.makeText(this, R.string.added, Toast.LENGTH_LONG).show(); // máy Xiaomi thêm mà không báo gì
        }
    }

    /** Máy Xiaomi chặn ngầm việc thêm ra màn hình chính cho đến khi bật quyền "Lối tắt màn hình chính". */
    private boolean pinBlocked() {
        if (!isXiaomi()) return false;
        try {
            // Quyền riêng của Xiaomi, Android không có hàm công khai để hỏi
            Object mode = AppOpsManager.class
                    .getMethod("checkOpNoThrow", int.class, int.class, String.class)
                    .invoke(getSystemService(AppOpsManager.class), XIAOMI_SHORTCUT, Process.myUid(), getPackageName());
            return !Integer.valueOf(AppOpsManager.MODE_ALLOWED).equals(mode);
        } catch (ReflectiveOperationException e) {
            return false; // không hỏi được thì cứ thử thêm
        }
    }

    private static boolean isXiaomi() {
        return "xiaomi".equalsIgnoreCase(Build.MANUFACTURER);
    }

    private void openPermissions() {
        try {
            startActivity(new Intent("miui.intent.action.APP_PERM_EDITOR")
                    .putExtra("extra_pkgname", getPackageName()));
        } catch (ActivityNotFoundException | SecurityException e) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
        }
    }
}
