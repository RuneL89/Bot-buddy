package com.botbuddy.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.Destinations
import com.botbuddy.mobile.R
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.ApprovalUi
import com.botbuddy.mobile.data.ApprovalsStore
import com.botbuddy.mobile.data.ConnState
import com.botbuddy.mobile.data.ConnectionStore
import com.botbuddy.mobile.data.LaptopStatus
import com.botbuddy.mobile.data.approvalModeLabel
import com.botbuddy.mobile.data.defaultModelLabel
import com.botbuddy.mobile.data.formatUptime
import com.botbuddy.mobile.data.isHighStakes
import com.botbuddy.mobile.data.laptopStatusRows
import com.botbuddy.mobile.data.needsYouCount
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.data.parseIsoMs
import com.botbuddy.mobile.data.parseLaptopStatus
import com.botbuddy.mobile.data.parseRoutineSpec
import com.botbuddy.mobile.data.parseRules
import com.botbuddy.mobile.data.routineNextRunFromCron
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** F-30: "in 2 h 4 m" for a same-day run, "tomorrow 08:00", or "Mon 09:00" beyond. */
private fun routineNextLabel(atMs: Long, nowMs: Long): String {
    val zone = ZoneId.systemDefault()
    val at = Instant.ofEpochMilli(atMs).atZone(zone)
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val time = DateTimeFormatter.ofPattern("HH:mm").format(at)
    return when (at.toLocalDate()) {
        today -> {
            val minutes = ((atMs - nowMs) / 60_000L).coerceAtLeast(1L)
            if (minutes < 60) "in ${minutes}m" else "today $time"
        }
        today.plusDays(1) -> "tomorrow $time"
        else -> "${DateTimeFormatter.ofPattern("EEE").format(at)} $time"
    }
}

/**
 * The Hub (sprint 8, R3-06 / plan §4.9): the screen where everything that is not chat or
 * tasks lives. Rows are icon + label + value/chevron; Approvals and Activity carry their
 * counts as badges (NAV-06), the Laptop row leads to real laptop state (HW-1, STAT-03),
 * Settings shows read-only views of desktop-managed values (HW-4, HOST-04, STAT-04), and
 * About identifies both ends of the link. The old More menu is gone — its entries all
 * moved here.
 */
