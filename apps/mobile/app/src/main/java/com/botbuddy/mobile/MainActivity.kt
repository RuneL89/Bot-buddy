package com.botbuddy.mobile

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.botbuddy.mobile.data.AppGraph
import com.botbuddy.mobile.data.ApprovalUi
import com.botbuddy.mobile.data.isFinished
import com.botbuddy.mobile.data.needsYouCount
import com.botbuddy.mobile.ui.AboutScreen
import com.botbuddy.mobile.ui.ActivityScreen
import com.botbuddy.mobile.ui.AlwaysAllowDialogV2
import com.botbuddy.mobile.ui.ApprovalRulesScreen
import com.botbuddy.mobile.ui.ApprovalsScreen
import com.botbuddy.mobile.ui.BotInventoryScreen
import com.botbuddy.mobile.ui.BotSettingsScreen
import com.botbuddy.mobile.ui.BotWizardScreen
import com.botbuddy.mobile.ui.ChatScreen
import com.botbuddy.mobile.ui.CodingScreen
import com.botbuddy.mobile.ui.DecisionSheet
import com.botbuddy.mobile.ui.HubScreen
import com.botbuddy.mobile.ui.HubSettingsScreen
import com.botbuddy.mobile.ui.hapticAlert
import com.botbuddy.mobile.ui.LaptopScreen
import com.botbuddy.mobile.ui.PairScreen
import com.botbuddy.mobile.ui.RemoteScreen
import com.botbuddy.mobile.ui.RoutinesScreen
import com.botbuddy.mobile.ui.SkillsScreen
import com.botbuddy.mobile.ui.StatusScreen
import com.botbuddy.mobile.ui.TasksScreen
import com.botbuddy.mobile.ui.VaultScreen
import com.botbuddy.mobile.ui.theme.BotBuddyTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Bot Buddy mobile: a thin remote client for the laptop host. Nothing runs here —
 * pairing, then chat / tasks / hub and the rest, all mirroring the laptop.
 * A foreground service keeps the live link (and notifications) alive in background.
 */
class MainActivity : ComponentActivity() {

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // Where a notification or app shortcut wants to go. Cold starts arrive through onCreate's
    // intent; while the app is alive they arrive through onNewIntent (singleTop launch mode —
    // any relaunch of the open app lands here). Each request carries a fresh id so that two
    // identical targets in a row are still two navigation events; the state is not saveable,
    // so a recreation (rotation, process restore) never replays a consumed jump.
    private val navSeq = java.util.concurrent.atomic.AtomicInteger()
    private val navRequest = mutableStateOf(0 to null as String?)

