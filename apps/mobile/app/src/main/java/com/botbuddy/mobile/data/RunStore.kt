package com.botbuddy.mobile.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The run card's state machine (sprint 6, R2-01; plan §4.2) — WHAT Buddy's working state
 * is, kept free of Android classes so the JVM tests pin every transition. How it looks
 * lives in `ui/RunCard.kt`.
 *
 * One state per session: `acknowledged` (the send is in flight, before `run.started`)
 * → `running` → a finished status (`completed` | `failed` | `stopped`), with the two
 * owner-facing waits (`waiting_decision`, `waiting_owner`) and `connection_lost` derived
 * at display time by [displayStatus] — the link and the pending approvals are not part of
 * a run, so they must not be stored as if they were.
 */
enum class RunCardStatus {
    ACKNOWLEDGED,
    RUNNING,
    WAITING_DECISION,
    WAITING_OWNER,
    CONNECTION_LOST,
    COMPLETED,
    FAILED,
    STOPPED,
}

/** A finished status ends the card; [RunStore.cardFor] hides it. */
val RunCardStatus.isFinished: Boolean
    get() = this == RunCardStatus.COMPLETED || this == RunCardStatus.FAILED || this == RunCardStatus.STOPPED

/** One tool call of the active run, as the Details step list renders it (✓ / ⟳ / ✗ + duration). */
data class StepUi(
    val toolCallId: String,
    /** The raw tool name — exact names stay in the step list (plan §4.2); phrases live above. */
    val name: String,
    /** The human action phrase for the current-action line (see [actionPhrase]). */
    val phrase: String,
    val startedAtMs: Long,
    /** Epoch ms of the matching `tool.result`; 0 while the step is still open. */
    val endedAtMs: Long = 0L,
    val ok: Boolean = true,
) {
    val isOpen: Boolean get() = endedAtMs <= 0L
}

/**
 * One run's card state. [reasoning] keeps a capped TAIL of the streamed reasoning (the
 * Details peek shows the latest thought, not the first — and the cap keeps a chatty
 * model from growing memory without bound); [currentAction] is the human phrase for the
 * action line; [lastEventAtMs] drives the reassurance timing in [cardLine].
 */
data class RunState(
    val sessionId: String,
    val status: RunCardStatus,
    val startedAtMs: Long,
    val runId: String = "",
    val lastEventAtMs: Long = startedAtMs,
    val steps: List<StepUi> = emptyList(),
    val currentAction: String = ACTION_GETTING_STARTED,
    val reasoning: String = "",
    val error: String = "",
) {
    val openSteps: Int get() = steps.count { it.isOpen }

    /** Newest-first open step, or null — the mascot's alert wording uses the step name. */
    fun openStep(): StepUi? = steps.lastOrNull { it.isOpen }

    fun with(action: String = currentAction, eventAtMs: Long = lastEventAtMs): RunState =
        copy(currentAction = action, lastEventAtMs = eventAtMs)
}

/** How long of the reasoning stream the card may hold (memory safety; tail is what peeks). */
const val REASONING_CAP_CHARS = 16_384

/** The action phrase before the run exists at all (the send is on the wire). */
const val ACTION_GETTING_STARTED = "Getting started"

/** Reasoning-silence thresholds for the reassurance line (plan §4.2 timing rules). */
const val REASSURANCE_AFTER_MS = 10_000L
const val TAKING_LONGER_AFTER_MS = 60_000L

/**
 * F-01 guard: an ACKNOWLEDGED card has no run id (run.started has not arrived). A real
 * send is answered within seconds; past this window the card can only be an orphan
 * (the run.started event beat the POST answer and the entry was left under the empty
 * session id, or the send died unreported) — [RunStore.expireOrphans] finishes it with a
 * neutral status so no state can spin (or report phantom work) forever.
 */
const val ACKNOWLEDGED_TIMEOUT_MS = 120_000L

/**
 * Append to the reasoning buffer keeping only the last [REASONING_CAP_CHARS] characters.
 * Pure so the cap behaviour is testable without wall-clock or store state.
 */
