package com.botbuddy.mobile.data

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class ConnState(val live: Boolean, val detail: String)

/**
 * Liveness contract with the host: the SSE stream carries `: hb` comment frames every
 * 25 s (server.ts startHeartbeat), so a bounded read timeout SELF-HEALS a half-open
 * socket. With the old readTimeout(0) a link that went silent mid-frame (phone sleep,
 * Wi-Fi↔cellular, Tailscale path change) blocked readUtf8Line() forever: no IOException,
 * conn stayed "live", the reconnect loop never ran — and every run looked endless until
 * the owner re-entered the chat (HTTP still worked; only the event stream was dead).
 * 75 s tolerates two missed heartbeats before declaring the link dead.
 */
const val SSE_HEARTBEAT_TIMEOUT_MS = 75_000L

/**
 * One long-lived SSE connection to the laptop while the app is open, on a background
 * thread, with exponential-backoff reconnect (mirrors the desktop app's reconnect loop).
 * Comment frames (`: hb`) are heartbeats — they confirm the stream is alive, and their
 * absence ([SSE_HEARTBEAT_TIMEOUT_MS]) breaks the read and starts a reconnect.
 * Every parsed event is dispatched to the in-memory stores; nothing is persisted.
 */
class LiveConnection(
    private val store: ConnectionStore,
    private val chat: ChatStore,
    private val approvals: ApprovalsStore,
    private val activity: ActivityStore,
    private val runs: RunStore,
    private val tasks: TasksStore,
    private val routines: RoutinesStore? = null,
    private val vaultRequests: VaultRequestsStore? = null,
    private val bots: BotsStore? = null,
) {

    val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(SSE_HEARTBEAT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    @Volatile
    private var running = false

    @Volatile
    private var call: Call? = null

    private var thread: Thread? = null

    private val _conn = MutableStateFlow(ConnState(false, "offline"))
    val conn: StateFlow<ConnState> = _conn

    /**
     * Fired only when a previously-live link re-establishes (WORK-08). The app graph uses
     * it to reconcile state the laptop owns: refresh the transcript and resolve a send
     * whose POST response was lost while the link was down. Called on the SSE thread.
     */
    var onReconnected: (() -> Unit)? = null

    /** Fired when bot inventory state may have changed (`bot.*`, `run.*`, approvals/waits). */
    var onBotsRefreshRequested: (() -> Unit)? = null

    /** Raw events for the notification service; replay-free, drops on overflow. */
    val rawEvents = MutableSharedFlow<Pair<String, JSONObject>>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "botbuddy-live").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        call?.cancel()
        thread?.interrupt()
        thread = null
    }

    /**
     * F-13: the owner tapped Retry on the offline banner — drop the current attempt and
     * start a fresh loop with a clean backoff instead of waiting out the next scheduled one.
     */
    fun reconnectNow() {
        val wasRunning = running
        stop()
        if (wasRunning) start()
    }

    private fun loop() {
        var backoffMs = 1500L
        // "Reconnect" means: live at least once before, then lost, then live again. The very
        // first connection must not fire (nothing to reconcile yet).
        var everConnected = false
        while (running) {
            try {
                _conn.value = ConnState(false, "connecting…")
                val request = Request.Builder()
                    .url(store.baseUrl + "/events")
                    .header("Authorization", "Bearer ${store.token}")
                    .header("X-BB-Device", store.deviceId)
                    .header("Accept", "text/event-stream")
                    .build()
                val newCall = client.newCall(request)
                call = newCall
                newCall.execute().use { response ->
                    if (!response.isSuccessful) throw IOException("laptop answered HTTP ${response.code}")
                    _conn.value = ConnState(true, "live")
                    if (everConnected) onReconnected?.invoke()
                    everConnected = true
                    backoffMs = 1500L
                    val source = response.body?.source() ?: throw IOException("empty stream")
                    var event = ""
                    val data = StringBuilder()
                    while (running) {
                        val line = source.readUtf8Line() ?: throw IOException("stream closed")
                        when {
                            line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                            line.startsWith("data:") -> {
                                data.append(line.removePrefix("data:").trim())
                                data.append('\n')
                            }
                            line.isEmpty() -> {
                                if (event.isNotEmpty() || data.isNotEmpty()) {
                                    dispatch(event.ifEmpty { "message" }, data.toString().trim())
                                }
                                event = ""
                                data.setLength(0)
                            }
                            line.startsWith(":") -> _conn.value = ConnState(true, "live")
                        }
                    }
                    throw IOException("stream closed")
                }
            } catch (error: IOException) {
                if (!running) return
                _conn.value = ConnState(false, error.message ?: "offline")
            } catch (error: InterruptedException) {
                return
            }
            try {
                Thread.sleep(backoffMs)
            } catch (_: InterruptedException) {
                return
            }
            backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
        }
    }

    private fun dispatch(name: String, data: String) {
        val payload = runCatching { JSONObject(data) }.getOrNull() ?: return
        rawEvents.tryEmit(name to payload)
        runCatching {
            when (name) {
                "run.started" -> {
                    chat.onRunStarted(payload)
                    runs.onRunStarted(payload) // the card's acknowledged → running hand-over
                    onBotsRefreshRequested?.invoke()
                }
                "message.delta" -> chat.onDelta(payload)
                "run.finished" -> {
                    chat.onRunFinished(payload)
                    runs.onRunFinished(payload) // the card collapses into the run summary row
                    onBotsRefreshRequested?.invoke()
                }
                // Multi-bot lifecycle SSE events (docs/MULTI_BOT_PLAN.md §7): keep the
                // inventory and per-screen pickers fresh across Desktop & Phone.
                "bot.created", "bot.updated" -> onBotsRefreshRequested?.invoke()
                "bot.deleted" -> {
                    bots?.onBotDeleted(payload.optText("botId"))
                    onBotsRefreshRequested?.invoke()
                }
                // R1-07/HOST-01: every event below used to be silently dropped.
                "message.queued" -> chat.onQueuedMessage(payload) // CHAT-11: the queued badge
                "notify" -> chat.onNotify(payload) // CHAT-13: Buddy's own line in the chat
                "autonomy.changed" -> chat.onAutonomyChanged(payload) // laptop-wide pause flag
                "approval.created" -> {
                    approvals.onCreated(payload)
                    onBotsRefreshRequested?.invoke()
                }
                "approval.decided" -> {
                    approvals.onDecided(payload)
                    chat.onApprovalDecided(payload) // F-21: the run summary's "· 1 ask" count
                    onBotsRefreshRequested?.invoke()
                }
                "run.event" -> {
                    activity.onRunEvent(payload)
                    chat.onToolEvent(payload) // run errors land here as outcome FAILED (CHAT-12)
                    runs.onRunEvent(payload) // R2-01: steps + action phrase (the run card's reasoning buffer is gone — thinking lives in ChatStore's per-runId 64 KB-tail buffers)
                }
                // Task/routine/gmail status reaches the phone through REST refreshes of
                // their screens and through LiveService notifications (rawEvents above) —
                // listed explicitly so a renamed event or new payload shows up here, never
                // as a silent drop (HOST-01).
                "task.updated" -> tasks.onTaskUpdated(payload) // TASK-08: live, in place
                // F-34: the routine lifecycle lands in the routines store (running marks,
                // the paused switch) instead of waiting for the screen's next refresh.
                "routine.started" -> routines?.onRoutineStarted(payload)
                "routine.paused" -> routines?.onRoutinePaused(payload)
                "routine.finished" -> routines?.onRoutineFinished(payload)
                // V-14 (docs/VAULT_PLAN.md §8): the capture loop — a run asked for vault
                // information; the requests store holds it until `vault.resolved` (any
                // outcome: fulfilled, denied, expired) removes it.
                "vault.requested" -> {
                    vaultRequests?.onRequested(payload)
                    onBotsRefreshRequested?.invoke()
                }
                "vault.resolved" -> {
                    vaultRequests?.onResolved(payload)
                    onBotsRefreshRequested?.invoke()
                }
                "gmail.newMessage",
                "event.emitted",
                -> Unit
            }
        }
    }
}
