package com.botbuddy.mobile.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
    lateinit var tasks: TasksStore
        private set
    lateinit var routines: RoutinesStore
        private set
    lateinit var vault: VaultStore
        private set
    lateinit var vaultRequests: VaultRequestsStore
        private set
    // Hub ▸ Skills & plugins (docs/SKILLS_PHONE_PLAN.md §4.4): the read-only lists plus
    // the per-bot tools matrix and its one admitted write, shared with any future pull.
    lateinit var skills: SkillsStore
        private set
    // Multi-bot inventory, setup wizard, settings & workspace files (docs/MULTI_BOT_PLAN.md §7).
    lateinit var bots: BotsStore
        private set
    lateinit var live: LiveConnection
        private set

    /**
     * R2-06 (HW-8, NTF-03): is THIS app on screen? Wired from ProcessLifecycleOwner in
     * MainActivity; read by LiveService to keep finish/routine notifications off while
     * the owner is already looking at the app. False until the first resume.
     */
    val appInForeground = MutableStateFlow(false)

    /**
     * NTF-06 + F-35: the once-per-install prompt gates, hung off the first COMPLETED run
     * (never at pairing). Backed by [FirstReplyGates] so the JVM suite pins the timing;
     * the persisted flags live in [ConnectionStore].
     */
    val permissionPromptNeeded: StateFlow<Boolean>
        get() = gates.notificationPromptNeeded
    val batteryPromptNeeded: StateFlow<Boolean>
        get() = gates.batteryPromptNeeded
    private lateinit var gates: FirstReplyGates

    /** The activity consumed the gate after showing (or declining) the prompt. */
    fun consumeNotificationPrompt() = gates.consumeNotificationPrompt()
    fun consumeBatteryPrompt() = gates.consumeBatteryPrompt()

    @Synchronized
    fun init(context: Context) {
        if (::store.isInitialized) return
        val app = context.applicationContext
        store = ConnectionStore(app)
        api = ApiClient(store)
        chat = ChatStore(uiPrefs = app.getSharedPreferences("botbuddy_ui", Context.MODE_PRIVATE))
        // NTF-06 + F-35 wiring: the store says "a run completed"; each prompt's persisted
        // flag decides whether THIS is still the install's first success for it, and only
        // then raises that gate. One moment, two once-per-install asks, both after value.
        gates = FirstReplyGates(
            notificationSeen = { store.firstReplySeen },
            batterySeen = { store.batteryPromptSeen },
            markNotificationSeen = { store.firstReplySeen = true },
            markBatterySeen = { store.batteryPromptSeen = true },
        )
        chat.onFirstSuccessfulReply = { gates.onFirstSuccessfulReply() }
        approvals = ApprovalsStore()
        activity = ActivityStore()
        runs = RunStore()
        tasks = TasksStore()
        routines = RoutinesStore()
        // Vault manager (docs/VAULT_PLAN.md §8): masked rows per category, plus the V-14
        // capture store — vault.requested/vault.resolved land in it through the connection.
        vault = VaultStore()
        vaultRequests = VaultRequestsStore()
        skills = SkillsStore()
        bots = BotsStore()
        if (store.activeBotId.isNotEmpty()) bots.setActiveBotId(store.activeBotId)
        bots.onActiveBotChanged = { next ->
            if (store.activeBotId != next) store.activeBotId = next
        }
        live = LiveConnection(store, chat, approvals, activity, runs, tasks, routines, vaultRequests, bots)
        live.onBotsRefreshRequested = { refreshBots() }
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
        ioScope = scope
        live.onReconnected = {
            scope.launch {
                val session = chat.sessionId.value
                val refreshed = if (session.isEmpty()) true
                else runCatching {
                    chat.loadMessages(session, api.request("/messages?sessionId=$session"))
                }.isSuccess
                if (refreshed) chat.settleSendAfterReconnect()
                if (session.isNotEmpty()) reconcileRun(session)
                refreshAutonomy()
                refreshApprovals()
                refreshVaultRequests()
                refreshBots()
            }
        }
    }

    /** Refresh the enriched multi-bot inventory (`GET /bots`) on IO. */
    fun refreshBots() {
        ioScope.launch {
            runCatching {
                bots.refresh(api)
                val resolved = bots.activeBotId.value
                if (resolved.isNotEmpty() && store.activeBotId != resolved) {
                    store.activeBotId = resolved
                }
            }
        }
    }

    /** Switch the active bot everywhere (persisted id + reactive state). */
    fun selectBot(botId: String) {
        if (botId.isBlank()) return
        store.activeBotId = botId
        bots.setActiveBotId(botId)
    }

    /**
     * Sprint-7 ISSUE-2: the Needs-you pill must be right from the moment the link is up,
     * not only after the Approvals tab has been visited — the host's pending list is the
     * source of truth and SSE only carries changes from now on.
     */
    fun refreshApprovals() {
        ioScope.launch {
            runCatching {
                approvals.load(api.request("/approvals"))
            }
        }
    }

    /**
     * V-14: the same contract for pending vault captures — reconcile GET /vault/requests
     * whenever the link comes up, so a request that arrived while the app was closed (or
     * a process restart wiped the SSE-fed list) is right from the first connect.
     */
    fun refreshVaultRequests() {
        ioScope.launch {
            runCatching {
                vaultRequests.load(api.request("/vault/requests"))
            }
        }
    }

    /** The app graph's one IO scope (reconnect reconcile, autonomy refresh, pause calls). */
    private lateinit var ioScope: CoroutineScope

    /**
     * R2-05 (STAT-02): the autonomy pause is laptop-wide state the phone only learns
     * through `autonomy.changed` — which fires on CHANGES, never on connect. Re-read
     * `GET /autonomy` whenever the link (re)establishes so the red banner reflects
     * reality instead of a possibly pre-connection guess.
     */
    fun refreshAutonomy() {
        ioScope.launch {
            runCatching {
                val body = api.request("/autonomy")
                chat.autonomyPaused.value = JSONObject(body).optBoolean("paused", false)
            }
        }
    }

    /**
     * POST /autonomy/pause — the same route the desktop tray uses. Fire-and-forget for the
     * caller, but NO longer optimistic (sprint-8 verifier observation): the flag is set
     * from what the laptop answers, not from what we hoped. Await the POST, then re-probe
     * `GET /autonomy` with a 2 s timeout and adopt the truth — if the pause request was
     * lost or the host refused, the red banner stays honest instead of vanishing on faith.
     */
    fun setAutonomyPaused(paused: Boolean) {
        ioScope.launch { setAutonomyPausedVerified(paused) }
    }

    /** The await-POST-then-verify body, split out so the JVM tests can pin the contract. */
    suspend fun setAutonomyPausedVerified(paused: Boolean): Boolean {
        val posted = runCatching {
            api.request("/autonomy/pause", "POST", JSONObject().put("paused", paused))
        }.isSuccess
        val truth = runCatching {
            kotlinx.coroutines.withTimeout(2_000L) {
                JSONObject(api.request("/autonomy")).optBoolean("paused", paused)
            }
        }.getOrNull()
        // No answer at all: keep the caller's value rather than flapping the banner, but
        // the refresh on reconnect (`refreshAutonomy`) settles it from the laptop next.
        chat.autonomyPaused.value = truth ?: paused
        return posted && truth == paused
    }

    /**
     * Public entry for the screens (stuck-chat fix, 2026-12-19): settle ONE session
     * against the laptop on IO — the chat screen calls this on entry and on every
     * (re)connect. Early-returns when the session has nothing to settle (no active card
     * and no pending row), so it is cheap to call unconditionally.
     */
    fun reconcileSession(session: String) {
        if (session.isBlank()) return
        ioScope.launch { reconcileRun(session) }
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
            // The outcome row alone leaves the transcript's pending rows pending (only a
            // /messages reload clears them — on the SSE path the running flip drives that
            // reload; the reconcile path must do it itself).
            runCatching {
                chat.loadMessages(session, api.request("/messages?sessionId=$session"))
            }
        }
    }
}
