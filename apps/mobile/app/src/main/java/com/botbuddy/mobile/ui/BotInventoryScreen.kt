package com.botbuddy.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.BotSummaryUi
import com.botbuddy.mobile.data.BotsStore
import com.botbuddy.mobile.data.Mood
import com.botbuddy.mobile.data.botStatusLabel
import com.botbuddy.mobile.data.filterAndSortBots
import com.botbuddy.mobile.data.formatLastChatMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Front-page Bot Inventory home screen (docs/MULTI_BOT_PLAN.md §7, D-MB-2/D-MB-3/D-MB-13):
 * Bot Buddy pinned first as a featured hero card, followed by a searchable, activity-ordered
 * stack of specialist bots with custom PhotoCraft mascots, live status / Needs-you badges,
 * last-chat metadata (title + message count + relative time or "No chats yet"), and quick
 * `+ New chat` & settings actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BotInventoryScreen(
    api: ApiClient,
    botsStore: BotsStore,
    linkLive: Boolean,
    pendingCount: Int,
    onOpenDecisions: () -> Unit,
    onOpenBotChat: (BotSummaryUi) -> Unit,
    onNewChatForBot: (BotSummaryUi) -> Unit,
    onOpenBotSettings: (BotSummaryUi) -> Unit,
    onNewBot: () -> Unit,
) {
    val allBots by botsStore.bots.collectAsState()
    val loading by botsStore.loading.collectAsState()
    val loadError by botsStore.loadError.collectAsState()
    val loaded by botsStore.loaded.collectAsState()

    var query by rememberSaveable { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val scope = rememberCoroutineScope()

    suspend fun refresh() = withContext(Dispatchers.IO) {
        runCatching { botsStore.refresh(api) }
    }

    LaunchedEffect(linkLive) {
        if (linkLive || !loaded) refresh()
    }
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(30_000)
            nowMs = System.currentTimeMillis()
        }
    }

    val primaryBot = remember(allBots) { allBots.firstOrNull { it.isPrimary } }
    val specialists = remember(allBots, query) {
        filterAndSortBots(allBots.filterNot { it.isPrimary }, query)
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        ShellTopBar(
            title = "Bots",
            linkLive = linkLive,
            pendingCount = pendingCount,
            onOpenDecisions = onOpenDecisions,
            trailing = {
                Spacer(Modifier.width(4.dp))
                TextButton(
                    onClick = onNewBot,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("New bot", maxLines = 1, softWrap = false)
                }
            },
        )

        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search specialist bots…") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))

        if (loadError != null && allBots.isEmpty()) {
            Text(
                "Couldn't load bots — $loadError",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { scope.launch { refresh() } }) { Text("Retry") }
        } else if (loading && !loaded) {
            Text(
                "Loading your bots…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        PullToRefreshBox(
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
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (primaryBot != null) {
                    item(key = "hero-${primaryBot.id}") {
                        PrimaryHeroBotCard(
                            bot = primaryBot,
                            linkLive = linkLive,
                            nowMs = nowMs,
                            onOpen = { onOpenBotChat(primaryBot) },
                            onNewChat = { onNewChatForBot(primaryBot) },
                            onSettings = { onOpenBotSettings(primaryBot) },
                        )
                    }
                }

                item(key = "specialists-header") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    ) {
                        Text(
                            if (allBots.count { !it.isPrimary } == 0) {
                                "Specialist bots"
                            } else {
                                "Specialists (${specialists.size})"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).semantics { heading() },
                        )
                        if (query.isNotBlank()) {
                            TextButton(
                                onClick = { query = "" },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("Clear") }
                        }
                    }
                }

                if (specialists.isEmpty()) {
                    item(key = "specialists-empty") {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    if (query.isNotBlank()) {
                                        "No specialist bots match “${query.trim()}”."
                                    } else {
                                        "No specialist bots yet"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    if (query.isNotBlank()) {
                                        "Try another search term or create a new specialist bot."
                                    } else {
                                        "Create dedicated assistants with their own personality, folder, model, and custom ArtCraft mascot."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(10.dp))
                                Button(
                                    onClick = onNewBot,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text("+ New bot")
                                }
                            }
                        }
                    }
                } else {
                    items(specialists, key = { it.id }) { bot ->
                        SpecialistBotCard(
                            bot = bot,
                            api = api,
                            nowMs = nowMs,
                            onOpen = { onOpenBotChat(bot) },
                            onNewChat = { onNewChatForBot(bot) },
                            onSettings = { onOpenBotSettings(bot) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PrimaryHeroBotCard(
    bot: BotSummaryUi,
    linkLive: Boolean,
    nowMs: Long,
    onOpen: () -> Unit,
    onNewChat: () -> Unit,
    onSettings: () -> Unit,
) {
    val mood = when {
        !linkLive -> Mood.OFFLINE
        bot.status == "needs_you" || bot.pendingCount > 0 -> Mood.ALERT
        bot.status == "working" -> Mood.LISTENING
        else -> Mood.IDLE
    }
    val statusText = botStatusLabel(bot.status, bot.pendingCount)
    val lastChatLine = remember(bot.lastChat, nowMs) { formatLastChatMeta(bot.lastChat, nowMs) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .semantics { contentDescription = "Open ${bot.name}, your all-purpose teammate" },
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BuddyMascot(
                    mood = mood,
                    size = 64.dp,
                    animated = linkLive,
                )
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            bot.name,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            "Primary",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        bot.tagline.ifBlank { "Your all-purpose teammate" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (statusText.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        BotLiveStatusPill(status = bot.status, label = statusText)
                    }
                }
                IconButton(
                    onClick = onSettings,
                    modifier = Modifier
                        .size(48.dp)
                        .semantics { contentDescription = "${bot.name} settings" },
                ) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                lastChatLine,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onOpen,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(if (bot.lastChat != null) "Continue chat" else "Open chat")
                }
                OutlinedButton(
                    onClick = onNewChat,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("+ New chat")
                }
            }
        }
    }
}

@Composable
private fun SpecialistBotCard(
    bot: BotSummaryUi,
    api: ApiClient,
    nowMs: Long,
    onOpen: () -> Unit,
    onNewChat: () -> Unit,
    onSettings: () -> Unit,
) {
    val statusText = botStatusLabel(bot.status, bot.pendingCount)
    val lastChatLine = remember(bot.lastChat, nowMs) { formatLastChatMeta(bot.lastChat, nowMs) }
    val borderColor = when {
        bot.status == "needs_you" || bot.pendingCount > 0 -> MaterialTheme.colorScheme.tertiary
        bot.status == "working" -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, borderColor),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .semantics { contentDescription = "Open ${bot.name}. $lastChatLine" },
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BotAvatar(
                    api = api,
                    bot = bot,
                    size = 48.dp,
                    mood = when {
                        bot.status == "needs_you" || bot.pendingCount > 0 -> Mood.ALERT
                        bot.status == "working" -> Mood.LISTENING
                        else -> Mood.IDLE
                    },
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            bot.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (statusText.isNotEmpty()) {
                            BotLiveStatusPill(status = bot.status, label = statusText)
                        }
                    }
                    if (bot.tagline.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            bot.tagline,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(
                    onClick = onSettings,
                    modifier = Modifier
                        .size(48.dp)
                        .semantics { contentDescription = "${bot.name} settings" },
                ) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    lastChatLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                TextButton(
                    onClick = onNewChat,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("+ New chat", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun BotLiveStatusPill(status: String, label: String) {
    val bg = when (status) {
        "needs_you" -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.22f)
        "working" -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val fg = when (status) {
        "needs_you" -> MaterialTheme.colorScheme.tertiary
        "working" -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        color = fg,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}
