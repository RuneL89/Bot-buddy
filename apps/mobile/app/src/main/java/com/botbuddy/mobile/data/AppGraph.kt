package com.botbuddy.mobile.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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
        live = LiveConnection(store, chat, approvals, activity)
        // Remember the last open chat (an id, not content) so a restart reopens it.
        chat.onSessionChanged = { store.lastSessionId = it }
        // WORK-08 reconciliation: the link came back after being live. Refresh the open
        // transcript (this confirms a delivered/queued send), then settle a send whose POST
        // response was lost while the link was down — decided by evidence in /messages,
        // never by resending blindly.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        live.onReconnected = {
            scope.launch {
                val session = chat.sessionId.value
                val refreshed = if (session.isEmpty()) true
                else runCatching {
                    chat.loadMessages(session, api.request("/messages?sessionId=$session"))
                }.isSuccess
                if (refreshed) chat.settleSendAfterReconnect()
            }
        }
    }
}