fun appendReasoning(existing: String, delta: String): String {
    val grown = existing + delta
    return if (grown.length <= REASONING_CAP_CHARS) grown else grown.substring(grown.length - REASONING_CAP_CHARS)
}

/**
 * The action phrase (WORK-04: progress says what Buddy is doing in words). Derived from
 * the tool name and its arguments — the phone's answer to the desktop's activity peek.
 * Unknown tools fall back to "Working on {humanised name}"; missing arguments read as ""
 * ([optText]), never as the literal text "null".
 */
fun actionPhrase(tool: String, argsJson: String): String {
    var cleaned = tool.trim()
    if (cleaned.startsWith("mcp__")) {
        cleaned = cleaned.removePrefix("mcp__")
        val split = cleaned.lastIndexOf("__")
        if (split >= 0) cleaned = cleaned.substring(split + 2)
    }
    // Server-prefixed names are handled above; a bare "server.tool" convention (seen in
    // audits as browser.search) takes its last dot segment as the verb.
    val base = cleaned.substringAfterLast('.').lowercase()
    val args = runCatching { JSONObject(argsJson) }.getOrNull()
    fun arg(vararg keys: String): String {
        for (key in keys) {
            val value = args?.optText(key) ?: continue
            if (value.isNotBlank()) return value
        }
        return ""
    }

    return when (base) {
        "bash", "shell", "run_command", "terminal" -> "Running a command"
        "open", "navigate" -> hostPhrase(arg("url"), prefix = "Opening")
        "search" -> {
            val query = arg("query", "q", "search")
            if (query.isBlank()) "Searching" else "Searching ${query.take(48)}"
        }
        "read_page", "snapshot" -> "Reading the page"
        "screenshot" -> "Taking a screenshot"
        "click" -> "Clicking the page"
        "type" -> "Typing into the page"
        "press" -> "Pressing a key"
        "wait_for" -> "Waiting for the page"
        "watch_page" -> "Watching the page"
        "download" -> "Downloading the file"
        "upload_file" -> "Uploading the file"
        "tabs", "tab_new", "tab_select", "tab_close" -> "Switching tabs"
        "pay_with_saved_card" -> "Preparing payment"
        "autofill_login" -> "Filling in the sign-in"
        "request_handoff" -> "Handing control to you"
        "send", "create_draft", "draft" -> {
            val subject = arg("subject")
            if (subject.isBlank()) "Preparing an email" else "Preparing “${subject.take(48)}”"
        }
        "read_thread" -> "Reading the thread"
        "archive", "mark_read", "trash" -> "Tidying the inbox"
        "list_calendars", "list_events", "create_event", "update_event" -> "Working on the calendar"
        else -> "Working on ${humaniseToolName(tool)}"
    }
}

/** "Opening example.com" from a URL — the host is the readable bit, never "null". */
private fun hostPhrase(url: String, prefix: String): String {
    val host = runCatching {
        java.net.URI(url).host
    }.getOrNull()
    return if (host.isNullOrBlank()) "$prefix a page" else "$prefix ${host.removePrefix("www.")}"
}

/**
 * The card's action line (plan §4.2 timing rules): the plain phrase while the run talks
 * to us; "Still {action} — {elapsed}" after 10 s of silence; "This is taking longer than
 * usual ▸" after 60 s. Timing is presentation, derived here so the JVM tests pin the
 * exact boundaries. Elapsed is the run's total age — the number the owner would say.
 * F-02: an ACKNOWLEDGED card (send on the wire, run.started not yet in) gets the SAME
 * reassurance — a card sitting silent for minutes must not keep saying "Getting started"
 * as if nothing was wrong.
 */
