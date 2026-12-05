package com.botbuddy.mobile.data

/**
 * Pure logic for the Activity log v2 (R3-03, TASK-01/05/07): rows grouped by run,
 * humanised phrases (the same [actionPhrase]/[humaniseToolName] vocabulary the run card
 * and tool chips use), per-entry status, and the raw JSON kept one toggle away. No
 * Android classes — the JVM tests pin grouping, pairing and phrases exactly.
 */

enum class ActivityStatus { RUNNING, OK, FAILED }

/** One rendered activity row: the host's raw item plus its display derivation. */
data class ActivityEntry(
    val item: ActivityUi,
    /** The humanised sentence ("Reading the page", the result summary, …). */
    val phrase: String,
    val status: ActivityStatus,
    /** use→result duration for a paired tool call; 0 otherwise. */
    val durationMs: Long,
    /** The raw payload behind the "details" toggle (TASK-05) — args JSON or the detail. */
    val rawJson: String,
)

/** One card of the activity feed: a run's rows, or a standalone non-run row. */
data class ActivityGroup(
    /** Stable LazyColumn key (TASK-07): run id, or ts+kind for standalone rows. */
    val key: String,
    /** Header text: "Run · <relative time> · N steps", or the row's kind label. */
    val label: String,
    val isRun: Boolean,
    /** Newest-first, ready to render. */
    val entries: List<ActivityEntry>,
)

/** Relative stamp for a feed row: "now", "4 min", "2 h", "Yesterday 14:32", "3 Dec 14:32". */
fun activityRelativeTime(
    iso: String,
    nowMs: Long = System.currentTimeMillis(),
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    locale: java.util.Locale = java.util.Locale.getDefault(),
): String = activityRelativeTimeMs(parseIsoMs(iso), nowMs, zone, locale)

fun activityRelativeTimeMs(
    ms: Long,
    nowMs: Long = System.currentTimeMillis(),
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    locale: java.util.Locale = java.util.Locale.getDefault(),
): String {
    if (ms <= 0L) return ""
    val age = nowMs - ms
    if (age < 0L) return "now" // clock skew between phone and laptop
    if (age < 60_000L) return "now"
    if (age < 60 * 60_000L) return "${age / 60_000L} min"
    if (age < 24 * 60 * 60_000L) return "${age / (60 * 60_000L)} h"
    val local = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), zone)
    val today = java.time.LocalDate.ofInstant(java.time.Instant.ofEpochMilli(nowMs), zone)
    val pattern = if (local.toLocalDate() == today.minusDays(1)) "'Yesterday' HH:mm" else "d MMM HH:mm"
    return java.time.format.DateTimeFormatter.ofPattern(pattern, locale).format(local)
}

/**
 * The sentence for one row (TASK-01): tool calls speak the run-card's [actionPhrase]
 * vocabulary; results/errors show their summary; everything else keeps its host title.
 * A blank summary never renders as "null" or "Result: tool" — the humanised tool name
 * stands in.
 */
fun activityPhrase(item: ActivityUi): String = when (item.kind) {
    "tool" -> {
        val tool = item.tool.ifBlank { item.title.removePrefix("Tool: ") }
        actionPhrase(tool, item.args.ifBlank { item.detail })
    }
    "result", "error" -> item.detail.ifBlank {
        humaniseToolName(item.tool.ifBlank { item.title.removePrefix("Result: ").removePrefix("Run error") })
    }
    else -> item.title
}

/** The raw text behind the details toggle: full args JSON for tools, detail otherwise. */
fun activityRawJson(item: ActivityUi): String = when (item.kind) {
    "tool" -> item.args.ifBlank { item.detail }
    else -> item.detail
}

private fun statusOf(item: ActivityUi): ActivityStatus = when {
    item.kind == "error" -> ActivityStatus.FAILED
    item.kind == "result" && !item.ok -> ActivityStatus.FAILED
    item.kind == "tool" -> ActivityStatus.RUNNING
    else -> ActivityStatus.OK
}

/**
 * Group the feed by run (TASK-07) and pair each tool call with its result so a closed
 * call renders ✓ with its duration instead of a forever-⟳. Input is newest-first (the
 * host and the live SSE both prepend); output groups are newest-first by their newest
 * member, entries within a group newest-first too. Rows without a run id (approvals,
 * tasks, routines, screenshots, system errors) stay one-row groups in the same merge.
 */
fun groupActivityByRun(items: List<ActivityUi>): List<ActivityGroup> {
    data class Built(val key: String, val isRun: Boolean, val newestTs: Long, val entries: List<ActivityEntry>, val label: String)

    val built = LinkedHashMap<String, Built>()
    for (item in items) {
        val runId = item.runId
        val key = if (runId.isNotBlank()) "run-$runId" else "row-${item.ts}-${item.kind}-${item.title}"
        val entry = ActivityEntry(
            item = item,
            phrase = activityPhrase(item),
            status = statusOf(item),
            durationMs = 0L,
            rawJson = activityRawJson(item),
        )
        val existing = built[key]
        if (existing == null) {
            built[key] = Built(
                key = key,
                isRun = runId.isNotBlank(),
                newestTs = parseIsoMs(item.ts),
                entries = listOf(entry),
                label = if (runId.isNotBlank()) "Run" else kindLabel(item),
            )
        } else {
            built[key] = existing.copy(
                newestTs = maxOf(existing.newestTs, parseIsoMs(item.ts)),
                entries = existing.entries + entry,
            )
        }
    }

    return built.values.map { group ->
        if (!group.isRun) {
            ActivityGroup(group.key, group.label, false, group.entries)
        } else {
            // Oldest→newest for pairing; rendered newest-first afterwards.
            val chronological = group.entries.sortedBy { parseIsoMs(it.item.ts) }
            val rendered = chronological.mapIndexed { index, entry ->
                if (entry.item.kind != "tool") return@mapIndexed entry
                // The result of the same tool that follows this use closes it.
                val result = chronological.getOrNull(index + 1)?.takeIf {
                    (it.item.kind == "result" || it.item.kind == "error") && it.item.tool == entry.item.tool
                }
                if (result == null) entry
                else entry.copy(
                    status = if (result.status == ActivityStatus.FAILED) ActivityStatus.FAILED else ActivityStatus.OK,
                    durationMs = (parseIsoMs(result.item.ts) - parseIsoMs(entry.item.ts)).coerceAtLeast(0L),
                    rawJson = entry.rawJson,
                )
            }
            val failed = rendered.count { it.status == ActivityStatus.FAILED }
            val open = rendered.count { it.status == ActivityStatus.RUNNING }
            val stamp = activityRelativeTimeMs(group.newestTs)
            ActivityGroup(
                key = group.key,
                label = buildString {
                    append("Run · $stamp")
                    if (rendered.size > 1) append(" · ${rendered.size} steps")
                    when {
                        open > 0 -> append(" · ⟳")
                        failed > 0 -> append(" · $failed failed")
                    }
                },
                isRun = true,
                entries = rendered.reversed(),
            )
        }
    }.sortedByDescending { group -> group.entries.maxOf { parseIsoMs(it.item.ts) } }
}

private fun kindLabel(item: ActivityUi): String = when (item.kind) {
    "approval" -> "Decision"
    "task" -> "Task"
    "routine" -> "Routine"
    "screenshot" -> "Screenshot"
    "error" -> "Error"
    else -> "Activity"
}
