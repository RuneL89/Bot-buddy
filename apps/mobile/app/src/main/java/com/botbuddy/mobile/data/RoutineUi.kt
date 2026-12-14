package com.botbuddy.mobile.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure helpers for Routines v2 (R3-04, AUTO-01/02/03): the schedule text on the list
 * rows and the briefing extraction for the detail view. No Android classes — JVM tests
 * pin both exactly.
 */

/**
 * The trigger spec the host joins onto every /routines row as the STRING `spec_json`
 * (cron, timezone, nextRunAt, …). Parsed defensively: an absent or corrupt spec reads
 * as an empty object, never a thrown exception mid-render.
 */
fun parseRoutineSpec(row: JSONObject): JSONObject =
    runCatching { JSONObject(row.optText("spec_json")) }.getOrNull() ?: JSONObject()

/**
 * F-34: the cron expression as words ("Every day · 09:00"), never the raw "0 9 * * *".
 * Covers the shapes the desktop and presets actually write — daily, weekdays, weekends,
 * hourly, minute-steps, named weekdays — and degrades to an honest "Custom schedule"
 * for anything rarer (never a crash, never the cron string).
 */
fun routineScheduleWords(cron: String): String {
    val parts = cron.trim().split(Regex("\\s+"))
    if (parts.size != 5) return if (cron.isBlank()) "" else "Custom schedule"
    val (minutePart, hourPart, domPart, monPart, dowPart) = parts.map { it.trim() }
    if (domPart != "*" || monPart != "*") return "Custom schedule"
    val time = if (hourPart.contains(Regex("[*,/]")) || minutePart.contains(Regex("[*,/]"))) "" else {
        val hour = hourPart.toIntOrNull() ?: return "Custom schedule"
        val minute = minutePart.toIntOrNull() ?: return "Custom schedule"
        if (hour !in 0..23 || minute !in 0..59) return "Custom schedule"
        "%02d:%02d".format(hour, minute)
    }
    val everyDay = dowPart == "*"
    val weekdays = dowPart == "1-5"
    val weekends = dowPart == "0,6" || dowPart == "6,0"
    return when {
        everyDay && time.isNotEmpty() -> if (time == "00:00") "Every day · midnight" else "Every day · $time"
        weekdays && time.isNotEmpty() -> "Weekdays · $time"
        weekends && time.isNotEmpty() -> "Weekends · $time"
        everyDay && hourPart == "*" && minutePart.startsWith("*/") -> {
            val step = minutePart.removePrefix("*/").toIntOrNull()
            if (step != null && step > 0) "Every $step min" else "Custom schedule"
        }
        everyDay && hourPart == "*" && minutePart == "0" -> "Every hour"
        else -> "Custom schedule"
    }
}

/**
 * F-34: the next occurrence computed FROM NOW (the host's stored nextRunAt goes stale
 * when the laptop sleeps). Supports the same shapes as [routineScheduleWords]' daily
 * family; returns 0 when the cron is out of scope (the caller falls back to the spec).
 */
fun routineNextRunFromCron(cron: String, nowMs: Long, zone: ZoneId): Long {
    val parts = cron.trim().split(Regex("\\s+"))
    if (parts.size != 5) return 0L
    val (minutePart, hourPart, domPart, monPart, dowPart) = parts.map { it.trim() }
    if (domPart != "*" || monPart != "*") return 0L
    val minute = minutePart.toIntOrNull() ?: return 0L
    val hour = hourPart.toIntOrNull() ?: return 0L
    if (hour !in 0..23 || minute !in 0..59) return 0L
    val wantedDays = when (dowPart) {
        "*" -> null
        "1-5" -> setOf(1, 2, 3, 4, 5)
        "0,6", "6,0" -> setOf(0, 6)
        else -> dowPart.split(',').mapNotNull { it.toIntOrNull() }.toSet().takeIf { it.isNotEmpty() } ?: return 0L
    }
    var candidate = java.time.LocalDate.ofInstant(java.time.Instant.ofEpochMilli(nowMs), zone)
    val today = candidate
    for (dayOffset in 0..7) {
        candidate = today.plusDays(dayOffset.toLong())
        if (wantedDays != null && candidate.dayOfWeek.value % 7 !in wantedDays) continue // JVM Mon=1..Sun=7; cron Sun=0
        val at = candidate.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
        if (at > nowMs) return at
    }
    return 0L
}

