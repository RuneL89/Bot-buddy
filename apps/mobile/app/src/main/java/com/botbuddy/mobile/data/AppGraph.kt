package com.botbuddy.mobile.data

import android.content.Context

/**
 * Process-wide singletons. The foreground service and the activity share the same
 * connection and in-memory stores — there is still nothing persisted on disk
 * beyond the encrypted connection record.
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
        chat = ChatStore()
        approvals = ApprovalsStore()
        activity = ActivityStore()
        live = LiveConnection(store, chat, approvals, activity)
        // Remember the last open chat (an id, not content) so a restart reopens it.
        chat.onSessionChanged = { store.lastSessionId = it }
    }
}
