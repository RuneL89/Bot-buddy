package com.botbuddy.mobile.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The once-per-install prompt gates that hang off the first COMPLETED run (NTF-06 for
 * notifications, F-35 for the battery-optimisation ask). Pure Kotlin — no Android
 * classes — so the JVM suite pins the timing: both prompts fire exactly once, after the
 * first value, never at pairing. AppGraph wires the flags to ConnectionStore.
 */
class FirstReplyGates(
    private val notificationSeen: () -> Boolean,
    private val batterySeen: () -> Boolean,
    private val markNotificationSeen: () -> Unit,
    private val markBatterySeen: () -> Unit,
) {

    private val _notificationPromptNeeded = MutableStateFlow(false)
    val notificationPromptNeeded: StateFlow<Boolean> = _notificationPromptNeeded

    private val _batteryPromptNeeded = MutableStateFlow(false)
    val batteryPromptNeeded: StateFlow<Boolean> = _batteryPromptNeeded

    /** The ChatStore.onFirstSuccessfulReply hook's body. */
    fun onFirstSuccessfulReply() {
        if (!notificationSeen()) {
            markNotificationSeen()
            _notificationPromptNeeded.value = true
        }
        if (!batterySeen()) {
            markBatterySeen()
            _batteryPromptNeeded.value = true
        }
    }

    /** The activity consumed the gate (the prompt was shown, or must not re-show). */
    fun consumeNotificationPrompt() {
        _notificationPromptNeeded.value = false
    }

    fun consumeBatteryPrompt() {
        _batteryPromptNeeded.value = false
    }
}