@Composable
fun HubScreen(
    linkLive: Boolean,
    pending: List<ApprovalUi>,
    activityCount: Int,
    onOpenDecisions: () -> Unit,
    onOpen: (Int) -> Unit,
    api: ApiClient? = null,
    // V-14: pending vault captures join the top bar's Needs-you pill (the Approvals ROW
    // badge below stays approvals-only — it opens the approvals surface).
    vaultPendingCount: Int = 0,
) {
    // F-30: the Remote row and the Routines row carry LIVE values — remote on/off from
    // /system, the next scheduled run recomputed from now — instead of fixed subtitles.
    var remoteEnabled by remember { mutableStateOf<Boolean?>(null) }
    var nextRoutineText by remember { mutableStateOf("") }
    LaunchedEffect(linkLive, api) {
        if (api == null || !linkLive) return@LaunchedEffect
        while (true) {
            runCatching {
                val system = withContext(Dispatchers.IO) { JSONObject(api.request("/system")) }
                remoteEnabled = system.optBoolean("remoteControlEnabled", true)
            }
            runCatching {
                val array = withContext(Dispatchers.IO) { JSONArray(api.request("/routines")) }
                val now = System.currentTimeMillis()
                val soonest = (0 until array.length())
                    .mapNotNull { index ->
                        val row = array.optJSONObject(index) ?: return@mapNotNull null
                        if (!row.optBoolean("enabled")) return@mapNotNull null
                        val spec = parseRoutineSpec(row)
                        val cron = spec.optText("cron")
                        routineNextRunFromCron(cron, now, ZoneId.systemDefault())
                            .takeIf { it > 0 }
                            ?: parseIsoMs(spec.optText("nextRunAt")).takeIf { it > now }
                    }
                    .minOrNull()
                nextRoutineText = soonest?.let { routineNextLabel(it, now) } ?: ""
            }
            kotlinx.coroutines.delay(15_000)
        }
    }
    // F-03: bar and content are parent+child in one Column (weight(1f)) — as siblings in a
    // Box the full-size scroll column drew OVER the top bar, so the title and the pill
    // were unreachable on the very screen that lists everything else.
    Column(modifier = Modifier.fillMaxSize()) {
        ShellTopBar(title = "Hub", linkLive = linkLive, pendingCount = needsYouCount(pending.size, vaultPendingCount), onOpenDecisions = onOpenDecisions)
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // The two decision/record surfaces first — they are the ones with something to say.
            HubRow(
                icon = R.drawable.ic_row_approvals,
                label = "Approvals",
                value = if (pending.isEmpty()) "Nothing waiting on you" else "Waiting on you",
                badgeCount = pending.size,
                badgeLoud = pending.any { isHighStakes(it.actionClass) },
                onClick = { onOpen(Destinations.APPROVALS) },
            )
            HubRow(
                icon = R.drawable.ic_row_activity,
                label = "Activity",
                value = "Live from the laptop",
                badgeCount = activityCount,
                onClick = { onOpen(Destinations.ACTIVITY) },
            )
            HubRow(
                icon = R.drawable.ic_row_laptop,
                label = "Laptop",
                value = "Battery, lock, autonomy, connection",
                onClick = { onOpen(Destinations.LAPTOP) },
            )
            HubRow(
                icon = R.drawable.ic_row_remote,
                label = "Remote",
                value = when (remoteEnabled) {
                    true -> "On — see and control the laptop's screen"
                    false -> "Off on the laptop"
                    null -> "See and control the laptop's screen"
                },
                onClick = { onOpen(Destinations.REMOTE) },
            )
            HubRow(
                icon = R.drawable.ic_row_vault,
                label = "Vault",
                value = "Logins, cards, addresses, notes — masked until you reveal",
                onClick = { onOpen(Destinations.VAULT) },
            )
            HubRow(
                icon = R.drawable.ic_row_routines,
                label = "Routines",
                value = if (nextRoutineText.isBlank()) "Briefings · triage · run now" else "Next run $nextRoutineText",
                onClick = { onOpen(Destinations.ROUTINES) },
            )
            HubRow(
                icon = R.drawable.ic_row_coding,
                label = "Coding",
                value = "Start full-auto runs on the laptop",
                onClick = { onOpen(Destinations.CODING) },
            )
            // Skills & plugins (docs/SKILLS_PHONE_PLAN.md §4.1): between Coding and Settings.
            HubRow(
                icon = R.drawable.ic_row_skills,
                label = "Skills & plugins",
                value = "What Buddy can use — browse; toggle tools per bot",
                onClick = { onOpen(Destinations.SKILLS_PLUGINS) },
            )
            // Approval rules (docs/APPROVAL_POLICY_PLAN.md §6, AP-4): standing allow /
            // ask-first rules, listed and managed here (full desktop parity).
            HubRow(
                icon = R.drawable.ic_row_rules,
                label = "Approval rules",
                value = "Standing allow / ask-first rules — add or remove",
                onClick = { onOpen(Destinations.APPROVAL_RULES) },
            )
            HubRow(
                icon = R.drawable.ic_row_settings,
                label = "Settings",
                value = "Read-only views — managed on the desktop",
                onClick = { onOpen(Destinations.SETTINGS) },
            )
            HubRow(
                icon = R.drawable.ic_row_about,
                label = "About",
                value = "Versions and this phone",
                onClick = { onOpen(Destinations.ABOUT) },
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * One Hub row (plan §4.9): icon, label and a muted value line, a count badge where the
 * surface has something pending, and a chevron. The whole row is the tap target (48 dp+
 * effective height via padding).
 */
@Composable
private fun HubRow(
    icon: Int,
    label: String,
    value: String,
    badgeCount: Int = 0,
    badgeLoud: Boolean = false,
    onClick: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null, // the label says it; NAV-08/A11Y-03 keep icons decorative
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleSmall)
                Text(
                    value,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (badgeCount > 0) {
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (badgeLoud) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        badgeCount.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.surface,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                painter = painterResource(R.drawable.ic_chevron),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * Hub ▸ Laptop (STAT-03): the HW-1 `/system` state — power, session lock, autonomy, the
 * remote gate and how many runs are live — polled while the screen shows, above the
 * StatusScreen as the connection-details section (sprint-8 decision: Status stays, Unpair
 * stays there, About carries only versions).
 */
@Composable
fun LaptopScreen(
    store: ConnectionStore,
    api: ApiClient,
    conn: ConnState,
    approvals: ApprovalsStore,
    linkLive: Boolean,
    pending: List<ApprovalUi>,
    onOpenDecisions: () -> Unit,
    onUnpair: () -> Unit,
    onBack: () -> Unit = {},
    // V-14: pending vault captures join the top bar's Needs-you pill here too.
    vaultPendingCount: Int = 0,
) {
    // F-03: bar and content stacked in one Column — the bar is drawn first, above the
    // scroll, instead of under a full-size sibling.
    Column(modifier = Modifier.fillMaxSize()) {
        ShellTopBar(
            title = "Laptop",
            linkLive = linkLive,
            pendingCount = needsYouCount(pending.size, vaultPendingCount),
            onOpenDecisions = onOpenDecisions,
            onBack = onBack,
        )
        var status by remember { mutableStateOf<LaptopStatus?>(null) }
        var error by remember { mutableStateOf("") }
        var retryTrigger by remember { mutableIntStateOf(0) }

        // Poll while visible; the host caches its expensive probe for 30 s, so a 15 s poll is
        // one cheap store read most of the time. The link-live key also re-fetches on reconnect.
        LaunchedEffect(linkLive, retryTrigger) {
            while (true) {
                try {
                    val body = withContext(Dispatchers.IO) { api.request("/system") }
                    status = parseLaptopStatus(body)
                    error = ""
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (throwable: Exception) {
                    error = throwable.message ?: "laptop unreachable"
                }
                delay(15_000)
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                status?.let { parsed ->
                    laptopStatusRows(parsed).forEach { row ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(row.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(110.dp))
                            Text(
                                row.value,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                } ?: Text(
                    if (error.isEmpty()) "Reading the laptop's state…" else "Couldn't read the laptop's state",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (error.isNotEmpty()) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = { retryTrigger++ }) { Text("Retry") }
                }
            }
        }
            Spacer(Modifier.height(14.dp))
            StatusScreen(store = store, api = api, conn = conn, approvals = approvals, onUnpair = onUnpair)
        }
    }
}

/**
 * Hub ▸ Settings (HOST-04 closes as read-visibility, STAT-04): the laptop's standing
 * approval configuration. Approval mode, the default model and per-tool overrides stay
 * read-only here (managed on the desktop); standing allow/ask rules are readable here and
 * fully managed in Hub ▸ Approval rules (AP-4).
 */
@Composable
fun HubSettingsScreen(
    api: ApiClient,
    linkLive: Boolean,
    pendingCount: Int,
    onOpenDecisions: () -> Unit,
    onBack: () -> Unit = {},
    // SP-02 (docs/SKILLS_PHONE_PLAN.md §4.1): the stale "tools are desktop-managed" claim
    // ends here — the Tool-permissions row now points at Skills & plugins and opens it.
    onOpenSkills: () -> Unit = {},
    // AP-4 (docs/APPROVAL_POLICY_PLAN.md §6): the standing-rule count opens the new
    // Approval rules screen, where rules are listed, added and removed on the phone.
    onOpenRules: () -> Unit = {},
) {
    // F-03: bar first, content below it in the same Column (weight(1f)) — not siblings
    // where the scroll draws over the bar.
    Column(modifier = Modifier.fillMaxSize()) {
        ShellTopBar(
            title = "Settings",
            linkLive = linkLive,
            pendingCount = pendingCount,
            onOpenDecisions = onOpenDecisions,
            onBack = onBack,
        )
        var approvalMode by remember { mutableStateOf<String?>(null) }
        var defaultModel by remember { mutableStateOf<String?>(null) }
        var permissionCount by remember { mutableStateOf<Int?>(null) }
        var rulesCount by remember { mutableStateOf<Int?>(null) }
        var error by remember { mutableStateOf("") }
        var retryTrigger by remember { mutableIntStateOf(0) }

        LaunchedEffect(linkLive, retryTrigger) {
            while (true) {
                try {
                    val mode = withContext(Dispatchers.IO) { JSONObject(api.request("/settings/approvalMode")).optText("value") }
                    approvalMode = mode.ifEmpty { "auto_review" } // the desktop's default, shown before first save
                    val models = withContext(Dispatchers.IO) { JSONObject(api.request("/models")) }
                    defaultModel = if (models.isNull("globalDefault")) null else models.optString("globalDefault").ifEmpty { null }
                    val perms = withContext(Dispatchers.IO) { JSONObject(api.request("/tool-permissions")) }
                    permissionCount = perms.length()
                    // AP-4: the standing-rules count replaces the old read-only "N rules"
                    // hint; the row now opens Hub ▸ Approval rules where they live.
                    rulesCount = withContext(Dispatchers.IO) { parseRules(api.request("/rules")).size }
                    error = ""
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (throwable: Exception) {
                    error = throwable.message ?: "laptop unreachable"
                }
                delay(30_000)
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingsRow(
                label = "Approval mode",
                value = approvalMode?.let { approvalModeLabel(it) } ?: "…",
                caption = "Auto Review asks before anything risky. Payments and deletes always ask. Managed on the desktop.",
            )
            SettingsRow(
                label = "Default model",
                value = defaultModel?.let { defaultModelLabel(it) } ?: defaultModelLabel(null),
                caption = "Used for new chats. Managed on the desktop.",
            )
            SettingsRow(
                label = "Approval rules",
                value = rulesCount?.let { "$it standing rule${if (it == 1) "" else "s"}" } ?: "…",
                caption = "Allow or ask-first rules — tap to add or remove them.",
                onClick = onOpenRules,
            )
            SettingsRow(
                label = "Tool permissions",
                value = permissionCount?.let { "$it rule${if (it == 1) "" else "s"}" } ?: "…",
                caption = "Per-tool permission overrides stay on the desktop. Per-bot tool toggles live in Skills & plugins.",
                onClick = onOpenSkills,
            )
            if (error.isNotEmpty()) {
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = { retryTrigger++ }) { Text("Retry") }
            }
        }
    }
}

@Composable
private fun SettingsRow(label: String, value: String, caption: String, onClick: (() -> Unit)? = null) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // SP-02: the Tool-permissions row is the one clickable row — it opens
                // Skills & plugins, where per-bot tool toggles actually live.
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(14.dp),
        ) {
            // A11Y-02: each managed setting reads as its own heading + value + caption.
            Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            Text(value, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(4.dp))
            Text(
                caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Hub ▸ About: which app is running here, which host is running there, and the device
 * row this phone occupies on the laptop (the pairing identity). Versions only — Unpair
 * lives in Laptop ▸ Connection details (sprint-8 decision), update checks stay there too.
 */
@Composable
fun AboutScreen(
    store: ConnectionStore,
    api: ApiClient,
    linkLive: Boolean,
    pendingCount: Int,
    onOpenDecisions: () -> Unit,
    onBack: () -> Unit = {},
) {
    // F-03: bar first, content below it in the same Column (weight(1f)).
    Column(modifier = Modifier.fillMaxSize()) {
        ShellTopBar(
            title = "About",
            linkLive = linkLive,
            pendingCount = pendingCount,
            onOpenDecisions = onOpenDecisions,
            onBack = onBack,
        )
        val context = LocalContext.current
        val appVersion = remember {
            runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrDefault("?")
        }
        var hostStatus by remember { mutableStateOf<LaptopStatus?>(null) }

        LaunchedEffect(linkLive) {
            if (!linkLive) return@LaunchedEffect
            runCatching {
                withContext(Dispatchers.IO) { parseLaptopStatus(api.request("/system")) }
            }.getOrNull()?.let { hostStatus = it }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("This phone", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                    AboutLine("App version", "v$appVersion")
                    AboutLine("Device name", store.deviceName.ifBlank { "phone" })
                    AboutLine("Device id", store.deviceId.ifBlank { "—" })
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("The laptop", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                    AboutLine("Bot Buddy host", hostStatus?.let { "v${it.hostVersion}" } ?: "…")
                    AboutLine("Running for", hostStatus?.let { formatUptime(it.uptimeSeconds) } ?: "…")
                    AboutLine("Computer name", hostStatus?.deviceName?.ifBlank { null } ?: "…")
                }
            }
        }
    }
}

@Composable
private fun AboutLine(label: String, value: String) {
    Row {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(120.dp),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
