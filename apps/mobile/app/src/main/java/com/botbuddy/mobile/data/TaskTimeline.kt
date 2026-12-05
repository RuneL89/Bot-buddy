package com.botbuddy.mobile.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * The per-task timeline mapper (sprint 9, R3-02; TASK-03/TASK-05): what Buddy actually
 * did on a task, as readable rows — the audit trail, not counts. Pure so the JVM tests
 * pin every row, in the sprint-6 mapper style.
 *
 * Sources, best available first:
 *  - `GET /tasks/:id/timeline` → `{task, runs, waits, approvals, runIds}` — run rows
 *    (status · mode · time), wait rows and approval rows (TASK-03 asked for exactly these).
 *  - `GET /activity` → the unified feed; entries carrying one of the task's runIds become
 *    ✓/⟳/✗ step rows with the same human phrases the run card uses ([actionPhrase]).
 *    The feed rows carry no toolCallId, so a result closes the newest open step with the
 *    same tool name (fallback: the oldest open step — the run card's missing-id rule).
 *  - The Take-control hand-back is app-local state (the host route only focuses Chrome),
 *    passed in as a timestamp by the store.
 *
 * Rows come out chronological (oldest first): a timeline reads forward, like the
 * desktop's task detail.
 */

/** What kind of row this is — drives the mark/status chip in the UI. */
enum class TimelineRowKind { STEP, RUN, WAIT, APPROVAL, HAND_BACK }

data class TimelineRow(
    val id: String,
    val kind: TimelineRowKind,
    /** step: running/ok/failed; run: the run status; wait: waiting/fired; approval status. */
    val status: String,
    /** The human phrase ("Reading the page"), never a raw JSON wall. */
    val title: String,
    /** Small print: mode, decided-by, kind, humanised tool name. */
    val detail: String = "",
    val startedAtMs: Long = 0,
    /** Epoch ms of the row closing; 0 = still open (⟳). */
    val endedAtMs: Long = 0,
    val ok: Boolean = true,
) {
    val isOpen: Boolean get() = endedAtMs <= 0L
}

/** The ✓/⟳/✗ mark for a row, derived once so the UI and the tests agree. */
fun timelineMark(row: TimelineRow): String = when {
    row.kind == TimelineRowKind.STEP && row.isOpen -> "⟳"
    row.kind == TimelineRowKind.STEP && row.ok -> "✓"
    row.kind == TimelineRowKind.STEP -> "✗"
    else -> ""
}

/**
 * Build a task's timeline rows. [timeline] is the `/tasks/:id/timeline` body (null keeps
 * step/approval rows working from the feed alone), [activity] the shared `/activity`
 * array, [handbackAtMs] the app-local Take-control hand-back (null = never taken).
 */
fun timelineRows(
    timeline: JSONObject?,
    activity: JSONArray?,
    handbackAtMs: Long? = null,
): List<TimelineRow> {
    val rows = mutableListOf<TimelineRow>()

    val runs = timeline?.optJSONArray("runs") ?: JSONArray()
    val runIds = mutableSetOf<String>()
    for (index in 0 until runs.length()) {
        val run = runs.optJSONObject(index) ?: continue
        val id = run.optText("id")
        if (id.isNotEmpty()) runIds += id
        val started = parseIsoMs(run.optText("started_at"))
        val ended = parseIsoMs(run.optText("ended_at"))
        rows += TimelineRow(
            id = "run-$id-$index",
            kind = TimelineRowKind.RUN,
            status = run.optText("status").ifEmpty { "unknown" },
            // F-40: the model joins the mode when the run was started with a named one
            // ("Run · guarded · deepseek/deepseek-chat") — TASK-03's parity note.
            title = buildString {
                append("Run")
                if (run.optText("mode").isNotEmpty()) append(" · ${run.optText("mode")}")
                if (run.optText("model").isNotEmpty()) append(" · ${run.optText("model")}")
            },
            detail = run.optText("error_text"),
            startedAtMs = started,
            endedAtMs = ended,
            ok = run.optText("status") == "completed",
        )
    }

    val waits = timeline?.optJSONArray("waits") ?: JSONArray()
    for (index in 0 until waits.length()) {
        val wait = waits.optJSONObject(index) ?: continue
        val pending = wait.optText("status") == "pending"
        rows += TimelineRow(
            id = "wait-${wait.optText("id")}",
            kind = TimelineRowKind.WAIT,
            status = wait.optText("status"),
            // A timer wait is the run's own pause; only owner-facing waits read as "you".
            title = if (pending) "Waiting on you · ${wait.optText("kind")}" else "Resumed · ${wait.optText("kind")}",
            startedAtMs = parseIsoMs(wait.optText("created_at")),
            endedAtMs = parseIsoMs(wait.optText("fired_at")),
            ok = true,
        )
    }

    val approvals = timeline?.optJSONArray("approvals") ?: JSONArray()
    for (index in 0 until approvals.length()) {
        val approval = approvals.optJSONObject(index) ?: continue
        rows += TimelineRow(
            id = "approval-${approval.optText("id")}",
            kind = TimelineRowKind.APPROVAL,
            status = approval.optText("status"),
            title = "Approval ${approval.optText("status")}: ${humaniseToolName(approval.optText("tool_name"))}",
            detail = approval.optText("decided_by").ifEmpty { approval.optText("risk_summary") },
            startedAtMs = parseIsoMs(approval.optText("created_at")),
            endedAtMs = parseIsoMs(approval.optText("decided_at")),
            ok = approval.optText("status") == "allow",
        )
    }

    // Step rows from the activity feed: only entries belonging to this task's runs.
    if (activity != null) {
        data class Open(val name: String, val row: TimelineRow, val startedAtMs: Long)

        val open = mutableListOf<Open>()
        for (index in 0 until activity.length()) {
            val item = activity.optJSONObject(index) ?: continue
            val runId = item.optText("runId")
            if (runId.isEmpty() || runId !in runIds) continue
            val ts = parseIsoMs(item.optText("ts"))
            when (item.optText("kind")) {
                "tool" -> {
                    // The host writes detail as the BARE INPUT OBJECT (server.ts:640,
                    // stringify(payload.input)) and puts the tool name in the title
                    // ("Tool: mcp__botbuddy-browser__read_page"). The detail is exactly the
                    // arguments the action phrase wants — there is no `{name, arguments}`
                    // wrapper, and treating it as one made every row fall back to
                    // "Working on Tool" (sprint-9 verifier ISSUE-1).
                    val name = item.optText("title").removePrefix("Tool: ").ifEmpty { "tool" }
                    val args = item.optText("detail").ifBlank { "{}" }
                    open += Open(name, stepRow(name, args, ts, runId, index), ts)
                }
                "result", "error" -> {
                    val ok = item.optText("kind") == "result" && item.optBoolean("ok", true)
                    val title = item.optText("title")
                    val name = title.removePrefix("Result: ")
                    // Named results close the matching open step. GENERIC results (the host
                    // writes "Result: tool" when it lacks the tool name — 62 of them in one
                    // feed window) can't match by name: close the NEWEST open step, not the
                    // oldest, or recent calls stay ⟳ forever with made-up durations.
                    val generic = title == "Result: tool"
                    val match = open.lastOrNull { it.name == name }
                        ?: if (generic) open.lastOrNull() else open.firstOrNull()
                    if (match != null) {
                        open.remove(match)
                        rows.remove(match.row)
                        rows += match.row.copy(endedAtMs = ts, ok = ok)
                    } else {
                        // A result with no seen use (feed window cut it off): keep it, honest.
                        rows += TimelineRow(
                            id = "step-$runId-$index",
                            kind = TimelineRowKind.STEP,
                            status = if (ok) "ok" else "failed",
                            title = humaniseToolName(name.ifEmpty { "result" }),
                            startedAtMs = ts,
                            endedAtMs = ts,
                            ok = ok,
                        )
                    }
                }
            }
        }
        // Steps still open when the window ends stay open (⟳) — the run may genuinely
        // still be mid-call.
        rows += open.map { it.row }
    }

    handbackAtMs?.let { ts ->
        rows += TimelineRow(
            id = "handback-$ts",
            kind = TimelineRowKind.HAND_BACK,
            status = "done",
            title = "You took control",
            detail = "the laptop was yours from here",
            startedAtMs = ts,
            endedAtMs = ts,
            ok = true,
        )
    }

    // Chronological; sortBy is stable so equal timestamps keep their source order.
    return rows.sortedBy { it.startedAtMs }
}

/** One open tool step, phrased exactly like the run card's action line (WORK-04). */
private fun stepRow(name: String, argsJson: String, startedAtMs: Long, runId: String, index: Int): TimelineRow =
    TimelineRow(
        id = "step-$runId-$index",
        kind = TimelineRowKind.STEP,
        status = "running",
        title = actionPhrase(name, argsJson),
        detail = humaniseToolName(name),
        startedAtMs = startedAtMs,
        endedAtMs = 0,
        ok = true,
    )