fun cardLine(state: RunState, nowMs: Long, status: RunCardStatus = state.status): String {
    // Honest above all: a dropped link says so in words (WORK-08), whatever the run state.
    if (status == RunCardStatus.CONNECTION_LOST) return "Connection lost — Buddy is still working on the laptop"
    val silence = (nowMs - state.lastEventAtMs).coerceAtLeast(0L)
    if (silence >= TAKING_LONGER_AFTER_MS) return "This is taking longer than usual ▸"
    if (silence >= REASSURANCE_AFTER_MS) {
        val action = state.currentAction.replaceFirstChar { it.lowercase() }
        return "Still $action — ${formatToolDuration(nowMs - state.startedAtMs)}"
    }
    return state.currentAction
}

/** The progress line: "Step 5 · 1 m 32 s" (step count = tool calls so far, plan §4.2). */
fun progressLine(state: RunState, nowMs: Long): String {
    val elapsed = formatToolDuration((nowMs - state.startedAtMs).coerceAtLeast(0L))
    return when {
        state.steps.isEmpty() -> elapsed
        else -> "Step ${state.steps.size} · $elapsed"
    }
}

/**
 * The status the card displays: a finished run reads as itself; otherwise the link state
 * wins (CONNECTION_LOST is honest above all, WORK-08), then a pending decision (the run
 * is stopped on the owner). Nothing sets WAITING_OWNER yet — the host has no handoff
 * event a phone client can see; the constant stays for the plan's state machine.
 */
fun displayStatus(state: RunState, pendingDecisions: Int, linkLive: Boolean): RunCardStatus = when {
    state.status.isFinished -> state.status
    !linkLive -> RunCardStatus.CONNECTION_LOST
    pendingDecisions > 0 -> RunCardStatus.WAITING_DECISION
    else -> state.status
}

/**
 * Newest screenshot file of an `/activity` payload, or "" — the host does not attach
 * screenshots to run events; the activity feed (which lists every screenshot file the
 * laptop saved, newest first) is the only signal a phone has. Pure parse, JVM-tested.
 */
fun newestScreenshotFile(activityBody: String): String {
    val array = runCatching { JSONArray(activityBody) }.getOrNull() ?: return ""
    for (index in 0 until array.length()) {
        val row = array.optJSONObject(index) ?: continue
        if (row.optText("kind") == "screenshot") {
            val file = row.optText("file")
            if (file.isNotBlank()) return file
        }
    }
    return ""
}

/**
 * F-44: THIS run's newest screenshot — the host tags screenshot rows with the run that
 * took them, so the card shows its OWN work and never another run's. A card without a
 * run id (the acknowledged gap) shows nothing: an untagged screenshot proves nothing
 * about this run. Pure parse, JVM-tested.
 */
fun screenshotForRun(activityBody: String, runId: String): String {
    if (runId.isBlank()) return ""
    val array = runCatching { JSONArray(activityBody) }.getOrNull() ?: return ""
    for (index in 0 until array.length()) {
        val row = array.optJSONObject(index) ?: continue
        if (row.optText("kind") == "screenshot" && row.optText("runId") == runId) {
            val file = row.optText("file")
            if (file.isNotBlank()) return file
        }
    }
    return ""
}

/**
 * The run card's state, one entry per session (WORK-06: running is per chat). Fed by the
 * same SSE events the chat store consumes, plus two UI calls: [onSendRequested] the
 * instant the owner sends (the card must be up before `run.started`, acceptance check 1)
 * and [onSendAbandoned] when that send turns out queued or failed (no run will start).
 * Reconciled from REST after a reconnect by [reconcile] (R2-07, host `GET /runs/:id`).
 */
class RunStore {

    /**
     * Clock injection for the JVM tests: production reads the wall clock, tests pin it so
     * the 10 s / 60 s reassurance boundaries are deterministic without sleeps.
     */
    internal var now: () -> Long = { System.currentTimeMillis() }

    private val _states = MutableStateFlow<Map<String, RunState>>(emptyMap())
    val states: StateFlow<Map<String, RunState>> = _states

    /** Kept in sync with the chat's open session (AppGraph wires it from ChatStore). */
    val currentSessionId = MutableStateFlow("")

