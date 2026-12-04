package com.botbuddy.mobile

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.botbuddy.mobile.data.AppGraph
import com.botbuddy.mobile.ui.ActivityScreen
import com.botbuddy.mobile.ui.ApprovalsScreen
import com.botbuddy.mobile.ui.ChatScreen
import com.botbuddy.mobile.ui.CodingScreen
import com.botbuddy.mobile.ui.MoreScreen
import com.botbuddy.mobile.ui.PairScreen
import com.botbuddy.mobile.ui.RemoteScreen
import com.botbuddy.mobile.ui.RoutinesScreen
import com.botbuddy.mobile.ui.StatusScreen
import com.botbuddy.mobile.ui.TasksScreen
import com.botbuddy.mobile.ui.theme.BotBuddyTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Bot Buddy mobile: a thin remote client for the laptop host. Nothing runs here —
 * pairing, then chat / approvals / activity and the rest, all mirroring the laptop.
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
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppGraph.init(this)

        val requested = navTarget(intent)
        // Consume it: a later recreation (rotation, process restore) must not replay the jump.
        intent?.action = null
        intent?.removeExtra(LiveService.EXTRA_TAB)
        intent?.removeExtra(LiveService.EXTRA_SESSION)
        // "New chat" from a shortcut outranks reopening the last conversation.
        if (requested == LiveService.ACTION_NEW_CHAT) AppGraph.store.lastSessionId = ""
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

    /** A notification names a conversation first, then a tab; a shortcut names an action. */
    private fun navTarget(intent: Intent?): String? = when {
        intent?.action == LiveService.ACTION_NEW_CHAT -> LiveService.ACTION_NEW_CHAT
        else -> intent?.getStringExtra(LiveService.EXTRA_SESSION)
            ?.takeIf { it.isNotEmpty() && it != "null" }
            ?.let { SESSION_PREFIX + it }
            ?: intent?.getStringExtra(LiveService.EXTRA_TAB)?.takeIf { it.isNotEmpty() }
    }

    /** Start the link service, ask for notifications once, offer battery exemption once. */
    private fun onPaired() {
        ContextCompat.startForegroundService(this, Intent(this, LiveService::class.java))
        val prefs = getSharedPreferences("botbuddy_flags", MODE_PRIVATE)
        if (!prefs.getBoolean("prompts_done", false)) {
            if (Build.VERSION.SDK_INT >= 33) {
                notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            prefs.edit().putBoolean("prompts_done", true).apply()
        }
        if (!prefs.getBoolean("battery_asked", false)) {
            prefs.edit().putBoolean("battery_asked", true).apply()
            runCatching {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                        .setData(Uri.parse("package:$packageName")),
                )
            }
        }
    }
}

// Destination indexes: 0-3 bottom nav; 10+ secondary surfaces behind "More".
private const val TAB_TASKS = 10
private const val TAB_ROUTINES = 11
private const val TAB_CODING = 12
private const val TAB_STATUS = 13
private const val TAB_REMOTE = 14

/** A pending navigation of the form "session:<id>" opens that conversation. */
private const val SESSION_PREFIX = "session:"

private val NAV = listOf("Chat", "Approvals", "Activity", "More")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MainTabs(navRequest: MutableState<Pair<Int, String?>>, onUnpair: () -> Unit) {
    // Saveable: a rotation or process restore lands back where the owner was.
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var toast by remember { mutableStateOf("") }
    val conn by AppGraph.live.conn.collectAsState()
    val pending by AppGraph.approvals.pending.collectAsState()

    // Back never exits the app (NAV-02): from a More sub-screen it returns to More; from a
    // bottom tab the event is consumed and nothing happens.
    BackHandler {
        if (tab >= 10) tab = 3
    }

    LaunchedEffect(navRequest.value) {
        val (_, target) = navRequest.value
        if (target.isNullOrEmpty()) return@LaunchedEffect
        tab = when {
            target == LiveService.ACTION_NEW_CHAT -> {
                AppGraph.chat.newChat()
                0
            }
            target.startsWith(SESSION_PREFIX) -> {
                val id = target.removePrefix(SESSION_PREFIX)
                // Claim the session before the chat screen composes, so its own "reopen last chat"
                // restore does not race this one; then load the transcript from the laptop.
                AppGraph.chat.selectSession(id)
                AppGraph.chat.messages.value = emptyList()
                runCatching {
                    withContext(Dispatchers.IO) {
                        val body = AppGraph.api.request("/messages?sessionId=$id")
                        AppGraph.chat.loadMessages(id, body)
                    }
                }
                0
            }
            target == LiveService.TAB_APPROVALS -> 1
            target == LiveService.TAB_ACTIVITY -> 2
            target == LiveService.TAB_TASKS -> TAB_TASKS
            else -> 0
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
    Scaffold(
        modifier = Modifier.imePadding(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = if (imeVisible) WindowInsets.statusBars else ScaffoldDefaults.contentWindowInsets,
        bottomBar = {
            if (!imeVisible) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    NAV.forEachIndexed { index, label ->
                        NavigationBarItem(
                            selected = tab == index || (index == 3 && tab >= 3),
                            onClick = { tab = index },
                            icon = {
                                Text(
                                    if (index == 1 && pending.isNotEmpty()) "●" else label.take(1),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (index == 1 && pending.isNotEmpty()) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            label = {
                                Text(
                                    if (index == 1 && pending.isNotEmpty()) "Approvals (${pending.size})" else label,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        androidx.compose.foundation.layout.Box(modifier = Modifier.padding(padding)) {
            // Each tab renders inside the state holder: rememberSaveable state (scroll
            // positions, picker selections) survives switching, and the current tab's state
            // lands in the activity's saved-instance-state for process-death restore.
            val stateHolder = rememberSaveableStateHolder()
            stateHolder.SaveableStateProvider(tab) {
                when (tab) {
                    0 -> ChatScreen(api = AppGraph.api, chat = AppGraph.chat, store = AppGraph.store, conn = conn, onToast = { toast = it })
                    1 -> ApprovalsScreen(api = AppGraph.api, approvals = AppGraph.approvals, activity = AppGraph.activity, onToast = { toast = it })
                    2 -> ActivityScreen(store = AppGraph.store, api = AppGraph.api, activity = AppGraph.activity)
                    TAB_TASKS -> TasksScreen(api = AppGraph.api, onToast = { toast = it })
                    TAB_ROUTINES -> RoutinesScreen(api = AppGraph.api, onToast = { toast = it })
                    TAB_CODING -> CodingScreen(api = AppGraph.api, onToast = { toast = it }, onStarted = { tab = 0 })
                    TAB_REMOTE -> RemoteScreen(api = AppGraph.api, onToast = { toast = it })
                    TAB_STATUS -> StatusScreen(
                        store = AppGraph.store,
                        api = AppGraph.api,
                        conn = conn,
                        approvals = AppGraph.approvals,
                        onUnpair = onUnpair,
                    )
                    else -> MoreScreen(onOpen = { tab = it })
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