/**
 * F-34: the "next <when>" text — recomputed from the cron when it is in scope, else the
 * spec's stored nextRunAt (only when still in the future). Tomorrow reads "tomorrow 08:00".
 */
fun routineNextText(
    cron: String,
    specNextIso: String,
    nowMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    val ms = routineNextRunFromCron(cron, nowMs, zone).takeIf { it > 0L }
        ?: parseIsoMs(specNextIso).takeIf { it > nowMs }
        ?: return ""
    val local = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), zone)
    val today = java.time.LocalDate.ofInstant(java.time.Instant.ofEpochMilli(nowMs), zone)
    val day = when (local.toLocalDate()) {
        today -> ""
        today.plusDays(1) -> "tomorrow "
        else -> java.time.format.DateTimeFormatter.ofPattern("EEE ", locale).format(local)
    }
    val time = java.time.format.DateTimeFormatter.ofPattern("HH:mm", locale).format(local)
    return "$day$time"
}

/**
 * The schedule line for a list row: the schedule as words ("Every day · 09:00") plus a
 * `next` computed from now (F-34). Blank parts are skipped; a triggered routine without
 * a cron shows only its trigger kind.
 */
fun routineScheduleText(
    row: JSONObject,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    val spec = parseRoutineSpec(row)
    val cron = spec.optText("cron")
    val words = routineScheduleWords(cron)
    val next = routineNextText(cron, spec.optText("nextRunAt"), nowMs, zone, locale)
    val triggerKind = row.optText("trigger_kind")
    return listOfNotNull(
        words.takeIf { it.isNotBlank() },
        triggerKind.takeIf { it.isNotBlank() && triggerKind != "cron" },
        next.takeIf { it.isNotBlank() }?.let { "next $it" },
    ).joinToString(" · ")
}

/**
 * The last briefing (AUTO-02): the final real assistant message of a routine run's
 * session, from GET /messages. Placeholder sentinel rows and pending tails are skipped,
 * and an empty/failed fetch reads as "" — the detail view renders its own empty state.
 */
fun lastAssistantBriefing(messagesBody: String): String {
    val array = runCatching { JSONArray(messagesBody) }.getOrNull() ?: return ""
    for (index in array.length() - 1 downTo 0) {
        val row = array.optJSONObject(index) ?: continue
        if (row.optText("role") != "assistant") continue
        if (row.optBoolean("pending")) continue
        val content = row.optText("content").trim()
        if (content.isEmpty() || content == PLACEHOLDER_TEXT) continue
        return content
    }
    return ""
}

/**
 * One line for a routine run in the history (AUTO-01): "✓ done · 08:00 · briefed" —
 * status glyph, clock/relative stamp, and the summary's first line. Unknown stamps
 * degrade to the summary alone; nothing renders as "null".
 */
fun routineRunLine(
    run: JSONObject,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    val status = run.optText("status").ifBlank { "unknown" }
    val glyph = when (status) {
        "done" -> "✓"
        "failed" -> "✗"
        else -> "·"
    }
    val started = run.optText("started_at")
    val ms = parseIsoMs(started)
    val stamp = if (ms > 0L) {
        val local = java.time.LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)
        val today = LocalDate.ofInstant(Instant.ofEpochMilli(nowMs), zone)
        val pattern = if (local.toLocalDate() == today) "HH:mm" else "d MMM HH:mm"
        DateTimeFormatter.ofPattern(pattern, locale).format(local)
    } else {
        ""
    }
    val summary = run.optText("summary").lines().firstOrNull { it.isNotBlank() }?.take(80) ?: ""
    return listOfNotNull(glyph, status, stamp.takeIf { it.isNotBlank() }, summary.takeIf { it.isNotBlank() }).joinToString(" · ")
}

/**
 * The "Bot:" chip row on the Routines screen filters the list to the selected bot
 * (2026-12-14 owner report: the chips only picked the bot for new routines, so the list
 * still showed every bot's routines). Blank botId keeps every row (bots not loaded yet,
 * or a single-bot setup with no chips).
 */
fun filterRoutinesByBot(routines: List<JSONObject>, botId: String): List<JSONObject> =
    if (botId.isBlank()) routines else routines.filter { it.optText("bot_id") == botId }
