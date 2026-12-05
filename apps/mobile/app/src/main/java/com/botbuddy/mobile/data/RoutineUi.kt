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
 * The schedule line for a list row: "cron · next <when>". `next` reuses the chats
 * drawer's relative vocabulary (HH:mm today, Yesterday, weekday, d MMM) so the whole
 * app speaks one time dialect. Blank parts are skipped; a triggered routine without a
 * cron shows only its trigger kind.
 */
fun routineScheduleText(
    row: JSONObject,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    val spec = parseRoutineSpec(row)
    val cron = spec.optText("cron")
    val next = sessionRelativeTime(spec.optText("nextRunAt"), nowMs, zone, locale)
    val triggerKind = row.optText("trigger_kind")
    return listOfNotNull(
        cron.takeIf { it.isNotBlank() }?.let { "cron $it" },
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
