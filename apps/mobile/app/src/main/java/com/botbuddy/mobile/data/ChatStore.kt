package com.botbuddy.mobile.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class SessionUi(val id: String, val title: String, val lastActiveAt: String)

data class ChatMessageUi(
    val id: String,
    val role: String,
    val content: String,
    val pending: Boolean,
    val queued: Boolean = false,
    /**
     * HW-7/HOST-05: the host flags its pending sentinel rows so the phone no longer has
     * to string-match "Working on it…". The literal text stays as the fallback for old
     * cached transcripts (see [isPlaceholder]).
     */
    val placeholder: Boolean = false,
    /** The run this message belongs to (host /messages rows carry it); blank when unknown. */
    val runId: String = "",
    /** Epoch ms from the host's createdAt ISO stamp; 0 when unknown (live deltas). */
    val createdAtMs: Long = 0L,
)

data class ToolActivity(val name: String, val since: Long)

/** F-24: one attachment chip's lifecycle — picked → uploading → ready (or failed). */
enum class AttachmentState { UPLOADING, READY, FAILED }

/** F-24: one attachment with its identity, size and per-chip state (never "emoji + name"). */
data class AttachmentUi(
    /** Local pick key (removed by × before the send); replaced by the uploadId when ready. */
    val key: String,
    val name: String,
    val sizeBytes: Long,
    val state: AttachmentState,
    /** Host upload id once READY — what POST /chat receives. */
    val uploadId: String = "",
    /** Local content Uri for image thumbnails; blank for documents. */
    val localUri: String = "",
) {
    val isImage: Boolean
        get() = listOf(".png", ".jpg", ".jpeg", ".gif", ".webp").any { name.lowercase().endsWith(it) }
}

/** F-24: the plan's attachment limits — 8 files, 25 MB each. */
const val ATTACHMENT_MAX_FILES = 8
const val ATTACHMENT_MAX_BYTES = 25_000_000L

/**
 * F-24: the pre-upload gate — null to proceed, else the reason as a toast line. Pure so
 * the JVM suite pins the boundary; the caller checks BEFORE any bytes move.
 */
fun attachmentLimitReason(currentCount: Int, nextSizeBytes: Long): String? = when {
    currentCount >= ATTACHMENT_MAX_FILES -> "Up to $ATTACHMENT_MAX_FILES files per message"
    nextSizeBytes > ATTACHMENT_MAX_BYTES -> "Files up to 25 MB — this one is too big"
    else -> null
}

/**
 * One "Buddy says: …" line (CHAT-13, R1-07) from an SSE `notify` event. In-memory only
 * — the laptop owns the transcript; a reload or chat switch drops them, like deltas.
 */
data class ChatNotice(val id: String, val text: String, val atMs: Long)

/** One live run per session (WORK-06: running is per chat, not global). */
data class RunInfo(val runId: String, val startedAt: Long)

/**
 * In-memory chat state fed by GET /messages + live SSE deltas. Mirrors the desktop
 * renderer: deltas accumulate per messageId and replace whatever placeholder text the
 * server had written; a reload from the laptop is the source of truth after a run ends.
 * Composer draft, attachments, model choice and the send pipeline live here too so a tab
 * switch (which disposes the chat screen) loses nothing. Only the draft persists — as the
 * owner's own typing it goes to plain prefs, so process death keeps it as well.
 */
class ChatStore(private val uiPrefs: SharedPreferences? = null) {

    val sessions = MutableStateFlow<List<SessionUi>>(emptyList())
    val sessionId = MutableStateFlow("")
    val messages = MutableStateFlow<List<ChatMessageUi>>(emptyList())
    val running = MutableStateFlow(false)

    /**
     * How the last run in a chat ended (WORK-09): the transcript renders a done/failure/
     * stopped row from it and the mascot reads its mood. Only for the open session; cleared
     * when a new send or run starts, and when the owner switches chats.
     */
    val outcome = MutableStateFlow<RunOutcome?>(null)

