package com.botbuddy.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.botbuddy.mobile.data.ActivityEntry
import com.botbuddy.mobile.data.ActivityGroup
import com.botbuddy.mobile.data.ActivityStatus
import com.botbuddy.mobile.data.ActivityStore
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.BotSummaryUi
import com.botbuddy.mobile.data.BotsStore
import com.botbuddy.mobile.data.ConnectionStore
import com.botbuddy.mobile.data.activityRelativeTime
import com.botbuddy.mobile.data.formatToolDuration
import com.botbuddy.mobile.data.groupActivityByRun
import com.botbuddy.mobile.ui.theme.success
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Activity log v2 (R3-03, TASK-01/05/07): the feed the laptop persists, read as a record
 * of what Buddy did — rows grouped by run, each one a humanised sentence (the same
 * vocabulary as the run card), ✓/⟳/✗ status and relative time, screenshots inline, and
 * the raw JSON one "details" tap away instead of being the default (TASK-05).
 */

/** What Buddy is doing: tool calls, results, approvals, tasks, screenshots — all laptop-side. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ActivityScreen(
    store: ConnectionStore,
    api: ApiClient,
    activity: ActivityStore,
    linkLive: Boolean = true,
    pendingCount: Int = 0,
    onOpenDecisions: () -> Unit = {},
    onBack: () -> Unit = {},
    botsStore: BotsStore? = null,
) {
    val items by activity.items.collectAsState()
    val fallbackBots = remember { kotlinx.coroutines.flow.MutableStateFlow<List<BotSummaryUi>>(emptyList()) }
    val bots by (botsStore?.bots ?: fallbackBots).collectAsState()
    var botFilter by rememberSaveable { mutableStateOf("") }
    // taskIds: "details" toggles per entry — a set so several can be open at once.
    var expandedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var nowMs by remember { androidx.compose.runtime.mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            nowMs = System.currentTimeMillis()
        }
    }

    // F-11: the load failure is a state (never a blank screen), the link's return
    // re-fetches without leaving the screen, and a pull reloads.
    var loadError by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    suspend fun refresh() = kotlinx.coroutines.withContext(Dispatchers.IO) {
        try {
            activity.load(api.request("/activity?limit=120"))
            loadError = null
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (throwable: Exception) {
            loadError = throwable.message ?: "couldn't reach the laptop"
        }
    }

    LaunchedEffect(Unit) { refresh() }
    LaunchedEffect(linkLive) { if (linkLive) refresh() }

    // Grouping is pure (JVM-tested): run cards newest-first, standalone rows merged in.
    val filteredItems = remember(items, botFilter) {
        if (botFilter.isBlank()) items else items.filter { it.botId == botFilter }
    }
    val groups = remember(filteredItems) { groupActivityByRun(filteredItems) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        // Shared shell header (sprint 8) — Activity is a Hub sub-screen now, still full-screen.
        ShellTopBar(title = "Activity", linkLive = linkLive, pendingCount = pendingCount, onOpenDecisions = onOpenDecisions, onBack = onBack)
        Text(
            "What your bots did on the laptop",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (bots.size > 1) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .horizontalScroll(rememberScrollState()),
            ) {
                FilterChip(
                    selected = botFilter.isBlank(),
                    onClick = { botFilter = "" },
                    label = { Text("All", style = MaterialTheme.typography.labelSmall) },
                )
                for (bot in bots) {
                    FilterChip(
                        selected = botFilter == bot.id,
                        onClick = { botFilter = bot.id },
                        label = { Text(bot.name, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        when {
            loadError != null -> {
                Text(
                    "Couldn't load the activity feed — $loadError",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(6.dp))
                androidx.compose.material3.OutlinedButton(onClick = { scope.launch { refresh() } }) { Text("Retry") }
            }
            items.isEmpty() -> Text(
                "Nothing done yet — Buddy's work will land here as it happens.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> Unit
        }
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    refresh()
                    refreshing = false
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
                items(groups, key = { it.key }) { group ->
                    ActivityGroupCard(
                        group = group,
                        api = api,
                        bots = bots,
                        nowMs = nowMs,
                        expandedKeys = expandedKeys,
                        onToggle = { key ->
                            expandedKeys = if (key in expandedKeys) expandedKeys - key else expandedKeys + key
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ActivityGroupCard(
    group: ActivityGroup,
    api: ApiClient,
    bots: List<BotSummaryUi>,
    nowMs: Long,
    expandedKeys: Set<String>,
    onToggle: (String) -> Unit,
) {
    val firstBotItem = group.entries.firstOrNull { it.item.botName.isNotBlank() || it.item.botId.isNotBlank() }?.item
    val groupBot = firstBotItem?.let { item -> bots.firstOrNull { it.id == item.botId } }
    val groupBotName = firstBotItem?.botName?.ifBlank { groupBot?.name.orEmpty() }.orEmpty()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (group.isRun || groupBotName.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (group.isRun) {
                        Text(
                            group.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    if (groupBotName.isNotBlank()) {
                        BotBadge(
                            botName = groupBotName,
                            api = api,
                            bot = groupBot,
                            botId = firstBotItem?.botId.orEmpty(),
                            avatarUpdatedAt = firstBotItem?.botAvatarUpdatedAt.orEmpty(),
                        )
                    }
                }
            }
            for (entry in group.entries) {
                ActivityRow(entry, api, nowMs, expanded = entryKey(entry) in expandedKeys, onTap = { onToggle(entryKey(entry)) })
            }
        }
    }
}

/** A stable per-entry details key: the row's own stamp + kind distinguishes siblings. */
private fun entryKey(entry: ActivityEntry): String = "${entry.item.ts}|${entry.item.kind}|${entry.item.title}"

