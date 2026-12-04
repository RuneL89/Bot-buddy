package com.botbuddy.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.botbuddy.mobile.data.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service (dataSync) keeping one SSE connection to the laptop alive while
 * the app is backgrounded, and turning events into tap-through notifications:
 * approvals, run results, routine results. No inline actions (product decision).
 */
class LiveService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val seenApprovals = HashSet<String>()

    override fun onCreate() {
        super.onCreate()
        // START_STICKY can resurrect this service in a fresh process where MainActivity
        // never ran — make sure the singletons exist.
        AppGraph.init(this)
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, connectedNotification())
        val live = AppGraph.live
        live.start()
        scope.launch {
            live.rawEvents.collect { (name, payload) -> handleEvent(name, payload) }
        }
        return START_STICKY
    }

    private fun handleEvent(name: String, payload: org.json.JSONObject) {
        val manager = getSystemService(NotificationManager::class.java)
        when (name) {
            "approval.created" -> {
                val id = payload.optString("id")
                if (id.isNotEmpty() && seenApprovals.add(id)) {
                    val tool = payload.optString("tool_name")
                    val risk = payload.optString("risk_summary")
                    notify(
                        manager,
                        CHANNEL_APPROVALS,
                        "Approval needed: $tool",
                        risk.ifBlank { "Bot Buddy is asking permission for $tool" },
                        TAB_APPROVALS,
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
                notify(manager, CHANNEL_RESULTS, text, "Tap to open the chat", TAB_CHAT, idFor(payload), highImportance = false, sessionId = session)
            }
            "routine.finished" -> {
                val routineName = payload.optString("name", "Routine")
                val status = payload.optString("status")
                val summary = payload.optString("summary").ifBlank { if (status == "done") "Completed" else "Failed" }
                notify(
                    manager,
                    CHANNEL_RESULTS,
                    "$routineName ${if (status == "done") "ready" else "failed"}",
                    summary.take(180),
                    TAB_ACTIVITY,
                    idFor(payload),
                    highImportance = false,
                )
            }
        }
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
    ) {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_TAB, tab)
            sessionId?.let { putExtra(EXTRA_SESSION, it) }
        }
        val pending = PendingIntent.getActivity(
            this,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, channel)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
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
            .setSmallIcon(android.R.drawable.stat_notify_sync)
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
        const val CHANNEL_APPROVALS = "approvals"
        const val CHANNEL_RESULTS = "results"
        const val CHANNEL_STATUS = "connection"
        const val NOTIF_ID = 42
        const val EXTRA_TAB = "tab"
        const val TAB_APPROVALS = "approvals"
        const val TAB_CHAT = "chat"
        const val TAB_ACTIVITY = "activity"

        /** Tab extras used by notifications and app shortcuts. */
        const val TAB_TASKS = "tasks"

        /** App-shortcut action: open a fresh chat. */
        const val ACTION_NEW_CHAT = "com.botbuddy.mobile.NEW_CHAT"

        /** The conversation a notification points at (run results). */
        const val EXTRA_SESSION = "session"
    }
}