    /** F-47: the per-session drafts, loaded once (legacy single draft migrates to ""). */
    private val draftsMap: HashMap<String, String> = HashMap<String, String>().also { map ->
        val legacy = uiPrefs?.getString(KEY_DRAFT, null)
        val stored = uiPrefs?.getString(KEY_DRAFTS, null)
        if (stored != null) {
            runCatching {
                val json = JSONObject(stored)
                json.keys().forEach { key -> map[key] = json.optText(key) }
            }
        } else if (!legacy.isNullOrEmpty()) {
            map[""] = legacy
        }
    }

    /**
     * Composer text of the OPEN chat, persisted per session (F-47 — one global draft used
     * to leak chat A's typing into chat B and vanish on New chat). The whole map lives as
     * JSON in plain prefs; [draft] is the open session's slice.
     */
    val draft = MutableStateFlow(draftsMap[sessionId.value].orEmpty())

    /** Attachments picked but not yet sent (F-24: per-chip state, size, thumbnail). */
    val attachments = MutableStateFlow<List<AttachmentUi>>(emptyList())

    /** Model inventory (R1-04) and the owner's pick; survives tab switches. */
    val models = MutableStateFlow<List<ModelOption>>(emptyList())
    val modelRef = MutableStateFlow("")

    /**
     * Buddy's own update lines (CHAT-13): SSE `notify` events appended to the current
     * transcript. Memory-only — [loadMessages] and chat switches clear them.
     */
    val notices = MutableStateFlow<List<ChatNotice>>(emptyList())

    /**
     * The laptop's autonomy pause (HOST-01), stored so the pause banner (plan §4.4)
     * has a single source of truth once R3 wires the UI; nothing reads it yet.
     */
    val autonomyPaused = MutableStateFlow(false)

    /** Send pipeline (R0-05): optimistic bubble + retry, driven by [SendStateMachine]. */
    private val _sendState = MutableStateFlow<SendState>(SendState.Idle)
    val sendState: StateFlow<SendState> = _sendState

    private val _thinking = MutableStateFlow<ToolActivity?>(null)
    val thinking: StateFlow<ToolActivity?> = _thinking

    /** Sees every session change; the app graph uses it to remember the last open chat. */
    var onSessionChanged: ((String) -> Unit)? = null

    /**
     * NTF-06: fired ONCE per install, the first time a run finishes with status
     * `completed` — the "first value delivered" moment the notification-permission
     * prompt waits for. The app graph sets the persisted flag and raises the prompt
     * gate there; kept as a callback so this store stays free of Android classes and
     * the timing stays JVM-testable.
     */
    var onFirstSuccessfulReply: (() -> Unit)? = null

    private val runsBySession = HashMap<String, RunInfo>()
    private val buffers = HashMap<String, StringBuilder>()

    /**
     * F-21: decisions answered while the current run works — the run summary row's
     * "· 1 ask". Counted per active run: [onApprovalDecided] bumps it, [onRunStarted]
     * resets it, [onRunFinished] carries it into the outcome (with the step count).
     */
    private var runAsks = 0

    /** Last publish time per message id — drives the delta throttle (CHAT-06, [shouldEmit]). */
    private val lastEmitAt = HashMap<String, Long>()

    /**
     * Publish threshold for [onDelta]; a var so JVM tests can pin the throttle without
     * wall-clock sleeps (production stays at [DELTA_EMIT_THRESHOLD_MS]).
     */
    internal var deltaEmitThresholdMs: Long = DELTA_EMIT_THRESHOLD_MS

    /**
     * Tool calls of this chat's most recent run (R1-09 chip line), accumulated from SSE
     * `run.event` payloads. Tool events carry no session id, so this mirrors the existing
     * [thinking] exposure: single-owner device, one run at a time. The list survives the
     * run's end (the "· n steps ✓" line stays under the reply group) and is cleared when
     * the next run starts or the owner switches chats.
     */
    val toolCalls = MutableStateFlow<List<ToolCallUi>>(emptyList())

