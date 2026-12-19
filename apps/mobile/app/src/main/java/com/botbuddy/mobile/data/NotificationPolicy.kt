package com.botbuddy.mobile.data

/**
 * Pure notification rules (Android-only refinement): a notification is only ever
 * about work that is finished or an action the owner must take. In-progress never
 * notifies; only the static foreground-service link remains in the bar.
 */

/** The connection channel's text is static — no working/progress updates. */
const val LINK_STATUS_TEXT = "Connected to your laptop over Tailscale"

fun isFinishedRunStatus(status: String): Boolean = status == "completed" || status == "failed"

/**
 * Only `wait_for_owner` requires the owner. Timers, email replies, page/file watches,
 * and vault captures either finish on their own or have their own dedicated alerts.
 */
fun waitNeedsOwner(waitKind: String): Boolean = waitKind == "owner"

/** A background-origin vault capture is the actionable case (chat/phone stays in-app). */
fun vaultRequestNeedsOwner(origin: String, expiresAt: String): Boolean =
    expiresAt.isNotEmpty() || origin in VAULT_BACKGROUND_ORIGINS

/**
 * Finished run result: only completed/failed, only while the app is in the background,
 * and not for a routine run (the routine's own finished notification is the one alert).
 */
fun shouldPostRunResult(status: String, appInForeground: Boolean, routineRun: Boolean): Boolean =
    !appInForeground && isFinishedRunStatus(status) && !routineRun

fun shouldPostRoutineResult(status: String, appInForeground: Boolean): Boolean =
    !appInForeground && (status == "done" || status == "failed")
