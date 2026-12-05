package com.botbuddy.mobile.data

import org.json.JSONObject

/**
 * HW-1 phone side (sprint 8): the `GET /system` payload as a value object plus the exact
 * strings Hub ▸ Laptop renders. Parsing and formatting are pure and JVM-tested — the
 * screen itself only fetches and draws (STAT-03/04: laptop power, lock, autonomy and the
 * remote gate become visible on the phone; approval mode becomes readable, HOST-04).
 */
data class LaptopStatus(
    /** 0-100, or null when the laptop has no battery / the probe failed. */
    val batteryPercent: Int?,
    /** On AC power, or null when unknown. */
    val charging: Boolean?,
    val sessionLocked: Boolean,
    val remoteControlEnabled: Boolean,
    val autonomyPaused: Boolean,
    val runningRuns: Int,
    val hostVersion: String,
    val uptimeSeconds: Long,
    val deviceName: String,
)

/** Tolerant parse: a missing or malformed field never crashes the Hub — it degrades. */
fun parseLaptopStatus(body: String): LaptopStatus? = runCatching {
    val json = JSONObject(body)
    LaptopStatus(
        // JSONObject.isNull is true for both JSON null and an absent key, so one check
        // covers "the laptop has no battery" and "the field never arrived".
        batteryPercent = if (json.isNull("batteryPercent")) null else json.optInt("batteryPercent"),
        charging = if (json.isNull("charging")) null else json.optBoolean("charging"),
        sessionLocked = json.optBoolean("sessionLocked", false),
        remoteControlEnabled = json.optBoolean("remoteControlEnabled", true),
        autonomyPaused = json.optBoolean("autonomyPaused", false),
        runningRuns = json.optInt("runningRuns", 0),
        hostVersion = json.optString("hostVersion"),
        uptimeSeconds = json.optLong("uptimeSeconds", 0L),
        deviceName = json.optString("deviceName"),
    )
}.getOrNull()

/** One Hub row: a label and the human answer for it. */
data class StatusRow(val label: String, val value: String)

/**
 * The Laptop screen's state rows, in display order. Battery honesty rule: "Unknown" when
 * the host reported no battery (a desktop PC) — never a fabricated number.
 */
fun laptopStatusRows(status: LaptopStatus): List<StatusRow> = listOf(
    StatusRow(
        "Power",
        when {
            status.batteryPercent == null -> "Unknown (no battery reported)"
            status.charging == true -> "${status.batteryPercent}% · charging"
            else -> "${status.batteryPercent}% on battery"
        },
    ),
    StatusRow("Session lock", if (status.sessionLocked) "Locked" else "Unlocked"),
    StatusRow("Autonomy", if (status.autonomyPaused) "Paused — Buddy asks before every step" else "Active"),
    StatusRow("Remote control", if (status.remoteControlEnabled) "Enabled" else "Disabled"),
    StatusRow(
        "Runs now",
        if (status.runningRuns == 0) "None" else "${status.runningRuns} running",
    ),
)

/** "2 h 5 m"-style uptime; under a minute stays honest as "<1 m". */
fun formatUptime(seconds: Long): String = when {
    seconds < 60 -> "<1 m"
    seconds < 3600 -> {
        val minutes = seconds / 60
        if (minutes == 1L) "1 m" else "$minutes m"
    }
    else -> {
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        if (minutes == 0L) "${hours} h" else "$hours h $minutes m"
    }
}

/** The desktop's approval modes in plain words (STAT-04); an unknown value shows raw. */
fun approvalModeLabel(value: String?): String = when (value) {
    null, "", "auto_review" -> "Auto Review (asks for anything risky)"
    "read_only" -> "Read only"
    "run_everything" -> "Run everything"
    else -> value
}

/** The model picker's "Automatic" = ZCode's own default; a chosen model shows as-is. */
fun defaultModelLabel(value: String?): String =
    if (value.isNullOrBlank()) "Automatic (ZCode's default)" else value