    fun selectSession(id: String) {
        // A different chat must not inherit the old chat's outcome row/mood. `loadMessages`
        // calls this on every refetch of the SAME session, so only a real switch clears.
        if (sessionId.value.isNotEmpty() && sessionId.value != id) {
            outcome.value = null
            toolCalls.value = emptyList()
            notices.value = emptyList()
        }
        sessionId.value = id
        // F-47: the composer swaps to THIS chat's own draft (or empties).
        draft.value = draftsMap[id].orEmpty()
        onSessionChanged?.invoke(id)
        recomputeRunning()
    }

    fun setDraft(value: String) {
        draft.value = value
        setDraftFor(sessionId.value, value)
    }

    /** F-47: write one chat's slice of the drafts map (apply() is async/cheap). */
    private fun setDraftFor(session: String, value: String) {
        if (draftsMap[session] == value) return
        if (value.isEmpty()) draftsMap.remove(session) else draftsMap[session] = value
        uiPrefs?.edit()?.putString(KEY_DRAFTS, JSONObject(draftsMap as Map<String, String>).toString())?.apply()
    }

    fun onSendRequested(text: String) {
        // A new send retires the previous run's outcome row — CONCERNED lasts "until the
        // next message" (plan §5.4), and the done/failure row belongs to the last turn only.
        outcome.value = null
        _sendState.value = _sendState.value.send(text)
    }

    fun onPosted(queued: Boolean) {
        _sendState.value = _sendState.value.posted(queued)
    }

    fun onSendFailed(reason: String) {
        _sendState.value = _sendState.value.failed(reason)
    }

    fun retrySend(): String? {
        val state = _sendState.value.retry()
        _sendState.value = state
        return (state as? SendState.InFlight)?.text
    }

    /**
     * Reconnect resolution (WORK-08) for a send whose POST response was lost: the fresh
     * /messages copy decides — the user row present means delivered-then-confirmed, absent
     * means failed with a manual retry. Never resends by itself.
     */
    fun settleSendAfterReconnect() {
        val state = _sendState.value
        if (state !is SendState.InFlight) return
        val found = sessionId.value.isNotEmpty() &&
            messages.value.any { it.role == "user" && it.content == state.text }
        _sendState.value = if (found) state.posted(queued = false).confirmed(true)
        else state.failed("connection lost — tap to retry")
        if (found) attachments.value = emptyList()
    }

    /**
     * Replace the transcript from the laptop. This is also where a pending send is
     * confirmed: a user row with identical content proves the server holds it (the dedupe
     * that keeps a retry or a reconnect from producing duplicates).
     */
    fun loadMessages(session: String, body: String) {
        selectSession(session)
        buffers.clear()
        lastEmitAt.clear()
        notices.value = emptyList() // the laptop owns the transcript; Buddy lines are memory-only
        // F-32: the reload is the laptop's word that the run's calls are settled — a chip
        // left open by a missed `tool.result` must not keep spinning under the reply group.
        closeAllOpenToolCalls()
        val array = JSONArray(body)
        val rows = (0 until array.length()).map { index ->
            val row = array.getJSONObject(index)
            ChatMessageUi(
                id = row.optText("id"),
                role = row.optText("role"),
                content = row.optText("content"),
                pending = row.optBoolean("pending"),
                queued = row.optBoolean("queued"),
                placeholder = row.optBoolean("placeholder"),
                // The transcript groups by these (audit CHAT-01/CHAT-04): the host already
                // returns them on every /messages row.
                runId = row.optText("runId"),
                createdAtMs = parseIsoMs(row.optText("createdAt")),
            )
        }
        messages.value = rows
        val pending = _sendState.value
        val text = (pending as? SendState.Delivered)?.text
            ?: (pending as? SendState.Queued)?.text
        val confirmed = text != null && rows.any { it.role == "user" && it.content == text }
        _sendState.value = pending.confirmed(confirmed)
        if (confirmed) attachments.value = emptyList() // the laptop holds them now
    }

    // ---- F-24: the attachment chips' state machine ----

    /** The owner picked a file: the chip appears UPLOADING immediately. */
    fun addUploadingAttachment(name: String, sizeBytes: Long, localUri: String): String {
        val key = "att-${System.nanoTime()}"
        attachments.value = attachments.value + AttachmentUi(
            key = key,
            name = name,
            sizeBytes = sizeBytes,
            state = AttachmentState.UPLOADING,
            localUri = localUri,
        )
        return key
    }