@Composable
private fun ActivityRow(entry: ActivityEntry, api: ApiClient, nowMs: Long, expanded: Boolean, onTap: () -> Unit) {
    val statusColor = when (entry.status) {
        ActivityStatus.FAILED -> MaterialTheme.colorScheme.error
        ActivityStatus.RUNNING -> MaterialTheme.colorScheme.tertiary
        ActivityStatus.OK -> MaterialTheme.colorScheme.success
    }
    val statusGlyph = when (entry.status) {
        ActivityStatus.FAILED -> "✗"
        ActivityStatus.RUNNING -> "⟳"
        ActivityStatus.OK -> "✓"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onTap)
            .padding(vertical = 2.dp)
            .semantics {
                contentDescription = "${entry.phrase}. ${activityRelativeTime(entry.item.ts, nowMs)}"
                // F-38: the expand/collapse state is announced, not only visible.
                stateDescription = if (expanded) "expanded" else "collapsed"
            },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                statusGlyph,
                style = MaterialTheme.typography.bodyMedium,
                color = statusColor,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                entry.phrase,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // Duration on a closed call, else the relative stamp — never both, no overlap.
            Text(
                if (entry.durationMs > 0L) formatToolDuration(entry.durationMs)
                else activityRelativeTime(entry.item.ts, nowMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (entry.item.file.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            ScreenshotImage(entry.item.file, api)
        } else if (expanded && entry.rawJson.isNotBlank()) {
            // TASK-05: raw JSON is one tap away, not the default.
            Spacer(Modifier.height(4.dp))
            Text(
                entry.rawJson,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(8.dp),
            )
        }
    }
}

@Composable
private fun ScreenshotImage(file: String, api: ApiClient) {
    val context = LocalContext.current
    // Authenticated loader: screenshots are laptop files behind the device token.
    val loader = remember(api) {
        coil.ImageLoader.Builder(context).okHttpClient(api.imageClient).build()
    }
    // F-37: a tap opens the screenshot FULL SCREEN (same viewer pattern the run card's
    // thumbnail uses — authenticated, tap or Back closes).
    var fullscreen by remember(file) { mutableStateOf(false) }
    AsyncImage(
        model = ImageRequest.Builder(context)
            .data(api.screenshotUrl(file))
            .crossfade(true)
            .build(),
        imageLoader = loader,
        contentDescription = "Screenshot — tap to view full screen",
        contentScale = ContentScale.FillWidth,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { fullscreen = true },
    )
    if (fullscreen) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { fullscreen = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(api.screenshotUrl(file))
                    .crossfade(true)
                    .build(),
                imageLoader = loader,
                contentDescription = "Screenshot, full screen",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { fullscreen = false },
            )
        }
    }
}