    /**
     * The active card for a session — null when none or finished (finished cards collapse).
     * The empty session id is never a card (F-01: it is the pre-send key, and a state left
     * under it must not read as Buddy working); a stale acknowledged orphan never shows.
     */
    fun cardFor(sessionId: String): RunState? {
        if (sessionId.isEmpty()) return null
        expireOrphans()
        return _states.value[sessionId]?.takeUnless { it.status.isFinished }
    }

    /**
     * F-01 guard: finish every ACKNOWLEDGED state that has sat past [ACKNOWLEDGED_TIMEOUT_MS]
     * with a neutral status. Such a card carries no run id, so it is not a run the host
     * knows about — leaving it active makes the notification line report work that ended
     * (or never started) forever.
     */
    fun expireOrphans() {
        val nowMs = now()
        val stale = _states.value.filterValues { state ->
            state.status == RunCardStatus.ACKNOWLEDGED && nowMs - state.startedAtMs > ACKNOWLEDGED_TIMEOUT_MS
        }
        if (stale.isEmpty()) return
        _states.value = _states.value.mapValues { (sid, state) ->
            if (stale.containsKey(sid)) {
                state.copy(status = RunCardStatus.COMPLETED, lastEventAtMs = nowMs)
            } else {
                state
            }
        }
    }

    /**
     * The owner sent a message: the card appears now, before any network result — never
     * replace an ACTIVE card though. A send while Buddy works gets queued by the host;
     * resetting a live card to "Getting started" would un-acknowledge the working run.
     */
    fun onSendRequested(sessionId: String) {
        if (cardFor(sessionId) != null) return
        val nowMs = now()
        _states.value = _states.value + Pair(
            sessionId,
            RunState(
                sessionId = sessionId,
                status = RunCardStatus.ACKNOWLEDGED,
                startedAtMs = nowMs,
                lastEventAtMs = nowMs,
                currentAction = ACTION_GETTING_STARTED,
            ),
        )
    }

    /** The send will not start a run here (queued behind the active one, or failed). */
    fun onSendAbandoned(sessionId: String) {
        _states.value = _states.value.filter { (sid, state) ->
            !(sid == sessionId && state.status == RunCardStatus.ACKNOWLEDGED)
        }
    }

    /** A send posted from a fresh chat: the host answered with the real session id. */
    fun adoptSession(from: String, to: String) {
        if (from == to || to.isEmpty()) return
        val current = _states.value
        val state = current[from] ?: return
        val existing = current[to]
        if (existing != null && existing.status != RunCardStatus.ACKNOWLEDGED) {
            // F-01: run.started beat the POST answer, so the new session already holds the
            // live card. Drop the stale acknowledged copy keyed by the send-time session —
            // adoption must never replace a running card with it (35 s of "Getting started").
            if (state.status == RunCardStatus.ACKNOWLEDGED) _states.value = current - from
            return
        }
        _states.value = current - from + Pair(to, state.copy(sessionId = to))
    }

    fun onRunStarted(payload: JSONObject) {
        val session = payload.optText("sessionId").ifEmpty { currentSessionId.value }
        if (session.isEmpty()) return
        // Same adoption rule as ChatStore: a run started in a chat nobody opened yet (a
        // fresh send) points the card at that chat for the tool events that follow.
        if (currentSessionId.value.isEmpty()) {
            currentSessionId.value = session
            // F-01: the fresh send's acknowledged card was keyed by the EMPTY session id
            // (the POST had not answered yet). The run's own state now owns this session —
            // the orphan entry must go, or it stays acknowledged forever and reads as work.
            _states.value = _states.value - ""
        }
        val nowMs = now()
        _states.value = _states.value + Pair(
            session,
            RunState(
                sessionId = session,
                status = RunCardStatus.RUNNING,
                startedAtMs = nowMs,
                runId = payload.optText("runId"),
                lastEventAtMs = nowMs,
                // Buddy reads the task before its first tool call — the plan's phrase list.
                currentAction = "Thinking",
            ),
        )
    }