    fun markAttachmentReady(key: String, uploadId: String) {
        attachments.value = attachments.value.map {
            if (it.key == key) it.copy(state = AttachmentState.READY, uploadId = uploadId) else it
        }
    }

    fun markAttachmentFailed(key: String) {
        attachments.value = attachments.value.map {
            if (it.key == key) it.copy(state = AttachmentState.FAILED) else it
        }
    }

    fun removeAttachment(key: String) {
        attachments.value = attachments.value.filterNot { it.key == key }
    }

    fun loadSessions(body: String) {
        val array = JSONArray(body)
        sessions.value = (0 until array.length()).map { index ->
            val row = array.getJSONObject(index)
            SessionUi(
                id = row.optText("id"),
                title = row.optText("title"),
                lastActiveAt = row.optText("last_active_at"),
            )
        }
    }

    fun newChat() {
        // F-47: New chat clears only ITS OWN (the empty session's) draft — chat A's
        // typing stays in chat A and comes back when the owner reopens it.
        setDraftFor("", "")
        selectSession("")
        messages.value = emptyList()
        buffers.clear()
        lastEmitAt.clear()
        notices.value = emptyList()
        draft.value = ""
    }

    /** Live tool activity for the "Buddy is working" line (mirrors the desktop activity peek). */
    fun onToolEvent(payload: JSONObject) {
        when (payload.optText("type")) {
            "tool.use" -> {
                val name = payload.optJSONObject("input")?.let { it.optText("name") }
                    ?: payload.optText("name")
                _thinking.value = ToolActivity(name.ifBlank { "tool" }, System.currentTimeMillis())
                // R1-09: record the call for the chip line under the reply group. Results are
                // paired back by toolCallId; a blank id falls back to a unique synthetic one
                // so two unnamed calls can never collapse into one record.
                val id = payload.optText("toolCallId").ifBlank { "call-${System.nanoTime()}" }
                toolCalls.value = toolCalls.value + ToolCallUi(
                    toolCallId = id,
                    name = name.ifBlank { "tool" },
                    startedAtMs = System.currentTimeMillis(),
                )
            }
            "tool.result" -> {
                _thinking.value = null
                closeToolCall(payload.optText("toolCallId"), payload.optBoolean("ok", true))
            }
            "error" -> {
                // CHAT-12: a run-fatal CLI error must not look like silence — mark the
                // outcome failed so the transcript renders the failure row. The host also
                // broadcasts run.finished failed shortly after; setting it here only makes
                // the row appear one event earlier.
                _thinking.value = null
                val session = sessionId.value
                if (session.isNotEmpty()) {
                    outcome.value = RunOutcome(
                        sessionId = session,
                        status = OutcomeStatus.FAILED,
                        finishedAtMs = System.currentTimeMillis(),
                        error = payload.optText("message"),
                    )
                }
            }
        }
    }

    /** Pair a `tool.result` to its open call by toolCallId (timestamp source for the chips). */
    private fun closeToolCall(toolCallId: String, ok: Boolean) {
        val now = System.currentTimeMillis()
        var closed = false
        toolCalls.value = toolCalls.value.map { call ->
            when {
                // Result without an id (never seen from this host): fall back to the oldest
                // open call so no chip spins forever.
                !closed && call.isOpen && (call.toolCallId == toolCallId || toolCallId.isEmpty()) -> {
                    closed = true
                    call.copy(endedAtMs = now, ok = ok)
                }
                else -> call
            }
        }
    }

    /**
     * F-32: close every open call with a neutral timestamp — used when a run ends and when
     * a transcript reload lands. A chip that keeps ⟳ after its run is over is a lie; the
     * laptop's own reload is the proof the run's calls are done.
     */
    private fun closeAllOpenToolCalls() {
        val now = System.currentTimeMillis()
        toolCalls.value = toolCalls.value.map { call ->
            if (call.isOpen) call.copy(endedAtMs = now) else call
        }
    }

