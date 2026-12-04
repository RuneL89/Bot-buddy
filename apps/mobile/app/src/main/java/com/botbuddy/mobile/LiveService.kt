package com.botbuddy.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.botbuddy.mobile.data.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service (specialUse — a persistent live link to the owner's laptop is the
 * product; see the PROPERTY_SPECIAL_USE_FGS_SUBTYPE in the manifest) keeping one SSE
 * connection alive while the app is backgrounded, and turning events into tap-through
 * notifications: approvals, run results, routine results. No inline actions (product
 * decision).
 */
class LiveService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // NTF-04: every app open calls startForegroundService, i.e. onStartCommand many times a
    // day — but rawEvents must be collected exactly once per process or collectors (and
    // notifications) accumulate. Set up in onCreate, never per start.
    private var collectorStarted = false

    // ENG-05: bounded, not unbounded — a day of approval events must not grow this forever.
    // Oldest ids are evicted; they are also the least likely to be seen again.
    private val seenApprovals = LinkedHashMap<String, Boolean>()

    override fun onCreate() {
        super.onCreate()
        // START_STICKY can resurrect this service in a fresh process where MainActivity
        // never ran — make sure the singletons exist.
        AppGraph.init(this)
        createChannels()
        if (!collectorStarted) {
            collectorStarted = true
            scope.launch {
                AppGraph.live.rawEvents.collect { (name, payload) -> handleEvent(name, payload) }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, connectedNotification())
        AppGraph.live.start()
        return START_STICKY
    }

    /**
     * NTF-02, defensive: specialUse has no scheduled timeout today, but if the system ever
     * calls one of these, the link must not die silently. The service stops itself cleanly
     * and re-kicks a fresh instance once the teardown settles — its onCreate re-registers
     * the single collector and onStartCommand re-foregrounds + live.start()s (the
     * connection loop itself retries with backoff). If the re-kick is refused (background
     * start limits), START_STICKY and the next app open bring the link back anyway.
     */
    override fun onTimeout(startId: Int, fgsType: Int) = onForegroundTimeout(fgsType)

    override fun onTimeout(startId: Int) = onForegroundTimeout(0)

    private fun onForegroundTimeout(fgsType: Int) {
        Log.w(TAG, "foreground-service timeout (type=$fgsType) — restarting the live link")
        stopSelf()
        Handler(Looper.getMainLooper()).postDelayed({
            runCatching {
                ContextCompat.startForegroundService(
                    applicationContext,
                    Intent(applicationContext, LiveService::class.java),
                )
            }
        }, RESTART_DELAY_MS)
    }

    private fun handleEvent(name: String, payload: org.json.JSONObject) {
        val manager = getSystemService(NotificationManager::class.java)
        when (name) {
            "approval.created" -> {
                val id = payload.optString("id")
                if (id.isNotEmpty() && rememberApproval(id)) {
                    val tool = payload.optString("tool_name")
                    val risk = payload.optString("risk_summary")
                    notify(
                        manager,
                        CHANNEL_APPROVALS,
                        "Approval needed: $tool",
                        risk.ifBlank { "Bot Buddy is asking permission for $tool" },
                        NavTargets.TAB_APPROVALS,
                        id.hashCode(),
                        highImportance = true,
                    )
                }
            }
            "run.finished" -> {
                val status = payload.optString("status")
                val text = when (status) {
                    "completed" -> "Buddy finished the task"
                    "failed" -> "Buddy's task failed"
                    else -> return
                }
                // Open the conversation that finished, not just the chat tab.
                val session = payload.optString("sessionId").takeIf { it.isNotEmpty() && it != "null" }
                notify(
                    manager,
                    CHANNEL_RESULTS,
                    text,
                    "Tap to open the chat",
                    NavTargets.TAB_CHAT,
                    idFor(payload),
                    highImportance = false,
                    sessionId = session,
                )
            }
            "routine.finished" -> {
                val routineName = payload.optString("name", "Routine")
                val status = payload.optString("status")
                val summary = payload.optString("summary").ifBlank { if (status == "done") "Completed" else "Failed" }
                // NAV-09: the notification opens Routines focused on this routine, not just
                // the activity tab. (The decision sheet inside chat arrives with R2-04.)
                notify(
                    manager,
                    CHANNEL_RESULTS,
                    "$routineName ${if (status == "done") "ready" else "failed"}",
                    summary.take(180),
                    NavTargets.TAB_ROUTINES,
                    idFor(payload),
                    highImportance = false,
                    routineId = payload.optString("routineId"),
                )
            }
        }
    }

    /** True the first time an id is seen; false when it is a duplicate or was evicted before. */
    private fun rememberApproval(id: String): Boolean {
        if (seenApprovals.put(id, true) != null) return false
        while (seenApprovals.size > SEEN_APPROVALS_MAX) {
            val eldest = seenApprovals.keys.firstOrNull() ?: break
            seenApprovals.remove(eldest)
        }
        return true
    }

    private fun idFor(payload: org.json.JSONObject): Int =
        (payload.optString("runId") + payload.optString("routineId") + payload.optString("taskId")).hashCode()

    private fun notify(
        manager: NotificationManager,
        channel: String,
        title: String,
        text: String,
        tab: String,
        id: Int,
        highImportance: Boolean,
        sessionId: String? = null,
        routineId: String? = null,
    ) {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(NavTargets.EXTRA_TAB, tab)
            sessionId?.takeIf { it.isNotEmpty() && it != "null" }?.let { putExtra(NavTargets.EXTRA_SESSION, it) }
            routineId?.takeIf { it.isNotEmpty() && it != "null" }?.let { putExtra(NavTargets.EXTRA_ROUTINE, it) }
        }
        val pending = PendingIntent.getActivity(
            this,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(id, notification) }
    }

    private fun connectedNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Bot Buddy is linked")
            .setContentText("Connected to your laptop over Tailscale")
            .setOngoing(true)
            .setContentIntent(pending)
            .build()
    }

    private fun createChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_APPROVALS, "Approvals", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Cards waiting for your decision"
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_RESULTS, "Results", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Task and routine results"
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, "Connection", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Laptop link status"
            },
        )
    }

    override fun onDestroy() {
        scope.cancel()
        AppGraph.live.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "LiveService"
        const val CHANNEL_APPROVALS = "approvals"
        const val CHANNEL_RESULTS = "results"
        const val CHANNEL_STATUS = "connection"
        const val NOTIF_ID = 42

        /** Keep the last 200 approval ids (ENG-05). */
        const val SEEN_APPROVALS_MAX = 200

        /** Pause before re-kicking after a timeout, so the teardown settles first. */
        const val RESTART_DELAY_MS = 2_000L
    }
}
