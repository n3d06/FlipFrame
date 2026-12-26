package com.flipframe

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

/** Rung nhẹ khi chạm. Dùng rung của hệ thống nên không cần quyền và tự tắt khi người dùng tắt rung chạm. */
object Haptics {

    /** Rất nhẹ: qua một nấc, như sang ảnh khác hay đổi chỗ. */
    fun tick(view: View) = play(view, HapticFeedbackConstants.CLOCK_TICK)

    /** Bấm nút. */
    fun click(view: View) = play(view, HapticFeedbackConstants.CONTEXT_CLICK)

    /** Nhấc một ảnh lên để kéo. */
    fun grab(view: View) = play(view, HapticFeedbackConstants.LONG_PRESS)

    /** Xong việc: đã lưu, đã thêm, đã xóa. */
    fun confirm(view: View) = play(
        view, if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY,
    )

    private fun play(view: View, effect: Int) {
        view.performHapticFeedback(effect)
    }
}