    fun onRunStarted(payload: JSONObject) {
        val session = payload.optText("sessionId").ifEmpty { sessionId.value }
        if (session.isNotEmpty()) {
            runsBySession[session] = RunInfo(payload.optText("runId"), System.currentTimeMillis())
        }
        if (session.isEmpty() || session == sessionId.value) {
            // A fresh run in this chat retires the previous outcome row (and its mood) and
            // resets the chip line — the new run's calls replace the old run's.
            outcome.value = null
            toolCalls.value = emptyList()
            runAsks = 0
        }
        if (sessionId.value.isEmpty() && session.isNotEmpty()) selectSession(session)
        recomputeRunning()
    }

    fun onDelta(payload: JSONObject) {
        val messageId = payload.optText("messageId")
        val session = payload.optText("sessionId")
        val text = payload.optText("text")
        if (messageId.isEmpty() || text.isEmpty()) return
        if (sessionId.value.isEmpty()) selectSession(session)
        if (sessionId.value != session) return
        // Buffer immediately (no text is ever dropped); publishing is throttled (CHAT-06) so
        // the transcript recomposes ~20×/s at most instead of per token, and each publish is
        // one index-replacing list copy (ENG-03) instead of unbounded per-token churn.
        buffers.getOrPut(messageId) { StringBuilder() }.append(text)
        val now = System.currentTimeMillis()
        if (!shouldEmit(lastEmitAt[messageId] ?: 0L, now, deltaEmitThresholdMs)) return
        lastEmitAt[messageId] = now
        messages.value = applyBuffers(messages.value, onlyFor = messageId)
    }

    /**
     * Push buffered delta text into the transcript list, replacing only the touched rows.
     * Shared by the throttled publish and the final flush; [onlyFor] limits it to one
     * message (publish) or flushes everything (run end).
     */
    private fun applyBuffers(current: List<ChatMessageUi>, onlyFor: String?): List<ChatMessageUi> {
        val updated = current.toMutableList()
        for ((id, buffer) in buffers) {
            if (onlyFor != null && id != onlyFor) continue
            val rendered = buffer.toString()
            val index = updated.indexOfFirst { it.id == id }
            if (index >= 0) {
                // Real streamed text replaces the sentinel — the placeholder flag must go
                // with it or the blinking cursor would be suppressed on the live tail.
                updated[index] = updated[index].copy(content = rendered, pending = true, placeholder = false)
            } else {
                // Delta payloads carry no timestamp or runId — the next /messages refetch fills
                // both in; blank runId keeps the streaming tail in the group it belongs to.
                updated.add(ChatMessageUi(id, role = "assistant", content = rendered, pending = true, createdAtMs = System.currentTimeMillis()))
            }
        }
        return updated
    }

    /**
     * F-21: an `approval.decided` event while this chat's run is active — the owner was
     * ASKED and answered once. Only decisions with a matching run count (unattributed
     * decisions — desktop-origin, blank run id — count too while a run is live here,
     * because the compact card the owner just answered belongs to it).
     */
    fun onApprovalDecided(payload: JSONObject) {
        if (runsBySession.isEmpty()) return
        val decisionRun = payload.optText("run_id").ifBlank { payload.optText("runId") }
        val activeRunId = runsBySession[sessionId.value]?.runId.orEmpty()
        if (decisionRun.isNotBlank() && activeRunId.isNotBlank() && decisionRun != activeRunId) return
        runAsks += 1
    }