    override fun onCreate(savedInstanceState: Bundle?) {
        // R5-01: install the splash BEFORE super.onCreate — the system splash (Buddy on
        // navy, see Theme.App.Starting) hands over to AppTheme on this call, keeping the
        // cold start one continuous navy surface. Static by design; no exit animation.
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // F-14: the app has NO light theme — dark transparent system bars on every device,
        // instead of the default auto style that followed the SYSTEM theme and put a light
        // #DDDDDF navigation bar under the dark app on light-theme phones.
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        AppGraph.init(this)
        // NTF-06 (see maybeAskForNotifications): the prompt fires the moment the first
        // successful reply lands while the app is on screen. If it lands in the
        // background the StateFlow holds true and this STARTED collection re-fires on
        // the next foreground — never a dialog launched from the background.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppGraph.permissionPromptNeeded.collect { needed ->
                    if (needed) {
                        AppGraph.consumeNotificationPrompt()
                        maybeAskForNotifications()
                    }
                }
                // F-35: the battery-optimisation ask fires on ITS gate now — the first
                // completed run — not at pairing.
                AppGraph.batteryPromptNeeded.collect { needed ->
                    if (needed) {
                        AppGraph.consumeBatteryPrompt()
                        askForBatteryExemption()
                    }
                }
            }
        }
        // R2-06 (HW-8 phone side): ProcessLifecycleOwner fires for the whole process, so
        // both the activity UI and the background LiveService share one foreground flag.
        // onResume/onPause (not onStart/onStop) — a screen the owner can see and act on.
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : androidx.lifecycle.DefaultLifecycleObserver {
                override fun onResume(owner: androidx.lifecycle.LifecycleOwner) {
                    AppGraph.appInForeground.value = true
                }

                override fun onPause(owner: androidx.lifecycle.LifecycleOwner) {
                    AppGraph.appInForeground.value = false
                }
            },
        )

        val requested = navTarget(intent)
        // Consume it: a later recreation (rotation, process restore) must not replay the jump.
        intent?.action = null
        intent?.data = null
        intent?.removeExtra(NavTargets.EXTRA_TAB)
        intent?.removeExtra(NavTargets.EXTRA_SESSION)
        intent?.removeExtra(NavTargets.EXTRA_TASK)
        intent?.removeExtra(NavTargets.EXTRA_ROUTINE)
        intent?.removeExtra(NavTargets.EXTRA_APPROVAL)
        intent?.removeExtra(NavTargets.EXTRA_VAULT_REQUEST)
        intent?.removeExtra(NavTargets.EXTRA_BOT)
        // "New chat" from a shortcut outranks reopening the last conversation.
        if (requested == NavTargets.ACTION_NEW_CHAT) AppGraph.store.lastSessionId = ""
        navRequest.value = navSeq.incrementAndGet() to requested
        setContent {
            BotBuddyTheme {
                var paired by remember { mutableStateOf(AppGraph.store.isPaired) }
                if (!paired) {
                    PairScreen(store = AppGraph.store, api = AppGraph.api, onPaired = { paired = true })
                } else {
                    androidx.compose.runtime.LaunchedEffect(Unit) { onPaired() }
                    MainTabs(
                        navRequest = navRequest,
                        onUnpair = {
                            stopService(Intent(this, LiveService::class.java))
                            AppGraph.store.clear()
                            paired = false
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        navRequest.value = navSeq.incrementAndGet() to navTarget(intent)
    }

    /**
     * A notification names a specific item first (conversation, decision, task, routine),
     * then a tab; a shortcut names an action; a botbuddy:// link (F-29) parses like the
     * notification it mirrors. The whole matrix lives in NavTargets so every entry point
     * parses identically.
     */
    private fun navTarget(intent: Intent?): String? {
        // F-29: the botbuddy://approval/<id> VIEW link — same target as its notification.
        // V-14 extends the matrix with botbuddy://vault and botbuddy://vault/<id>.
        NavTargets.parseDeepLink(intent?.dataString)?.let { return it }
        return NavTargets.parseNavTarget(
            action = intent?.action,
            session = intent?.getStringExtra(NavTargets.EXTRA_SESSION),
            tab = intent?.getStringExtra(NavTargets.EXTRA_TAB),
            task = intent?.getStringExtra(NavTargets.EXTRA_TASK),
            routine = intent?.getStringExtra(NavTargets.EXTRA_ROUTINE),
            approval = intent?.getStringExtra(NavTargets.EXTRA_APPROVAL),
            vaultRequest = intent?.getStringExtra(NavTargets.EXTRA_VAULT_REQUEST),
            bot = intent?.getStringExtra(NavTargets.EXTRA_BOT),
        )
    }

    /**
     * Start the link service and catch up on the notification prompt if a first success
     * was delivered while this activity was closed (NTF-06 — the gate was raised in a
     * process that is now gone). F-35: NO battery dialog at pairing — that ask moved to
     * the first-completed-run gate (see the STARTED collector in onCreate).
     */
    private fun onPaired() {
        ContextCompat.startForegroundService(this, Intent(this, LiveService::class.java))
        maybeAskForNotifications()
    }

    /** F-35: the system battery-exemption screen, launched from its own gate. */
    private fun askForBatteryExemption() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:$packageName")),
            )
        }
    }

    /**
     * NTF-06: the POST_NOTIFICATIONS prompt no longer runs at first launch — it waits
     * for the first run that completes successfully (the "after first value" rule).
     * The three paths that can reach it: the gate rises while the app is on screen
     * (STARTED collector in onCreate), while it is backgrounded (the same collector on
     * the next foreground), or after a process death (the persisted firstReplySeen
     * flag, re-checked here). The one-shot notif_prompted flag keeps a denied
     * permission from being re-asked on every open — same once-per-install contract
     * the old prompts_done flag had.
     */
    private fun maybeAskForNotifications() {
        val prefs = getSharedPreferences("botbuddy_flags", MODE_PRIVATE)
        if (prefs.getBoolean("notif_prompted", false)) return
        val due = AppGraph.permissionPromptNeeded.value || AppGraph.store.firstReplySeen
        if (!due) return
        prefs.edit().putBoolean("notif_prompted", true).apply()
        if (Build.VERSION.SDK_INT >= 33) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

/**
 * One bottom destination: a [Destinations] index, its always-visible label, and a real
 * vector icon (NAV-01/NAV-08/A11Y-03 — the letter placeholders are gone; the icon is
 * decorative for TalkBack, which reads the label).
 */
private data class BottomDest(val tab: Int, val label: String, val icon: Int)

private val NAV = listOf(
    BottomDest(Destinations.BOTS, "Bots", R.drawable.ic_nav_bots),
    BottomDest(Destinations.CHAT, "Chat", R.drawable.ic_nav_chat),
    BottomDest(Destinations.TASKS, "Tasks", R.drawable.ic_nav_tasks),
    BottomDest(Destinations.HUB, "Hub", R.drawable.ic_nav_hub),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MainTabs(navRequest: MutableState<Pair<Int, String?>>, onUnpair: () -> Unit) {
    // Saveable: a rotation or process restore lands back where the owner was.
    // D-MB-2: land on the front-page Bot Inventory tab on launch.
    var tab by rememberSaveable { androidx.compose.runtime.mutableIntStateOf(Destinations.BOTS) }
    var settingsBotId by rememberSaveable { mutableStateOf("") }
    var toast by remember { mutableStateOf("") }
    // R0-03: the id a deep link wants emphasized in Tasks/Routines (not a detail view).
    var focusId by remember { mutableStateOf<String?>(null) }
    val conn by AppGraph.live.conn.collectAsState()
    // F-13: a cold start and every link drop get a 4 s connecting grace — no offline
    // banner and a neutral mascot while the reconnect loop has a fair chance (its first
    // attempt lands within ~1.5 s); past the grace the honest offline state returns, and
    // the raw address stays where it belongs (Hub ▸ Laptop ▸ Connection details).
    var connecting by remember { mutableStateOf(true) }
    androidx.compose.runtime.LaunchedEffect(conn) {
        if (conn.live) {
            connecting = false
        } else {
            connecting = true
            kotlinx.coroutines.delay(CONNECTING_GRACE_MS)
            connecting = false
        }
    }
    // What the screens present: during the grace the link is not yet "down" — mascots and
    // run cards stay neutral instead of flashing the dash-eyed offline face on every launch.
    val uiConn = if (connecting) conn.copy(live = true) else conn
    val pending by AppGraph.approvals.pending.collectAsState()
    // V-14: pending vault captures join the Needs-you pill on every screen (merged count
    // below); the pill's tap opens the decision sheet, falling back to the Vault screen's
    // requests list (where each row opens its capture sheet) when only vault requests pend.
    val vaultPending by AppGraph.vaultRequests.pending.collectAsState()
    val pendingCount = needsYouCount(pending.size, vaultPending.size)
    // R2-05 (STAT-02): the laptop-wide autonomy pause, banner on every tab.
    val autonomyPaused by AppGraph.chat.autonomyPaused.collectAsState()
    // NAV-06 badge source: how many activity entries the laptop has reported.
    val activityItems by AppGraph.activity.items.collectAsState()
    val allBots by AppGraph.bots.bots.collectAsState()

    // The pause flag only reaches the phone as an SSE change; re-read GET /autonomy each
    // time the link comes up so the banner is right from the first connect, not just
    // after the next change. The pending-approval list gets the same treatment — the
    // Needs-you pill must be correct from the first connect (sprint-7 ISSUE-2).
    androidx.compose.runtime.LaunchedEffect(conn.live) {
        if (conn.live) {
            AppGraph.refreshAutonomy()
            AppGraph.refreshApprovals()
            // V-14: the same first-connect reconcile for pending vault captures.
            AppGraph.refreshVaultRequests()
            // MB-2: populate the enriched multi-bot inventory as soon as the link is live.
            AppGraph.refreshBots()
        }
    }

    // Back never exits the app (NAV-02): from a Hub sub-screen it returns to the Hub; from
    // a bottom tab the event is consumed and nothing happens. F-26: the predictive handler
    // plays the system's back animation on API 34+ (manifest enableOnBackInvokedCallback)
    // and commits the in-app navigation on gesture completion; a cancelled gesture sends
    // nothing (the flow throws CancellationException and the tab stays).
    PredictiveBackHandler { flow ->
        flow.collect { }
        tab = Destinations.backTarget(tab)
    }

    // The decision sheet the shell owns (sprint 8): every screen's Needs-you pill opens
    // THIS sheet — "opens the decision sheet in two taps from anywhere". Chat keeps its
    // own in-chat sheet behind its session-bar pill (sprint 7 behaviour, unchanged).
    var decisionsOpen by remember { mutableStateOf(false) }
    var alwaysTarget by remember { mutableStateOf<ApprovalUi?>(null) }
    var decidingShell by remember { mutableStateOf(false) }
    // V-14: every screen's pill opens the decision sheet — unless only vault requests
    // pend, in which case the Vault screen's requests list is the surface (each row
    // opens its capture sheet there).
    fun openNeedsYou() {
        if (pending.isEmpty() && vaultPending.isNotEmpty()) tab = Destinations.VAULT
        else decisionsOpen = true
    }
    // The sheet's cards show relative expiry ("in 24m") — same 30 s tick the chat sheet uses.
    var shellNowMs by remember { androidx.compose.runtime.mutableLongStateOf(System.currentTimeMillis()) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            shellNowMs = System.currentTimeMillis()
        }
    }
    val scope = rememberCoroutineScope()

    /** Open a bot's latest conversation (or a fresh chat when it has none yet) in Chat. */
    fun openBotLatestChat(botId: String, knownLastSessionId: String? = null) {
        AppGraph.selectBot(botId)
        AppGraph.chat.resetPermissionForChat()
        val targetSession = knownLastSessionId?.ifBlank { null }
            ?: AppGraph.bots.botById(botId)?.lastChat?.sessionId?.ifBlank { null }
        if (targetSession != null) {
            AppGraph.chat.selectSession(targetSession)
            AppGraph.chat.messages.value = emptyList()
            tab = Destinations.CHAT
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        AppGraph.chat.loadSessions(AppGraph.api.request("/sessions?botId=$botId"))
                        AppGraph.chat.loadMessages(targetSession, AppGraph.api.request("/messages?sessionId=$targetSession"))
                    }
                }
            }
        } else {
            AppGraph.chat.newChat()
            tab = Destinations.CHAT
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val sessionsBody = AppGraph.api.request("/sessions?botId=$botId")
                        AppGraph.chat.loadSessions(sessionsBody)
                        val latest = AppGraph.chat.sessions.value.firstOrNull()?.id
                        if (!latest.isNullOrBlank()) {
                            AppGraph.chat.loadMessages(latest, AppGraph.api.request("/messages?sessionId=$latest"))
                        }
                    }
                }
            }
        }
    }

    /** Switch to a bot and open a brand-new blank conversation for it in Chat. */
    fun startNewChatForBot(botId: String) {
        AppGraph.selectBot(botId)
        AppGraph.chat.newChat()
        tab = Destinations.CHAT
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    AppGraph.chat.loadSessions(AppGraph.api.request("/sessions?botId=$botId"))
                }
            }
        }
    }

    /** The one decide path behind the shell's sheet — same policy as the Approvals screen. */
    fun decideFromShell(id: String, decision: String, scopeValue: String) {
        if (decidingShell) return
        decidingShell = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    AppGraph.api.request(
                        "/approvals/$id/decide",
                        "POST",
                        org.json.JSONObject().put("decision", decision).put("scope", scopeValue),
                    )
                }
                AppGraph.approvals.onDecidedLocally(id, decision)
                toast = if (decision == "allow") "Allowed ($scopeValue)" else "Denied"
            } catch (throwable: Exception) {
                toast = throwable.message ?: "decision failed"
            } finally {
                decidingShell = false
            }
        }
    }

    LaunchedEffect(navRequest.value) {
        val (_, target) = navRequest.value
        if (target.isNullOrEmpty()) return@LaunchedEffect
        focusId = null
        tab = when {
            target == NavTargets.ACTION_NEW_CHAT -> {
                AppGraph.chat.newChat()
                Destinations.CHAT
            }
            target.startsWith(NavTargets.SESSION_PREFIX) -> {
                val id = target.removePrefix(NavTargets.SESSION_PREFIX)
                // Claim the session before the chat screen composes, so its own "reopen last chat"
                // restore does not race this one; then load the transcript from the laptop.
                AppGraph.chat.resetPermissionForChat()
                AppGraph.chat.selectSession(id)
                AppGraph.chat.messages.value = emptyList()
                runCatching {
                    withContext(Dispatchers.IO) {
                        val body = AppGraph.api.request("/messages?sessionId=$id")
                        AppGraph.chat.loadMessages(id, body)
                    }
                }
                Destinations.CHAT
            }
            target.startsWith(NavTargets.TASK_PREFIX) -> {
                focusId = target.removePrefix(NavTargets.TASK_PREFIX)
                Destinations.TASKS
            }
            target.startsWith(NavTargets.ROUTINE_PREFIX) -> {
                focusId = target.removePrefix(NavTargets.ROUTINE_PREFIX)
                Destinations.ROUTINES
            }
            // V-09: botbuddy://vault opens the manager; vault/<id> lands focused on that
            // item (Round B turns the same link into the capture card's focus).
            target.startsWith(NavTargets.VAULT_PREFIX) -> {
                focusId = target.removePrefix(NavTargets.VAULT_PREFIX)
                Destinations.VAULT
            }
            // MB-2: botbuddy://bot/<id> opens that bot's latest conversation in Chat.
            target.startsWith(NavTargets.BOT_PREFIX) -> {
                val botId = target.removePrefix(NavTargets.BOT_PREFIX)
                openBotLatestChat(botId)
                Destinations.CHAT
            }
            // F-29: an approval notification/deep link opens THAT card's decision sheet —
            // the pending list first (one refresh so a cold start is right); a card that
            // is gone (decided/expired) lands on the Approvals screen instead.
            target.startsWith(NavTargets.APPROVAL_PREFIX) -> {
                val id = target.removePrefix(NavTargets.APPROVAL_PREFIX)
                focusId = id
                runCatching {
                    withContext(Dispatchers.IO) {
                        AppGraph.approvals.load(AppGraph.api.request("/approvals"))
                    }
                }
                if (AppGraph.approvals.pending.value.any { it.id == id }) {
                    decisionsOpen = true
                    tab // the sheet opens over wherever the owner is
                } else {
                    Destinations.APPROVALS
                }
            }
            // Bare tab names ("approvals", "activity", …) resolve through the pure map —
            // the deep-link strings keep working across the IA change (R3-01).
            else -> Destinations.resolveTarget(target)
        }
        // Not cleared: the request's id makes every future delivery a distinct key, so the
        // next intent — even the same target twice — always re-triggers this effect.
    }

    androidx.compose.runtime.LaunchedEffect(toast) {
        if (toast.isNotEmpty()) {
            kotlinx.coroutines.delay(3500)
            toast = ""
        }
    }

    // The keyboard must not cover the composer: the shell shrinks to the room above it and the
    // bottom bar steps aside while typing. Without this, Android 15's enforced edge-to-edge lets
    // the IME draw over the attach/model row and the navigation.
    val imeVisible = WindowInsets.isImeVisible
    // F-30: the running pill's source — unfinished runs across ALL sessions (empty-keyed
    // orphans excluded), and the jump every pill shares. Provided once for the shell.
    val runStates by AppGraph.runs.states.collectAsState()
    val runningCount = remember(runStates) {
        runStates.values.count { !it.status.isFinished && it.sessionId.isNotEmpty() }
    }
    androidx.compose.runtime.CompositionLocalProvider(
        com.botbuddy.mobile.ui.LocalRunningRuns provides (runningCount to { tab = Destinations.TASKS }),
    ) {
    Scaffold(
        modifier = Modifier.imePadding(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = if (imeVisible) WindowInsets.statusBars else ScaffoldDefaults.contentWindowInsets,
        bottomBar = {
            if (!imeVisible) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    NAV.forEach { dest ->
                        // A Hub sub-screen keeps Hub lit; a Bot sub-screen keeps Bots lit.
                        NavigationBarItem(
                            selected = tab == dest.tab ||
                                (dest.tab == Destinations.HUB && Destinations.isHubSubScreen(tab)) ||
                                (dest.tab == Destinations.BOTS && Destinations.isBotSubScreen(tab)),
                            onClick = { tab = dest.tab },
                            icon = {
                                Icon(
                                    painter = painterResource(dest.icon),
                                    contentDescription = null, // the label carries the meaning
                                    modifier = Modifier.size(24.dp),
                                )
                            },
                            label = { Text(dest.label, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        androidx.compose.foundation.layout.Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            // STAT-01: offline is visible on every tab and sub-screen — the shell owns the
            // state, so no screen can forget it. It persists until the link is live again;
            // there is no fake dismiss (reconnection is automatic, the Hub's Laptop section
            // has the controls).
            if (!conn.live && !connecting) OfflineBanner(onRetry = { AppGraph.live.reconnectNow() })
            // R2-05 (STAT-02, plan §3.3): autonomy paused is a red banner on every screen,
            // with the one action that fixes it.
            if (autonomyPaused) AutonomyBanner(onResume = { AppGraph.setAutonomyPaused(false) })
            androidx.compose.foundation.layout.Box(modifier = Modifier.fillMaxSize()) {
                // Each tab renders inside the state holder: rememberSaveable state (scroll
                // positions, picker selections) survives switching, and the current tab's state
                // lands in the activity's saved-instance-state for process-death restore.
                val stateHolder = rememberSaveableStateHolder()
                stateHolder.SaveableStateProvider(tab) {
                    when (tab) {
                        Destinations.BOTS -> BotInventoryScreen(
                            api = AppGraph.api,
                            botsStore = AppGraph.bots,
                            linkLive = uiConn.live,
                            pendingCount = pendingCount,
                            onOpenDecisions = ::openNeedsYou,
                            onOpenBotChat = { bot -> openBotLatestChat(bot.id, bot.lastChat?.sessionId) },
                            onNewChatForBot = { bot -> startNewChatForBot(bot.id) },
                            onOpenBotSettings = { bot ->
                                settingsBotId = bot.id
                                tab = Destinations.BOT_SETTINGS
                            },
                            onNewBot = { tab = Destinations.BOT_WIZARD },
                        )
                        Destinations.BOT_WIZARD -> BotWizardScreen(
                            api = AppGraph.api,
                            botsStore = AppGraph.bots,
                            linkLive = uiConn.live,
                            pendingCount = pendingCount,
                            onOpenDecisions = ::openNeedsYou,
                            onBack = { tab = Destinations.BOTS },
                            onCreated = { created -> startNewChatForBot(created.id) },
                            onToast = { toast = it },
                        )
                        Destinations.BOT_SETTINGS -> BotSettingsScreen(
                            botId = settingsBotId,
                            api = AppGraph.api,
                            botsStore = AppGraph.bots,
                            linkLive = uiConn.live,
                            pendingCount = pendingCount,
                            onOpenDecisions = ::openNeedsYou,
                            onBack = { tab = Destinations.BOTS },
                            onOpenSkills = { tab = Destinations.SKILLS_PLUGINS },
                            onDeleted = { deletedId ->
                                if (AppGraph.store.activeBotId == deletedId) {
                                    val primaryId = AppGraph.bots.primaryBot()?.id.orEmpty()
                                    if (primaryId.isNotEmpty()) AppGraph.selectBot(primaryId)
                                    AppGraph.chat.newChat()
                                }
                                tab = Destinations.BOTS
                            },
                            onToast = { toast = it },
                            lastModelRef = AppGraph.chat.modelRef.value,
                        )
                        Destinations.CHAT -> ChatScreen(
                            api = AppGraph.api,
                            chat = AppGraph.chat,
                            runs = AppGraph.runs,
                            store = AppGraph.store,
                            conn = uiConn,
                            approvals = AppGraph.approvals,
                            vaultRequests = AppGraph.vaultRequests,
                            onToast = { toast = it },
                            // The alert mascot's line opens Approvals (plan §4.1) — a Hub
                            // sub-screen since the IA change, still one tap from chat.
                            onOpenApprovals = { tab = Destinations.APPROVALS },
                            botsStore = AppGraph.bots,
                            onReconcileSession = { AppGraph.reconcileSession(it) },
                            onOpenBots = { tab = Destinations.BOTS },
                            onOpenBotSettings = { id ->
                                settingsBotId = id
                                tab = Destinations.BOT_SETTINGS
                            },
                        )
                        Destinations.TASKS -> TasksScreen(
                            api = AppGraph.api,
                            tasksStore = AppGraph.tasks,
                            onToast = { toast = it },
                            focusId = focusId,
                            linkLive = uiConn.live,
                            pendingCount = pendingCount,
                            onOpenDecisions = ::openNeedsYou,
                            // TASK-03: Take control navigates here — the round trip's far side.
                            onOpenRemote = { tab = Destinations.REMOTE },
                            botsStore = AppGraph.bots,
                        )
                        Destinations.HUB -> HubScreen(
                            api = AppGraph.api,
                            linkLive = uiConn.live,
                            pending = pending,
                            activityCount = activityItems.size,
                            onOpenDecisions = ::openNeedsYou,
                            onOpen = { tab = it },
                            vaultPendingCount = vaultPending.size,
                        )
                        Destinations.APPROVALS -> ApprovalsScreen(
                            api = AppGraph.api,
                            approvals = AppGraph.approvals,
                            activity = AppGraph.activity,
                            onToast = { toast = it },
                            linkLive = uiConn.live,
                            onOpenDecisions = ::openNeedsYou,
                            onBack = { tab = Destinations.HUB },
                            vaultPendingCount = vaultPending.size,
                            botsStore = AppGraph.bots,
                        )
                        Destinations.ACTIVITY -> ActivityScreen(
                            store = AppGraph.store,
                            api = AppGraph.api,
                            activity = AppGraph.activity,
                            linkLive = uiConn.live,
                            pendingCount = pendingCount,
                            onOpenDecisions = ::openNeedsYou,
                            onBack = { tab = Destinations.HUB },
                            botsStore = AppGraph.bots,
                        )
                        Destinations.LAPTOP -> LaptopScreen(
                            store = AppGraph.store,
                            api = AppGraph.api,
                            conn = uiConn,
                            approvals = AppGraph.approvals,
                            linkLive = uiConn.live,
                            pending = pending,
                            onOpenDecisions = ::openNeedsYou,
                            onUnpair = onUnpair,
                            onBack = { tab = Destinations.HUB },
                            vaultPendingCount = vaultPending.size,
                        )
                        Destinations.SETTINGS -> HubSettingsScreen(
                            api = AppGraph.api,
                            linkLive = uiConn.live,
                            pendingCount = pendingCount,
                            onOpenDecisions = ::openNeedsYou,
                            onBack = { tab = Destinations.HUB },
                            // SP-02: the Tool-permissions row opens Skills & plugins.
                            onOpenSkills = { tab = Destinations.SKILLS_PLUGINS },
                            // AP-4: the Approval-rules row opens the rules manager.
                            onOpenRules = { tab = Destinations.APPROVAL_RULES },
                        )
                        Destinations.ROUTINES -> RoutinesScreen(
                            api = AppGraph.api,
                            onToast = { toast = it },
                            focusId = focusId,
                            linkLive = uiConn.live,
                            pendingCount = pendingCount,
                            onOpenDecisions = ::openNeedsYou,
                            onBack = { tab = Destinations.HUB },
                            // F-34: routine.started/paused/finished mutate the store's list live.
                            routinesStore = AppGraph.routines,
                            botsStore = AppGraph.bots,
                        )
                        Destinations.CODING -> CodingScreen(
                            api = AppGraph.api,
                            chat = AppGraph.chat,
                            onToast = { toast = it },
                            // R3-05: after start the run card lives in Tasks — the screen
                            // links there with the run's task id focused.
                            onOpenTasks = { taskId ->
                                focusId = taskId
                                tab = Destinations.TASKS
                            },
                            linkLive = uiConn.live,
                            pendingCount = pendingCount,
                            onOpenDecisions = ::openNeedsYou,
                            onBack = { tab = Destinations.HUB },
                            botsStore = AppGraph.bots,
                        )
                        Destinations.REMOTE -> RemoteScreen(
                            api = AppGraph.api,
                            tasks = AppGraph.tasks,
                            onToast = { toast = it },
                            linkLive = uiConn.live,
                            pendingCount = pendingCount,
                            onOpenDecisions = ::openNeedsYou,
                            onBack = { tab = Destinations.HUB },
                        )
                        Destinations.ABOUT -> AboutScreen(
                            store = AppGraph.store,
                            api = AppGraph.api,
                            linkLive = uiConn.live,
                            pendingCount = pendingCount,
                            onOpenDecisions = ::openNeedsYou,
                            onBack = { tab = Destinations.HUB },
                        )
                        Destinations.VAULT -> VaultScreen(
                            api = AppGraph.api,
                            vault = AppGraph.vault,
                            onToast = { toast = it },
                            focusId = focusId,
                            linkLive = uiConn.live,
                            pendingCount = pendingCount,
                            onOpenDecisions = ::openNeedsYou,
                            onBack = { tab = Destinations.HUB },
                            vaultRequests = AppGraph.vaultRequests,
                        )
                        Destinations.SKILLS_PLUGINS -> SkillsScreen(
                            api = AppGraph.api,
                            skills = AppGraph.skills,
                            onToast = { toast = it },
                            linkLive = uiConn.live,
                            pendingCount = pendingCount,
                            onOpenDecisions = ::openNeedsYou,
                            onBack = { tab = Destinations.HUB },
                        )
                        Destinations.APPROVAL_RULES -> ApprovalRulesScreen(
                            api = AppGraph.api,
                            botsStore = AppGraph.bots,
                            onToast = { toast = it },
                            linkLive = uiConn.live,
                            pendingCount = pendingCount,
                            onOpenDecisions = ::openNeedsYou,
                            onBack = { tab = Destinations.HUB },
                        )
                    }
                }
                if (toast.isNotEmpty()) {
                    androidx.compose.material3.Card(
                        colors = androidx.compose.material3.CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        ),
                        modifier = Modifier
                            .align(androidx.compose.ui.Alignment.BottomCenter)
                            .padding(20.dp),
                    ) {
                        Text(toast, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
    }

    // F-28: a decision APPEARED while the owner is in the app (pending 0 → n) — the wrist
    // tap replaces the suppressed heads-up notification. Fires only on the 0→n edge.
    val view = androidx.compose.ui.platform.LocalView.current
    var lastPendingCount by remember { mutableStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(pending.size) {
        if (pending.size > 0 && lastPendingCount == 0) view.hapticAlert()
        lastPendingCount = pending.size
    }

    // The shell's decision sheet: every pending card with full actions (identical cards,
    // identical policy, identical haptics — the buttons own those). "Always allow" keeps
    // its hold-to-confirm dialog (APPR-04 / D-06) even from here.
    if (decisionsOpen) {
        DecisionSheet(
            pending = pending,
            enabled = !decidingShell,
            nowMs = shellNowMs,
            onAllow = { decideFromShell(it.id, "allow", "once") },
            onDeny = { decideFromShell(it.id, "deny", "once") },
            onAlways = { alwaysTarget = it },
            onDismiss = { decisionsOpen = false },
            api = AppGraph.api,
            bots = allBots,
        )
    }
    alwaysTarget?.let { approval ->
        AlwaysAllowDialogV2(
            approval = approval,
            onHoldConfirmed = {
                alwaysTarget = null
                decideFromShell(approval.id, "allow", "always")
            },
            onDismiss = { alwaysTarget = null },
        )
    }
}

/**
 * STAT-01 / F-13: the shell-level offline banner — slim, muted surface, Warn dot. It
 * shows only after the connecting grace has passed (the banner no longer flashes on
 * every cold start) and says what is wrong in words: "Can't reach your laptop". The raw
 * connection detail (a socket address) belongs in Hub ▸ Laptop ▸ Connection details, not
 * in a top-of-screen banner. Retry forces a reconnect now instead of waiting out the
 * backoff. TalkBack reads it as "Offline" plus the message and the button.
 */
@Composable
private fun OfflineBanner(onRetry: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .semantics { contentDescription = "Offline" }
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.tertiary),
        )
        Text(
            "Can't reach your laptop — Buddy may still be working there",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        androidx.compose.material3.TextButton(onClick = onRetry) {
            Text("Retry")
        }
    }
}

/**
 * R2-05 (STAT-02): the laptop paused autonomy — triggers stop and writes refuse there.
 * Red, shell-owned like the offline banner (visible on every tab), with Resume posting
 * `/autonomy/pause {paused:false}` (the route the desktop tray uses). Not dismissible:
 * the pause itself does not go away by hiding it.
 */
@Composable
private fun AutonomyBanner(onResume: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.error)
            .semantics { contentDescription = "Autonomy is paused on the laptop" }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Autonomy is paused on the laptop",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onError,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        androidx.compose.material3.TextButton(onClick = onResume) {
            Text("Resume", color = MaterialTheme.colorScheme.onError)
        }
    }
}

/** F-13: how long the shell waits after launch or a link drop before calling it offline. */
private const val CONNECTING_GRACE_MS = 4_000L
