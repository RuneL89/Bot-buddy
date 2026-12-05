package com.botbuddy.mobile.ui

import android.view.HapticFeedbackConstants
import android.view.View

/**
 * R2-08 (A11Y-05, APPR-12): the app's haptic vocabulary, one place. Compose 1.7's
 * [androidx.compose.ui.hapticfeedback.HapticFeedbackType] only offers LongPress and
 * TextHandleMove — it has no Confirm/Reject semantics — so the distinct decisions the
 * plan calls for ride on the platform's View constants (API 30+; minSdk is 34):
 *
 * - send → tick (CLOCK_TICK): light, "it went"
 * - stop → firm (LONG_PRESS): heavier, "it halted"
 * - approve → CONFIRM: the platform's "yes" buzz
 * - deny → REJECT: the platform's "no" buzz, distinct from CONFIRM
 * - hold-to-confirm progress → quarter ticks (already TextHandleMove, see ApprovalsScreen)
 *
 * Each helper is a no-op when the system has no vibrator, like View.performHapticFeedback.
 */

fun View.hapticSendTick() {
    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
}

fun View.hapticStopFirm() {
    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
}

fun View.hapticApprove() {
    performHapticFeedback(HapticFeedbackConstants.CONFIRM)
}

fun View.hapticDeny() {
    performHapticFeedback(HapticFeedbackConstants.REJECT)
}
