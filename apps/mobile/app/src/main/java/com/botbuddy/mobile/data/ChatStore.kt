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
    /** The run this message belongs to (host /messages rows carry it); blank when unknown. */
    val runId: String = "",
    /** Epoch ms from the host's createdAt ISO stamp; 0 when unknown (live deltas). */
    val createdAtMs: Long = 0L,
)

data class ToolActivity(val name: String, val since: Long)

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

    /** Composer text, persisted on every change (apply() is async/cheap). */
    val draft = MutableStateFlow(uiPrefs?.getString(KEY_DRAFT, "").orEmpty())

    /** Attachments uploaded but not yet sent (uploadId → display name). */
    val attachments = MutableStateFlow<List<Pair<String, String>>>(emptyList())

    /** Model inventory (ref → label) and the owner's pick; survives tab switches. */
    val models = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val modelRef = MutableStateFlow("")

    /** Send pipeline (R0-05): optimistic bubble + retry, driven by [SendStateMachine]. */
    private val _sendState = MutableStateFlow<SendState>(SendState.Idle)
    val sendState: StateFlow<SendState> = _sendState

    private val _thinking = MutableStateFlow<ToolActivity?>(null)
    val thinking: StateFlow<ToolActivity?> = _thinking

    /** Sees every session change; the app graph uses it to remember the last open chat. */
    var onSessionChanged: ((String) -> Unit)? = null

    private val runsBySession = HashMap<String, RunInfo>()
    private val buffers = HashMap<String, StringBuilder>()

    fun selectSession(id: String) {
        // A different chat must not inherit the old chat's outcome row/mood. `loadMessages`
        // calls this on every refetch of the SAME session, so only a real switch clears.
        if (sessionId.value.isNotEmpty() && sessionId.value != id) outcome.value = null
        sessionId.value = id
        onSessionChanged?.invoke(id)
        recomputeRunning()
    }

    fun setDraft(value: String) {
        draft.value = value
        uiPrefs?.edit()?.putString(KEY_DRAFT, value)?.apply()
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
        val array = JSONArray(body)
        val rows = (0 until array.length()).map { index ->
            val row = array.getJSONObject(index)
            ChatMessageUi(
                id = row.optText("id"),
                role = row.optText("role"),
                content = row.optText("content"),
                pending = row.optBoolean("pending"),
                queued = row.optBoolean("queued"),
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
        selectSession("")
        messages.value = emptyList()
        buffers.clear()
        setDraft("")
    }

    /** Live tool activity for the "Buddy is working" line (mirrors the desktop activity peek). */
    fun onToolEvent(payload: JSONObject) {
        when (payload.optText("type")) {
            "tool.use" -> {
                val name = payload.optJSONObject("input")?.let { it.optText("name") }
                    ?: payload.optText("name")
                _thinking.value = ToolActivity(name.ifBlank { "tool" }, System.currentTimeMillis())
            }
            "tool.result", "error" -> _thinking.value = null
        }
    }

    fun onRunStarted(payload: JSONObject) {
        val session = payload.optText("sessionId").ifEmpty { sessionId.value }
        if (session.isNotEmpty()) {
            runsBySession[session] = RunInfo(payload.optText("runId"), System.currentTimeMillis())
        }
        if (session.isEmpty() || session == sessionId.value) {
            // A fresh run in this chat retires the previous outcome row (and its mood).
            outcome.value = null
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
        buffers.getOrPut(messageId) { StringBuilder() }.append(text)
        val current = messages.value.toMutableList()
        val index = current.indexOfFirst { it.id == messageId }
        val rendered = buffers[messageId].toString()
        if (index >= 0) {
            current[index] = current[index].copy(content = rendered, pending = true)
        } else {
            // Delta payloads carry no timestamp or runId — the next /messages refetch fills
            // both in; blank runId keeps the streaming tail in the group it belongs to.
            current.add(ChatMessageUi(messageId, role = "assistant", content = rendered, pending = true, createdAtMs = System.currentTimeMillis()))
        }
        messages.value = current
    }

    fun onRunFinished(payload: JSONObject) {
        val session = payload.optText("sessionId")
        if (session.isNotEmpty()) runsBySession.remove(session) else runsBySession.clear()
        if (session.isEmpty() || session == sessionId.value) {
            // WORK-09: remember how this chat's run ended — the transcript shows a done/
            // failure/stopped row and the mascot reads its mood from it. `finishedAtMs` is
            // the receipt time; the payload itself carries no timestamp.
            outcome.value = RunOutcome(
                sessionId = session.ifEmpty { sessionId.value },
                status = when (payload.optText("status")) {
                    "completed" -> OutcomeStatus.COMPLETED
                    "failed" -> OutcomeStatus.FAILED
                    else -> OutcomeStatus.STOPPED // cancelled / stopped / interrupted / unknown
                },
                finishedAtMs = System.currentTimeMillis(),
                error = payload.optText("error"),
            )
            // The laptop owns the truth (final text, splits, errors) — refetch on next poll.
            // Another session finishing must not touch this chat's buffers or working row.
            buffers.clear()
            _thinking.value = null
        }
        recomputeRunning()
    }

    /** Optimistic local stop; the run.finished event (or a new run) confirms or corrects it. */
    fun stopLocalRun() {
        runsBySession.remove(sessionId.value)
        _thinking.value = null
        recomputeRunning()
    }

    /** running is derived: only the open session's run toggles this chat's Stop button. */
    private fun recomputeRunning() {
        running.value = sessionId.value.isNotEmpty() && runsBySession.containsKey(sessionId.value)
    }

    private companion object {
        const val KEY_DRAFT = "composer_draft"
    }
}
