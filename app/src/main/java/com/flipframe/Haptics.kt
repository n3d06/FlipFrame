package com.flipframe

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

/** Light touch feedback. Uses the system's haptics, so it needs no permission and follows the user's setting. */
object Haptics {

    /** Very light: one step passed, such as the next photo or a new position. */
    fun tick(view: View) = play(view, HapticFeedbackConstants.CLOCK_TICK)

    /** A button press. */
    fun click(view: View) = play(view, HapticFeedbackConstants.CONTEXT_CLICK)

    /** A photo is picked up to be dragged. */
    fun grab(view: View) = play(view, HapticFeedbackConstants.LONG_PRESS)

    /** Something finished: saved, added or deleted. */
    fun confirm(view: View) = play(
        view, if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY,
    )

    private fun play(view: View, effect: Int) {
        view.performHapticFeedback(effect)
    }
}
