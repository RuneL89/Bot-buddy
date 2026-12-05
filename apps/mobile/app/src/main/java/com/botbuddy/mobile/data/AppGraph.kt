package com.botbuddy.mobile.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Process-wide singletons. The foreground service and the activity share the same
 * connection and in-memory stores — there is still nothing persisted on disk beyond the
 * encrypted connection record, the last-open chat id, and the plain-prefs composer draft.
 */
object AppGraph {
    lateinit var store: ConnectionStore
        private set
    lateinit var api: ApiClient
        private set
    lateinit var chat: ChatStore
        private set
    lateinit var approvals: ApprovalsStore
        private set
    lateinit var activity: ActivityStore
        private set
    lateinit var runs: RunStore
        private set
    lateinit var live: LiveConnection
        private set

    @Synchronized
    fun init(context: Context) {
        if (::store.isInitialized) return
        val app = context.applicationContext
        store = ConnectionStore(app)
        api = ApiClient(store)
        chat = ChatStore(uiPrefs = app.getSharedPreferences("botbuddy_ui", Context.MODE_PRIVATE))
        approvals = ApprovalsStore()
        activity = ActivityStore()
        runs = RunStore()
        live = LiveConnection(store, chat, approvals, activity, runs)
        // Remember the last open chat (an id, not content) so a restart reopens it, and
        // keep the run card pointed at the open chat — the card is keyed per session.
        chat.onSessionChanged = {
            store.lastSessionId = it
            runs.currentSessionId.value = it
        }
        runs.currentSessionId.value = store.lastSessionId
        // WORK-08 reconciliation: the link came back after being live. Refresh the open
        // transcript (this confirms a delivered/queued send), then settle a send whose POST
        // response was lost while the link was down — decided by evidence in /messages,
        // never by resending blindly. R2-07 extends this to the run card: the run's live
        // state is re-read from `GET /runs/:id` so steps/status resume after a link drop
        // (or a process restart, where only /messages' pending rows remember the run).
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        live.onReconnected = {
            scope.launch {
                val session = chat.sessionId.value
                val refreshed = if (session.isEmpty()) true
                else runCatching {
                    chat.loadMessages(session, api.request("/messages?sessionId=$session"))
                }.isSuccess
                if (refreshed) chat.settleSendAfterReconnect()
                if (session.isNotEmpty()) reconcileRun(session)
            }
        }
    }

    /**
     * Re-read the open session's run from REST. The run id comes from the card itself, or
     * — after a process restart, where the card is gone — from the transcript's still-
     * pending assistant rows (the host stamps runId on every /messages row).
     */
    private fun reconcileRun(session: String) {
        val runId = runs.cardFor(session)?.runId?.ifBlank { null }
            ?: chat.messages.value.lastOrNull { it.role == "assistant" && it.pending && it.runId.isNotBlank() }?.runId
            ?: return
        val body = runCatching { api.request("/runs/$runId") }.getOrNull() ?: return
        val status = runs.reconcile(session, body) ?: return
        // The run finished while the link was down: no run.finished event will arrive on
        // this connection, so the transcript's done/failure/stopped row is written from
        // the host's run record (same shape the SSE event would have carried).
        if (status.isFinished) {
            chat.onRunFinished(
                JSONObject()
                    .put("sessionId", session)
                    .put("runId", runId)
                    .put(
                        "status",
                        when (status) {
                            RunCardStatus.COMPLETED -> "completed"
                            RunCardStatus.FAILED -> "failed"
                            else -> "cancelled"
                        },
                    ),
            )
        }
    }
}
