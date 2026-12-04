package com.botbuddy.mobile.data

/**
 * Hold-to-confirm math for "Always allow" (APPR-04, gate D-06): a standing rule must be a
 * deliberate gesture, not a tap beside two other buttons. The gesture is 600 ms — long
 * enough to be intentional, short enough to not feel like a chore. Pure object so the JVM
 * test suite pins the mapping the ring animation runs on.
 */
object HoldConfirm {

    /** How long the button must be held before the rule is created. */
    const val HOLD_MS = 600L

    /** Elapsed hold milliseconds → ring fraction, clamped to 0..1. Negative reads as 0. */
    fun fraction(elapsedMs: Long): Float =
        (elapsedMs.toFloat() / HOLD_MS).coerceIn(0f, 1f)
}
