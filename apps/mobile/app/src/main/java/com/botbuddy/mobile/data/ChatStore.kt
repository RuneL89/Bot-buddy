package com.botbuddy.mobile.data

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
)

data class ToolActivity(val name: String, val since: Long)

/**
 * In-memory chat state fed by GET /messages + live SSE deltas. Mirrors the desktop
 * renderer: deltas accumulate per messageId and replace whatever placeholder text the
 * server had written; a reload from the laptop is the source of truth after a run ends.
 * Nothing here persists — thin client.
 */
class ChatStore {

    val sessions = MutableStateFlow<List<SessionUi>>(emptyList())
    val sessionId = MutableStateFlow("")
    val messages = MutableStateFlow<List<ChatMessageUi>>(emptyList())
    val running = MutableStateFlow(false)

    /** Composer text, kept here so a tab switch (which disposes the chat screen) never eats a draft. */
    val draft = MutableStateFlow("")
    private val _thinking = MutableStateFlow<ToolActivity?>(null)
    val thinking: StateFlow<ToolActivity?> = _thinking

    /** Sees every session change; the app graph uses it to remember the last open chat. */
    var onSessionChanged: ((String) -> Unit)? = null

    fun selectSession(id: String) {
        sessionId.value = id
        onSessionChanged?.invoke(id)
    }

    private val buffers = HashMap<String, StringBuilder>()

    /** Live tool activity for the "Buddy is working" line (mirrors the desktop activity peek). */
    fun onToolEvent(payload: JSONObject) {
        when (payload.optString("type")) {
            "tool.use" -> {
                val name = payload.optJSONObject("input")?.let { it.optString("name") }
                    ?: payload.optString("name")
                _thinking.value = ToolActivity(name.ifBlank { "tool" }, System.currentTimeMillis())
            }
            "tool.result", "error" -> _thinking.value = null
        }
    }

    fun loadSessions(body: String) {
        val array = JSONArray(body)
        sessions.value = (0 until array.length()).map { index ->
            val row = array.getJSONObject(index)
            SessionUi(
                id = row.optString("id"),
                title = row.optString("title") ?: "",
                lastActiveAt = row.optString("last_active_at"),
            )
        }
    }

    fun loadMessages(session: String, body: String) {
        selectSession(session)
        buffers.clear()
        val array = JSONArray(body)
        messages.value = (0 until array.length()).map { index ->
            val row = array.getJSONObject(index)
            ChatMessageUi(
                id = row.optString("id"),
                role = row.optString("role"),
                content = row.optString("content"),
                pending = row.optBoolean("pending"),
                queued = row.optBoolean("queued"),
            )
        }
    }

    fun newChat() {
        selectSession("")
        messages.value = emptyList()
        buffers.clear()
        draft.value = ""
    }

    fun onRunStarted(payload: JSONObject) {
        running.value = true
        if (sessionId.value.isEmpty()) {
            payload.optString("sessionId").takeIf { it.isNotEmpty() }?.let { selectSession(it) }
        }
    }

    fun onDelta(payload: JSONObject) {
        val messageId = payload.optString("messageId")
        val session = payload.optString("sessionId")
        val text = payload.optString("text")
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
            current.add(ChatMessageUi(messageId, role = "assistant", content = rendered, pending = true))
        }
        messages.value = current
    }

    fun onRunFinished(payload: JSONObject) {
        payload.optString("sessionId").takeIf { it.isNotEmpty() }?.let { session ->
            if (session == sessionId.value) {
                // The laptop owns the truth (final text, splits, errors) — refetch on next poll.
                buffers.clear()
            }
        }
        running.value = false
        _thinking.value = null
    }
}
