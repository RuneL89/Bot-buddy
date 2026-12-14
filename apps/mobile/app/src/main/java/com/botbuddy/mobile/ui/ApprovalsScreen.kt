package com.botbuddy.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ActivityStore
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.ApprovalUi
import com.botbuddy.mobile.data.ApprovalsStore
import com.botbuddy.mobile.data.BotSummaryUi
import com.botbuddy.mobile.data.BotsStore
import com.botbuddy.mobile.data.needsYouCount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Approvals tab (sprint 7 card v2, plan §4.4): pending cards first (decision card v2 —
 * class in words, key facts, raw arguments, the 80-second paused wording), the decided
 * trail below (APPR-06), identical policy to the desktop. Every surface (tab, in-chat
 * card, decision sheet) shares ui/ApprovalCard.kt so a decision looks the same everywhere.
 */
@Composable
fun ApprovalsScreen(
    api: ApiClient,
    approvals: ApprovalsStore,
    activity: ActivityStore,
    onToast: (String) -> Unit,
    linkLive: Boolean = true,
    onOpenDecisions: () -> Unit = {},
    onBack: () -> Unit = {},
    // V-14: pending vault captures join this top bar's Needs-you pill too (the card list
    // below stays approvals-only — captures open from the Vault screen's requests list).
    vaultPendingCount: Int = 0,
    botsStore: BotsStore? = null,
) {
    val pending by approvals.pending.collectAsState()
    val history by approvals.history.collectAsState()
    val fallbackBots = remember { kotlinx.coroutines.flow.MutableStateFlow<List<BotSummaryUi>>(emptyList()) }
    val bots by (botsStore?.bots ?: fallbackBots).collectAsState()
    // F-10: the load's honesty — the empty text may only show after a successful load,
    // a failed one shows its error with Retry (never "Nothing is waiting on you." blind).
    val loadError by approvals.loadError.collectAsState()
    val loaded by approvals.loaded.collectAsState()
    var retryTrigger by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    // One decision in flight at a time: a double tap must not post twice.
    var deciding by remember { mutableStateOf(false) }
    // APPR-04 / gate D-06: "Always allow" is a two-stage gesture — the card's button only
    // opens this confirmation; the rule itself is created by a 600 ms hold inside it.
    var alwaysTarget by remember { mutableStateOf<ApprovalUi?>(null) }
    // Expiry is relative ("in 24m"), so it has to tick.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            nowMs = System.currentTimeMillis()
        }
    }

    // F-10: load on entry and on Retry; F-11: and again whenever the link state changes,
    // so the list refills without leaving the screen after the laptop comes back.
    LaunchedEffect(retryTrigger, linkLive) {
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching { approvals.load(api.request("/approvals")) }
                .onFailure { approvals.onLoadFailed(it.message ?: "couldn't reach the laptop") }
        }
    }

    /** The single decide path shared by this tab's cards. */
    fun decide(id: String, decision: String, scopeValue: String) {
        if (deciding) return
        deciding = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    api.request(
                        "/approvals/$id/decide",
                        "POST",
                        org.json.JSONObject().put("decision", decision).put("scope", scopeValue),
                    )
                }
                approvals.onDecidedLocally(id, decision)
                onToast(if (decision == "allow") "Allowed ($scopeValue)" else "Denied")
            } catch (throwable: Exception) {
                onToast(throwable.message ?: "decision failed")
            } finally {
                deciding = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        // Shared shell header (sprint 8): the pill's count is the pending list this screen
        // already shows — a tap opens the same decision sheet every other screen uses.
        ShellTopBar(title = "Approvals", linkLive = linkLive, pendingCount = needsYouCount(pending.size, vaultPendingCount), onOpenDecisions = onOpenDecisions, onBack = onBack)
        // F-10: honest states — the error with Retry on a failed load, "loading" before
        // the first success, and only THEN the empty line.
        when {
            loadError != null -> {
                Text(
                    "Couldn't load approvals — $loadError",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = { retryTrigger++ }) { Text("Retry") }
            }
            !loaded -> Text(
                "Loading approvals…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> Text(
                if (pending.isEmpty()) "Nothing is waiting on you." else "${pending.size} waiting on you",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(12.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
            items(pending, key = { it.id }) { approval ->
                val resolvedBot = bots.firstOrNull { it.id == approval.botId }
                ApprovalCardV2(
                    approval = approval,
                    enabled = !deciding,
                    nowMs = nowMs,
                    // The card's own actions row plays the approve/deny haptics before these.
                    onAllow = { decide(approval.id, "allow", "once") },
                    // A plain tap never decides — it explains what "Always" means first.
                    onAlways = { alwaysTarget = approval },
                    onDeny = { decide(approval.id, "deny", "once") },
                    api = api,
                    bot = resolvedBot,
                )
            }
            // APPR-06: past decisions listed below the pending ones (plan §4.4), newest
            // first, collapsed to one trail line each.
            if (history.isNotEmpty()) {
                item(key = "history-header") {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Past decisions",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                items(history, key = { it.id }) { decision ->
                    DecisionTrailRow(decision)
                }
            }
        }
    }

    alwaysTarget?.let { approval ->
        AlwaysAllowDialogV2(
            approval = approval,
            onHoldConfirmed = {
                alwaysTarget = null // dismiss, then decide exactly as the old path did
                decide(approval.id, "allow", "always")
            },
            onDismiss = { alwaysTarget = null },
        )
    }
}
