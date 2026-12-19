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
import com.botbuddy.mobile.data.LINK_STATUS_TEXT
import com.botbuddy.mobile.data.Mood
import com.botbuddy.mobile.data.classInWords
import com.botbuddy.mobile.data.humaniseToolName
import com.botbuddy.mobile.data.isPlaceholder
import com.botbuddy.mobile.data.notificationSnippet
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.data.shouldPostRoutineResult
import com.botbuddy.mobile.data.shouldPostRunResult
import com.botbuddy.mobile.data.vaultRequestNeedsOwner
import com.botbuddy.mobile.data.waitNeedsOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service (specialUse — a persistent live link to the owner's laptop is the
 * product; see the PROPERTY_SPECIAL_USE_FGS_SUBTYPE in the manifest) keeping one SSE
 * connection alive while the app is backgrounded, and turning events into tap-through
 * notifications under the R2-06 rules (plan §4.11):
 *
 * - Results/routines fire ONLY while the app is in the background (NTF-03 — nothing for
 *   a screen the owner is already looking at).
 * - Approvals (heads-up) fire regardless of app state, but NOT when the desktop app is
 *   in the foreground — the desktop toast already covers it (HW-8 de-dup, NTF-07).
 * - Only finished tasks and owner-action waits notify. The required foreground-service
 *   notification is static and as low-visibility as Android allows; it never shows
 *   progress or "Buddy is working".
 * No inline actions (product decision). Per-category muting is OS-level via channels
 * (Approvals / Results / Connection); in-app toggles are the R3 Hub.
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

    // MB-2 (D-MB-11): bounded runId -> botName cache fed from `run.started` so approval &
    // finish notifications include the acting bot's name when non-primary.
    private val runBotNames = LinkedHashMap<String, String>()

    // Routine runs emit both run.finished and routine.finished; remember the run id so
    // the routine's own finished alert is the single result notification.
    private val routineRunIds = LinkedHashMap<String, Boolean>()

    // HW-8: the desktop app's foreground flag, mirrored from GET /state (`desktopForeground`).
    // Refreshed on a light poll so approval de-dup stays right even between our fetches.
    @Volatile
    private var desktopForeground = false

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
            scope.launch { pollDesktopForeground() }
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
            "run.started" -> {
                val runId = payload.optText("runId")
                val botName = payload.optText("botName")
                if (runId.isNotEmpty() && botName.isNotEmpty()) {
                    runBotNames[runId] = botName
                    while (runBotNames.size > 100) {
                        val eldest = runBotNames.keys.firstOrNull() ?: break
                        runBotNames.remove(eldest)
                    }
                }
            }
            "approval.created" -> {
                val id = payload.optString("id")
                if (id.isNotEmpty() && rememberApproval(id)) {
                    // HW-8 de-dup: the desktop shows its own card/toast — the phone stays
                    // quiet while the desktop is in front. Deciding stays possible on both.
                    if (desktopForeground) return
                    val tool = payload.optString("tool_name")
                    val risk = payload.optString("risk_summary")
                    // Plan §4.11 Approvals row: "{Class}: {verb phrase}" — prefixed with
                    // the specialist bot's name when non-primary (D-MB-11).
                    val title = payload.optString("title").ifBlank { humaniseToolName(tool) }
                    val botPrefix = nonPrimaryBotName(payload)
                    val headline = if (botPrefix.isNotEmpty()) {
                        "$botPrefix · ${classInWords(payload.optString("action_class"))}: $title"
                    } else {
                        "${classInWords(payload.optString("action_class"))}: $title"
                    }
                    val actor = botPrefix.ifBlank { "Bot Buddy" }
                    notify(
                        manager,
                        CHANNEL_APPROVALS,
                        headline,
                        risk.ifBlank { "$actor is asking permission for $tool" },
                        NavTargets.TAB_APPROVALS,
                        id.hashCode(),
                        highImportance = true,
                        // F-29: the tap opens THAT card's decision sheet (approval/{id}),
                        // not just the Approvals tab.
                        approvalId = id,
                    )
                }
            }
            "approval.decided" -> {
                val id = payload.optText("id")
                if (id.isNotEmpty()) manager.cancel(id.hashCode())
            }
            "task.updated" -> {
                val taskId = payload.optText("taskId")
                val status = payload.optText("status")
                if (status == "waiting") {
                    // Only wait_for_owner needs the owner. Automated waits and vault
                    // captures either resume themselves or use their own alert above.
                    val waitKind = payload.optText("waitKind")
                    if (waitNeedsOwner(waitKind) && !desktopForeground) {
                        if (taskId.isNotEmpty() && rememberApproval("wait-$taskId")) {
                            notify(
                                manager,
                                CHANNEL_NEEDS_YOU,
                                "A task needs you",
                                "Buddy is waiting for your input — tap to open it",
                                NavTargets.TAB_TASKS,
                                ("wait-$taskId").hashCode(),
                                highImportance = true,
                                taskId = taskId,
                            )
                        }
                    }
                } else if (taskId.isNotEmpty()) {
                    // The wait resumed, finished, or was cancelled — no longer actionable.
                    manager.cancel(("wait-$taskId").hashCode())
                }
            }
            "vault.requested" -> {
                // V-14 (docs/VAULT_PLAN.md §8): a run needs vault information — the tap-
                // through fires for BACKGROUND-origin requests (D-V3: they expire in 30
                // minutes, so an away owner must hear about them), mirroring the approval
                // path incl. the HW-8 desktop-foreground de-dup. Chat/phone-origin waits
                // never expire and belong to a session the owner is in — the desktop/chat
                // surfaces cover those. Metadata only: title/site/field NAMES, no values
                // exist in the payload. The tap opens THAT request's capture sheet
                // (vault:<id> → the Vault screen's focused sheet).
                val requestId = payload.optString("requestId")
                // optText, not optString: the SSE payload carries expiresAt:null for
                // chat/phone-origin waits, and org.json's optString returns the literal
                // "null" for JSON null — which made every capture look expiring and
                // notified for origins the background gate is designed to exclude
                // (found live in the Phase-5 emulator E2E).
                val origin = payload.optText("origin")
                val expiresAt = payload.optText("expiresAt")
                val background = vaultRequestNeedsOwner(origin, expiresAt)
                if (requestId.isNotEmpty() && background && rememberApproval("vault-$requestId")) {
                    if (desktopForeground) return
                    val title = payload.optString("title").ifBlank { "information for a task" }
                    val site = payload.optString("site")
                    val fieldNames = payload.optJSONArray("fields")?.let { array ->
                        (0 until array.length()).mapNotNull { array.optString(it).ifBlank { null } }
                    }.orEmpty()
                    notify(
                        manager,
                        CHANNEL_NEEDS_YOU,
                        "Bot Buddy needs information — $title",
                        if (site.isNotEmpty()) "It will use it on $site — tap to fill it in"
                        else if (fieldNames.isNotEmpty()) "It needs ${fieldNames.joinToString(", ")} — tap to fill it in"
                        else "Tap to fill it in",
                        NavTargets.TAB_VAULT,
                        ("vault-$requestId").hashCode(),
                        highImportance = true,
                        vaultRequestId = requestId,
                    )
                }
            }
            "vault.resolved" -> {
                val requestId = payload.optText("requestId")
                if (requestId.isNotEmpty()) manager.cancel(("vault-$requestId").hashCode())
            }
            "routine.started" -> {
                val runId = payload.optText("runId")
                if (runId.isNotEmpty()) rememberRoutineRun(runId)
            }
            "run.finished" -> {
                // NTF-03: nothing for a screen the owner is looking at. The transcript
                // already carries the result; the notification is for the away case.
                // A routine's generic run finish is suppressed: routine.finished is the alert.
                val status = payload.optText("status")
                val runId = payload.optText("runId")
                val routineRun = if (runId.isEmpty()) false else routineRunIds.remove(runId) != null
                if (!shouldPostRunResult(status, AppGraph.appInForeground.value, routineRun)) return
                // Plan §4.11 Results row: "Done: {first line}" / "Failed: {reason}" — the
                // first assistant line is one small fetch, best-effort (ISSUE-4).
                val session = payload.optText("sessionId").takeIf { it.isNotEmpty() }
                val botPrefix = nonPrimaryBotName(payload)
                scope.launch {
                    val (title, text) = resultContent(status, payload.optString("error"), session, botPrefix)
                    notify(
                        manager,
                        CHANNEL_RESULTS,
                        title,
                        text,
                        NavTargets.TAB_CHAT,
                        idFor(payload),
                        highImportance = false,
                        sessionId = session,
                        mood = if (status == "completed") Mood.HAPPY else Mood.CONCERNED,
                    )
                }
            }
            "routine.finished" -> {
                val status = payload.optText("status")
                if (!shouldPostRoutineResult(status, AppGraph.appInForeground.value)) return
                val routineName = payload.optString("name", "Routine")
                val summary = payload.optString("summary").ifBlank { if (status == "done") "Completed" else "Failed" }
                // NAV-09: the notification opens Routines focused on this routine, not just
                // the activity tab. (The decision sheet inside chat arrived with R2-04.)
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

    /**
     * HW-8: a light poll of `GET /state` keeps `desktopForeground` current (the field is
     * not secret and /state is device-allowed). Failures leave the last known value —
     * a missed poll at worst delays one notification.
     */
    private suspend fun pollDesktopForeground() {
        while (true) {
            runCatching {
                withContext(Dispatchers.IO) {
                    val body = AppGraph.api.request("/state")
                    desktopForeground = org.json.JSONObject(body).optBoolean("desktopForeground", false)
                }
            }
            delay(DESKTOP_POLL_MS)
        }
    }

    private fun rememberRoutineRun(runId: String) {
        routineRunIds[runId] = true
        while (routineRunIds.size > SEEN_APPROVALS_MAX) {
            val eldest = routineRunIds.keys.firstOrNull() ?: break
            routineRunIds.remove(eldest)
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

    /** Return the acting specialist bot's name, or "" when the primary Bot Buddy is acting. */
    private fun nonPrimaryBotName(payload: org.json.JSONObject): String {
        val botId = payload.optText("botId").ifBlank { payload.optText("bot_id") }
        val known = if (botId.isNotEmpty()) AppGraph.bots.botById(botId) else null
        if (known != null) return if (known.isPrimary) "" else known.name
        val runId = payload.optText("runId").ifBlank { payload.optText("run_id") }
        val name = payload.optText("botName").ifBlank { runBotNames[runId].orEmpty() }.trim()
        if (name.isEmpty()) return ""
        val primary = AppGraph.bots.primaryBot()
        if (primary != null && primary.name.equals(name, ignoreCase = true)) return ""
        if (name.equals("Buddy", ignoreCase = true) || name.equals("Bot Buddy", ignoreCase = true)) return ""
        return name
    }

    /**
     * Plan §4.11 Results content: "Done: {first line}" / "Failed: {reason}", prefixed with
     * the specialist bot's name when non-primary (D-MB-11).
     */
    private suspend fun resultContent(
        status: String,
        error: String,
        session: String?,
        botPrefix: String = "",
    ): Pair<String, String> {
        val prefix = if (botPrefix.isNotEmpty()) "$botPrefix · " else ""
        if (status == "failed") {
            val reason = error.lineSequence().firstOrNull { it.isNotBlank() } ?: "The run failed"
            return "${prefix}Failed: $reason" to reason.take(180)
        }
        var content = ""
        if (session != null) {
            runCatching {
                withContext(Dispatchers.IO) {
                    val rows = org.json.JSONArray(AppGraph.api.request("/messages?sessionId=$session"))
                    for (i in rows.length() - 1 downTo 0) {
                        val row = rows.optJSONObject(i) ?: continue
                        if (row.optText("role") != "assistant") continue
                        val text = row.optText("content")
                        val placeholder = row.optBoolean("placeholder") || isPlaceholder(pending = false, content = text)
                        if (text.isNotBlank() && !placeholder) {
                            content = text
                            break
                        }
                    }
                }
            }
        }
        val firstLine = content.lineSequence().firstOrNull { it.isNotBlank() } ?: ""
        val title = if (firstLine.isNotBlank()) {
            "${prefix}Done: $firstLine"
        } else if (botPrefix.isNotEmpty()) {
            "$botPrefix finished the task"
        } else {
            "Buddy finished the task"
        }
        val body = if (content.isNotBlank()) notificationSnippet(content) else "Tap to open the chat"
        return title to body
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
        taskId: String? = null,
        approvalId: String? = null,
        vaultRequestId: String? = null,
        mood: Mood = Mood.IDLE,
    ) {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(NavTargets.EXTRA_TAB, tab)
            sessionId?.takeIf { it.isNotEmpty() && it != "null" }?.let { putExtra(NavTargets.EXTRA_SESSION, it) }
            routineId?.takeIf { it.isNotEmpty() && it != "null" }?.let { putExtra(NavTargets.EXTRA_ROUTINE, it) }
            taskId?.takeIf { it.isNotEmpty() && it != "null" }?.let { putExtra(NavTargets.EXTRA_TASK, it) }
            approvalId?.takeIf { it.isNotEmpty() && it != "null" }?.let { putExtra(NavTargets.EXTRA_APPROVAL, it) }
            vaultRequestId?.takeIf { it.isNotEmpty() && it != "null" }?.let { putExtra(NavTargets.EXTRA_VAULT_REQUEST, it) }
        }
        val pending = PendingIntent.getActivity(
            this,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setLargeIcon(NotificationMascot.bitmap(this, mood))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(id, notification) }
    }

    private fun statusNotification(): Notification {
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
            .setContentText(LINK_STATUS_TEXT)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(pending)
            .build()
    }

    private fun connectedNotification(): Notification = statusNotification()

    private fun createChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_APPROVALS, "Approvals", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Cards waiting for your decision"
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_NEEDS_YOU, "Needs you", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Tasks waiting for your input"
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_RESULTS, "Results", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Task and routine results while the app is in the background"
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, "Connection", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Keeps the live link to your laptop running"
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
        const val CHANNEL_NEEDS_YOU = "needsyou"
        const val CHANNEL_RESULTS = "results"
        const val CHANNEL_STATUS = "connection"
        const val NOTIF_ID = 42

        /** Keep the last 200 approval ids (ENG-05). */
        const val SEEN_APPROVALS_MAX = 200

        /** Pause before re-kicking after a timeout, so the teardown settles first. */
        const val RESTART_DELAY_MS = 2_000L

        /** HW-8 poll cadence: cheap request, fresh enough for the approval de-dup. */
        const val DESKTOP_POLL_MS = 45_000L
    }
}