    fun onRunFinished(payload: JSONObject) {
        val session = payload.optText("sessionId")
        // NTF-06: the first completed run is the moment notifications have proven their
        // worth. Fires on every completed run — the app graph makes it once-per-install
        // by checking the persisted flag before acting.
        if (payload.optText("status") == "completed") onFirstSuccessfulReply?.invoke()
        // Capture the run's true start before removing it — the outcome row's duration is
        // started→finished, not the message-timestamp spread (sprint-6 ISSUE-1).
        val startedAtMs = runsBySession[session.ifEmpty { sessionId.value }]?.startedAt ?: 0L
        if (session.isNotEmpty()) runsBySession.remove(session) else runsBySession.clear()
        if (session.isEmpty() || session == sessionId.value) {
            // WORK-09: remember how this chat's run ended — the transcript shows a done/
            // failure/stopped row and the mascot reads its mood from it. `finishedAtMs` is
            // the receipt time; the payload itself carries no timestamp. F-21: the run's
            // step and ask counts ride along — the summary row says "· 9 steps · 1 ask".
            outcome.value = RunOutcome(
                sessionId = session.ifEmpty { sessionId.value },
                status = when (payload.optText("status")) {
                    "completed" -> OutcomeStatus.COMPLETED
                    "failed" -> OutcomeStatus.FAILED
                    else -> OutcomeStatus.STOPPED // cancelled / stopped / interrupted / unknown
                },
                finishedAtMs = System.currentTimeMillis(),
                error = payload.optText("error"),
                startedAtMs = startedAtMs,
                steps = toolCalls.value.size,
                asks = runAsks,
            )
            runAsks = 0
            // The laptop owns the truth (final text, splits, errors) — refetch on next poll.
            // Another session finishing must not touch this chat's buffers or working row.
            // The final flush publishes whatever the throttle still held (regardless of the
            // timer), so the last tokens are on screen even before the refetch lands.
            messages.value = applyBuffers(messages.value, onlyFor = null)
            buffers.clear()
            lastEmitAt.clear()
            _thinking.value = null
            // F-32: the run is over — any call the host never answered closes now, so the
            // chip line shows ✓ instead of spinning forever under the finished reply group.
            closeAllOpenToolCalls()
        }
        recomputeRunning()
    }

    /** Optimistic local stop; the run.finished event (or a new run) confirms or corrects it. */
    fun stopLocalRun() {
        runsBySession.remove(sessionId.value)
        _thinking.value = null
        // Close any still-open calls so the chip line never keeps spinning after a stop.
        val now = System.currentTimeMillis()
        toolCalls.value = toolCalls.value.map { call ->
            if (call.isOpen) call.copy(endedAtMs = now) else call
        }
        recomputeRunning()
    }

    /**
     * SSE `message.queued` (CHAT-11): the host parked the owner's message behind an
     * active run — flag the transcript row so its queued badge can appear before any
     * refetch. The payload carries the row id; a text match (same dedupe rule as the
     * send-confirm) covers hosts that only send the content. The flag self-corrects on
     * the next /messages refetch: the host clears `queued` when it delivers the park.
     */
    fun onQueuedMessage(payload: JSONObject) {
        val session = payload.optText("sessionId").ifEmpty { sessionId.value }
        if (sessionId.value.isNotEmpty() && session != sessionId.value) return
        val messageId = payload.optText("messageId")
        val text = payload.optText("text")
        messages.value = messages.value.map { row ->
            val match = (messageId.isNotEmpty() && row.id == messageId) ||
                (text.isNotEmpty() && row.role == "user" && row.content == text)
            if (match && !row.queued) row.copy(queued = true) else row
        }
    }

    /**
     * SSE `notify` (CHAT-13): Buddy's own update ("Order started…") becomes a muted
     * line appended to the current transcript. Memory-only — cleared on reload or chat
     * switch. A blank message (e.g. a bare /internal/notify ping) adds nothing.
     */
    fun onNotify(payload: JSONObject) {
        val text = payload.optText("message").trim()
        if (text.isEmpty()) return
        notices.value = notices.value + ChatNotice(
            id = "notice-${System.nanoTime()}",
            text = text,
            atMs = System.currentTimeMillis(),
        )
    }

    /** SSE `autonomy.changed` (HOST-01): remember the laptop-wide pause for the banner. */
    fun onAutonomyChanged(payload: JSONObject) {
        autonomyPaused.value = payload.optBoolean("paused")
    }

    /** running is derived: only the open session's run toggles this chat's Stop button. */
    private fun recomputeRunning() {
        running.value = sessionId.value.isNotEmpty() && runsBySession.containsKey(sessionId.value)
    }

    private companion object {
        const val KEY_DRAFT = "composer_draft"
        const val KEY_DRAFTS = "composer_drafts_by_session"
    }
}