    /**
     * SSE `run.event` payloads. Tool events carry no session id (same as ChatStore), so
     * they apply to the open session's active run — one owner, one device, one run.
     */
    fun onRunEvent(payload: JSONObject) {
        val session = currentSessionId.value.ifEmpty { payload.optText("sessionId") }
        val state = _states.value[session] ?: return
        if (state.status.isFinished) return
        val nowMs = now()
        when (payload.optText("type")) {
            "tool.use" -> {
                val name = payload.optJSONObject("input")?.optText("name").ifBlankOrNull()
                    ?: payload.optText("name").ifBlankOrNull()
                    ?: "tool"
                val args = payload.optJSONObject("input")?.optJSONObject("arguments")?.toString()
                    ?: payload.optJSONObject("input")?.toString()
                    ?: "{}"
                val id = payload.optText("toolCallId").ifBlank { "call-$nowMs" }
                // A repeated toolCallId (host retry) updates instead of stacking a duplicate.
                val steps = state.steps.filter { it.toolCallId != id } + StepUi(
                    toolCallId = id,
                    name = name,
                    phrase = actionPhrase(name, args),
                    startedAtMs = nowMs,
                )
                _states.value = _states.value + Pair(
                    session,
                    state.copy(steps = steps, status = RunCardStatus.RUNNING).with(
                        action = actionPhrase(name, args),
                        eventAtMs = nowMs,
                    ),
                )
            }
            "tool.result" -> {
                val id = payload.optText("toolCallId")
                val ok = payload.optBoolean("ok", true)
                var closed = false
                val steps = state.steps.map { step ->
                    // Result without an id: close the oldest open call (same fallback as ChatStore).
                    if (!closed && step.isOpen && (step.toolCallId == id || id.isEmpty())) {
                        closed = true
                        step.copy(endedAtMs = nowMs, ok = ok)
                    } else {
                        step
                    }
                }
                // Between steps the model reads results and plans — "Thinking" again.
                _states.value = _states.value + Pair(
                    session,
                    state.copy(steps = steps).with(action = "Thinking", eventAtMs = nowMs),
                )
            }
            "reasoning.delta" -> {
                val text = payload.optText("text")
                if (text.isNotEmpty()) {
                    _states.value = _states.value + Pair(
                        session,
                        state.copy(reasoning = appendReasoning(state.reasoning, text)).with(
                            action = "Thinking",
                            eventAtMs = nowMs,
                        ),
                    )
                }
            }
            "assistant.delta" -> {
                // Streaming prose between steps: "Writing" unless a tool call is mid-flight —
                // then the step's phrase stays (the tool, not the prose, is what's happening).
                val action = if (state.openStep() != null) state.currentAction else "Writing"
                _states.value = _states.value + Pair(session, state.with(action = action, eventAtMs = nowMs))
            }
            "error" -> {
                // The run keeps going to run.finished (the host broadcasts it right after);
                // the event only refreshes the silence clock so the reassurance stays honest.
                _states.value = _states.value + Pair(
                    session,
                    state.with(eventAtMs = nowMs).copy(error = payload.optText("message")),
                )
            }
            else -> Unit // unknown run.event types: never a silent state change (HOST-01 doctrine)
        }
    }

    fun onRunFinished(payload: JSONObject) {
        val session = payload.optText("sessionId").ifEmpty { currentSessionId.value }
        val status = when (payload.optText("status")) {
            "completed" -> RunCardStatus.COMPLETED
            "failed" -> RunCardStatus.FAILED
            else -> RunCardStatus.STOPPED // cancelled / stopped / interrupted / unknown
        }
        if (session.isEmpty()) {
            // No session anywhere: retire every active card (host shutdown path).
            _states.value = _states.value.mapValues { (_, state) -> finish(state, status, payload) }
        } else {
            val state = _states.value[session] ?: return
            _states.value = _states.value + Pair(session, finish(state, status, payload))
        }
    }

    private fun finish(state: RunState, status: RunCardStatus, payload: JSONObject): RunState =
        state.copy(
            status = status,
            lastEventAtMs = now(),
            error = payload.optText("error").ifBlank { state.error },
        )

    /** The owner tapped Stop: optimistic; `run.finished` (status cancelled) confirms it. */
    fun onStoppedLocally(sessionId: String) {
        val state = _states.value[sessionId] ?: return
        if (state.status.isFinished) return
        _states.value = _states.value + Pair(sessionId, state.copy(status = RunCardStatus.STOPPED, lastEventAtMs = now()))
    }

    /**
     * R2-07 reconnect reconcile from the host's `GET /runs/:id` body (`{run, events}`).
     * A still-running run is rebuilt from the persisted event list (steps, start time);
     * a run that finished while the link was down collapses the card — the caller (the
     * app graph) then gives the transcript its outcome row so WORK-08 ends consistently.
     * Returns the parsed run status, or null when the body is not a run record.
     */
    fun reconcile(sessionId: String, body: String): RunCardStatus? {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val run = root.optJSONObject("run") ?: return null
        val runId = run.optText("id")
        val status = when (run.optText("status")) {
            "running" -> RunCardStatus.RUNNING
            "completed" -> RunCardStatus.COMPLETED
            "failed" -> RunCardStatus.FAILED
            else -> RunCardStatus.STOPPED
        }
        if (status.isFinished) {
            _states.value = _states.value - sessionId
            return status
        }
        val startedAtMs = parseIsoMs(run.optText("started_at"))
        var lastEventAtMs = if (startedAtMs > 0L) startedAtMs else now()
        val steps = mutableListOf<StepUi>()
        val events = root.optJSONArray("events") ?: JSONArray()
        for (index in 0 until events.length()) {
            val row = events.optJSONObject(index) ?: continue
            val payload = runCatching { JSONObject(row.optText("payload_json")) }.getOrNull() ?: continue
            val ts = parseIsoMs(row.optText("created_at"))
            when (row.optText("type")) {
                "tool.use" -> {
                    val name = payload.optJSONObject("input")?.optText("name").ifBlankOrNull()
                        ?: payload.optText("name").ifBlankOrNull()
                        ?: "tool"
                    val args = payload.optJSONObject("input")?.optJSONObject("arguments")?.toString()
                        ?: payload.optJSONObject("input")?.toString()
                        ?: "{}"
                    val id = payload.optText("toolCallId").ifBlank { "call-$index" }
                    steps.removeAll { it.toolCallId == id }
                    steps += StepUi(
                        toolCallId = id,
                        name = name,
                        phrase = actionPhrase(name, args),
                        startedAtMs = if (ts > 0L) ts else lastEventAtMs,
                    )
                    if (ts > 0L) lastEventAtMs = ts
                }
                "tool.result" -> {
                    val id = payload.optText("toolCallId")
                    var closed = false
                    for (position in steps.indices) {
                        val step = steps[position]
                        if (!closed && step.isOpen && (step.toolCallId == id || id.isEmpty())) {
                            steps[position] = step.copy(endedAtMs = if (ts > 0L) ts else lastEventAtMs, ok = payload.optBoolean("ok", true))
                            closed = true
                        }
                    }
                    if (ts > 0L) lastEventAtMs = ts
                }
            }
        }
        val previous = _states.value[sessionId]
        val openedAt = if (startedAtMs > 0L) startedAtMs else previous?.startedAtMs ?: now()
        _states.value = _states.value + Pair(
            sessionId,
            RunState(
                sessionId = sessionId,
                status = RunCardStatus.RUNNING,
                startedAtMs = openedAt,
                runId = runId,
                lastEventAtMs = lastEventAtMs,
                steps = steps,
                currentAction = steps.lastOrNull { it.isOpen }?.phrase ?: "Thinking",
                // The peek keeps what was streamed live; REST carries no reasoning deltas.
                reasoning = previous?.reasoning.orEmpty(),
            ),
        )
        return RunCardStatus.RUNNING
    }

    private fun String?.ifBlankOrNull(): String? = if (this.isNullOrBlank()) null else this
}
