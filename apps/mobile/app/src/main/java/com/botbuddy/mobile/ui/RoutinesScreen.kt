package com.botbuddy.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.BotSummaryUi
import com.botbuddy.mobile.data.BotsStore
import com.botbuddy.mobile.data.filterRoutinesByBot
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.data.lastAssistantBriefing
import com.botbuddy.mobile.data.parseRoutineSpec
import com.botbuddy.mobile.data.routineRunLine
import com.botbuddy.mobile.data.routineScheduleText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Routines v2 (R3-04, AUTO-01/02/03): the preset list gains a real record and real
 * management — per-routine last-run line, a detail view with past runs and the last
 * briefing rendered as markdown, Run now, Edit (name + schedule via the host's HW-2
 * PATCH), and Delete (host cascade). TASK-06 honest states are kept from sprint 5.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun RoutinesScreen(
    api: ApiClient,
    onToast: (String) -> Unit,
    focusId: String? = null,
    linkLive: Boolean = true,
    pendingCount: Int = 0,
    onOpenDecisions: () -> Unit = {},
    onBack: () -> Unit = {},
    // F-34: the list lives in the store now, so routine.started/paused/finished land live.
    routinesStore: com.botbuddy.mobile.data.RoutinesStore? = null,
    botsStore: BotsStore? = null,
) {
    // F-34: the store's list when one is wired (SSE mutations visible without leaving);
    // the local fallback keeps the screen whole for any caller without the graph.
    val fallbackItems = remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<JSONObject>()) }
    val fallbackRunning = remember { kotlinx.coroutines.flow.MutableStateFlow(emptySet<String>()) }
    val fallbackBots = remember { kotlinx.coroutines.flow.MutableStateFlow<List<BotSummaryUi>>(emptyList()) }
    val storeItems by (routinesStore?.items ?: fallbackItems).collectAsState()
    val runningIds by (routinesStore?.runningIds ?: fallbackRunning).collectAsState()
    val bots by (botsStore?.bots ?: fallbackBots).collectAsState()
    var createBotId by rememberSaveable { mutableStateOf("") }
    var createOpen by remember { mutableStateOf(false) }
    val effectiveCreateBotId = createBotId.ifBlank { bots.firstOrNull { it.isPrimary }?.id.orEmpty() }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var retryTrigger by remember { mutableIntStateOf(0) }
    // F-11: pull-to-refresh on the list, and a re-fetch when the link returns.
    var refreshing by remember { mutableStateOf(false) }
    // Non-null = the detail view replaces the list.
    var selectedId by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val routines = storeItems
    // 2026-12-14: the Bot chips filter the list to the selected bot, not just the
    // default owner for new routines. Blank selection (bots not loaded yet) shows all.
    val selectedBotId = effectiveCreateBotId
    val selectedBotName = bots.firstOrNull { it.id == selectedBotId }?.name ?: "this bot"
    val visibleRoutines = remember(routines, selectedBotId) { filterRoutinesByBot(routines, selectedBotId) }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        loading = true
        try {
            val body = api.request("/routines")
            if (routinesStore != null) routinesStore.load(body) else Unit
            loadError = null
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (throwable: Exception) {
            loadError = throwable.message ?: "couldn't reach the laptop"
        } finally {
            loading = false
        }
    }

    // Fetch on entry; Retry bumps the key so the same effect re-runs the fetch; F-11:
    // the link's return re-fetches so a stale list never outlives the reconnect.
    LaunchedEffect(retryTrigger, linkLive) { refresh() }

    // R0-03: a routine notification deep link lands here — scroll to it and mark it.
    // If the linked routine belongs to another bot, switch the Bot chip to that bot first
    // so the filtered list actually contains it.
    LaunchedEffect(focusId, routines, visibleRoutines) {
        if (focusId == null || selectedId != null) return@LaunchedEffect
        val target = routines.firstOrNull { it.optText("id") == focusId } ?: return@LaunchedEffect
        val targetBot = target.optText("bot_id")
        if (targetBot.isNotBlank() && targetBot != selectedBotId) {
            createBotId = targetBot
            return@LaunchedEffect
        }
        val index = visibleRoutines.indexOfFirst { it.optText("id") == focusId }
        if (index >= 0) listState.animateScrollToItem(index)
    }

    fun call(method: String, path: String, body: JSONObject? = null, done: () -> Unit = {}) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { api.request(path, method, body) } }
                .onSuccess { onToast("Saved") }
                .onFailure { onToast(it.message ?: "failed") }
            done()
            refresh()
        }
    }

    val selected = routines.firstOrNull { it.optText("id") == selectedId }

    if (selected != null) {
        RoutineDetailView(
            routine = selected,
            bots = bots,
            api = api,
            onToast = onToast,
            onBack = { selectedId = null },
            onRunNow = { call("POST", "/routines/${selected.optText("id")}/run") },
            onToggleEnabled = { enabled ->
                call("PATCH", "/routines/${selected.optText("id")}", JSONObject().put("enabled", enabled))
            },
            onEdit = { name, cron, botId ->
                val body = JSONObject().put("name", name.trim())
                if (cron.isNotBlank()) body.put("cron", cron.trim())
                if (botId.isNotBlank()) body.put("botId", botId)
                call("PATCH", "/routines/${selected.optText("id")}", body)
            },
            onDelete = {
                val id = selected.optText("id")
                selectedId = null
                call("DELETE", "/routines/$id")
            },
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        // Shared shell header (sprint 8) — Routines is a Hub sub-screen now.
        ShellTopBar(title = "Routines", linkLive = linkLive, pendingCount = pendingCount, onOpenDecisions = onOpenDecisions, onBack = onBack)
        Text("Scheduled work that runs on the laptop", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when {
            loadError != null -> {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Couldn't load routines — $loadError",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = { retryTrigger++ }) { Text("Retry") }
            }
            loading && routines.isEmpty() -> Text(
                "Loading routines…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            routines.isEmpty() -> Unit // genuinely none; the list below stays empty
            else -> Unit
        }
        Spacer(Modifier.height(8.dp))
        if (bots.size > 1) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            ) {
                Text("Bot:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                for (bot in bots) {
                    FilterChip(
                        selected = effectiveCreateBotId == bot.id,
                        onClick = { createBotId = bot.id },
                        label = { Text(bot.name, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        ) {
            TextButton(onClick = {
                val body = JSONObject().put("preset", "morning_briefing")
                if (effectiveCreateBotId.isNotEmpty()) body.put("botId", effectiveCreateBotId)
                call("POST", "/routines", body)
            }) { Text("+ 08:00 briefing") }
            TextButton(onClick = {
                val body = JSONObject().put("preset", "inbox_triage")
                if (effectiveCreateBotId.isNotEmpty()) body.put("botId", effectiveCreateBotId)
                call("POST", "/routines", body)
            }) { Text("+ 08:00 triage") }
            TextButton(onClick = { createOpen = true }) { Text("+ New routine") }
        }
        Spacer(Modifier.height(8.dp))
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
            LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
                if (visibleRoutines.isEmpty() && routines.isNotEmpty()) {
                    item {
                        Text(
                            "No routines for $selectedBotName yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(visibleRoutines, key = { it.optText("id") }) { routine ->
                    val id = routine.optText("id")
                    val enabled = routine.optBoolean("enabled")
                    val focused = focusId != null && id == focusId
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = if (focused) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    routine.optText("name"),
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { selectedId = id }
                                        .padding(vertical = 4.dp),
                                )
                                Switch(checked = enabled, onCheckedChange = {
                                    call("PATCH", "/routines/$id", JSONObject().put("enabled", it))
                                }, modifier = Modifier.semantics {
                                    // A11Y-02: an unlabelled bare switch announces nothing but
                                    // "on/off" — name the routine it toggles.
                                    contentDescription = "Enable ${routine.optText("name").ifBlank { "routine" }}"
                                })
                            }
                            val routineBotId = routine.optText("bot_id")
                            val routineBot = bots.firstOrNull { it.id == routineBotId }
                            val routineBotName = routine.optText("botName").ifBlank { routineBot?.name.orEmpty() }
                            if (routineBotName.isNotBlank()) {
                                BotBadge(
                                    botName = routineBotName,
                                    api = api,
                                    bot = routineBot,
                                    botId = routineBotId,
                                    avatarUpdatedAt = routine.optText("botAvatarUpdatedAt"),
                                    modifier = Modifier.padding(bottom = 4.dp),
                                )
                            }
                            Text(
                                buildString {
                                    append(if (enabled) "enabled" else "paused")
                                    if (id in runningIds) append(" · running now")
                                    val schedule = routineScheduleText(routine)
                                    if (schedule.isNotBlank()) append(" · $schedule")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(modifier = Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { call("POST", "/routines/$id/run") }) { Text("Run now") }
                                OutlinedButton(onClick = { selectedId = id }) { Text("History & edit") }
                            }
                        }
                    }
                }
            }
        }
    }

    if (createOpen) {
        var newName by remember { mutableStateOf("") }
        var newCron by remember { mutableStateOf("0 9 * * *") }
        var newInstructions by remember { mutableStateOf("") }
        var pickedBotId by remember(effectiveCreateBotId) { mutableStateOf(effectiveCreateBotId) }
        var botMenuOpen by remember { mutableStateOf(false) }
        val pickedBotName = bots.firstOrNull { it.id == pickedBotId }?.name ?: "Bot Buddy"
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { createOpen = false },
            title = { Text("New routine") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newCron,
                        onValueChange = { newCron = it },
                        label = { Text("Schedule (cron)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newInstructions,
                        onValueChange = { newInstructions = it },
                        label = { Text("Instructions") },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (bots.isNotEmpty()) {
                        Box {
                            OutlinedButton(onClick = { botMenuOpen = true }) {
                                Text("Bot: $pickedBotName ⌄")
                            }
                            DropdownMenu(expanded = botMenuOpen, onDismissRequest = { botMenuOpen = false }) {
                                for (bot in bots) {
                                    DropdownMenuItem(
                                        text = { Text(bot.name) },
                                        onClick = {
                                            pickedBotId = bot.id
                                            botMenuOpen = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newName.trim().isNotEmpty() && newCron.trim().isNotEmpty() && newInstructions.trim().isNotEmpty(),
                    onClick = {
                        val body = JSONObject()
                            .put("name", newName.trim())
                            .put("cron", newCron.trim())
                            .put("instructions", newInstructions.trim())
                        if (pickedBotId.isNotEmpty()) body.put("botId", pickedBotId)
                        // Show the new routine in the filtered list: switch the Bot chip
                        // to the bot the dialog picked when it differs from the current one.
                        if (pickedBotId.isNotBlank()) createBotId = pickedBotId
                        createOpen = false
                        call("POST", "/routines", body)
                    },
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { createOpen = false }) { Text("Cancel") }
            },
        )
    }
}

/**
 * One routine's record: past runs (the host's routine_runs), the last briefing as
 * markdown, and the Edit/Delete management actions (AUTO-01/02/03).
 */
@Composable
private fun RoutineDetailView(
    routine: JSONObject,
    bots: List<BotSummaryUi>,
    api: ApiClient,
    onToast: (String) -> Unit,
    onBack: () -> Unit,
    onRunNow: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: (String, String, String) -> Unit,
    onDelete: () -> Unit,
) {
    var runs by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var briefing by remember { mutableStateOf("") }
    var historyLoading by remember { mutableStateOf(true) }
    var editOpen by remember { mutableStateOf(false) }
    var deleteOpen by remember { mutableStateOf(false) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val spec = parseRoutineSpec(routine)

    LaunchedEffect(routine.optText("id")) {
        // Opening this view surfaces the briefing and past runs — the "opened" signal the
        // laptop's 3-unopened-runs auto-pause counts on (AC-P6-11). Nothing ever called
        // POST /routines/:id/opened before, so the counter could only climb and every
        // routine paused itself after three runs. Best effort; the refresh is the truth.
        runCatching { withContext(Dispatchers.IO) { api.request("/routines/${routine.optText("id")}/opened", "POST") } }
        historyLoading = true
        withContext(Dispatchers.IO) {
            runCatching {
                val array = JSONArray(api.request("/routines/${routine.optText("id")}/runs"))
                val loaded = (0 until array.length()).map { array.getJSONObject(it) }
                runs = loaded
                briefing = fetchLatestBriefing(api, loaded)
            }
        }
        historyLoading = false
    }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            nowMs = System.currentTimeMillis()
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Routines") }
            Spacer(Modifier.weight(1f))
        }
        Text(routine.optText("name"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        val detailBotId = routine.optText("bot_id")
        val detailBot = bots.firstOrNull { it.id == detailBotId }
        val detailBotName = routine.optText("botName").ifBlank { detailBot?.name.orEmpty() }
        if (detailBotName.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            BotBadge(
                botName = detailBotName,
                api = api,
                bot = detailBot,
                botId = detailBotId,
                avatarUpdatedAt = routine.optText("botAvatarUpdatedAt"),
            )
        }
        Text(
            buildString {
                append(if (routine.optBoolean("enabled")) "enabled" else "paused")
                val schedule = routineScheduleText(routine)
                if (schedule.isNotBlank()) append(" · $schedule")
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onRunNow) { Text("Run now") }
            OutlinedButton(onClick = { editOpen = true }) { Text("Edit") }
            OutlinedButton(onClick = { deleteOpen = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            Switch(checked = routine.optBoolean("enabled"), onCheckedChange = onToggleEnabled)
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Last briefing",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(6.dp))
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(modifier = Modifier.padding(12.dp)) {
                when {
                    briefing.isNotBlank() -> MarkdownText(briefing, onToast = onToast)
                    historyLoading -> Text(
                        "Loading briefing…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> Text(
                        "No briefing yet — run the routine and it will appear here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Past runs",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(6.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
            items(runs, key = { it.optText("id") }) { run ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Text(
                        routineRunLine(run, nowMs),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
            if (!historyLoading && runs.isEmpty()) {
                item {
                    Text(
                        "No runs yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    // Edit (AUTO-03 / MB-2): name, schedule, and owning bot via PATCH /routines/:id.
    if (editOpen) {
        var editName by remember(routine.optText("id")) { mutableStateOf(routine.optText("name")) }
        var editCron by remember(routine.optText("id")) { mutableStateOf(spec.optText("cron")) }
        var editBotId by remember(routine.optText("id")) { mutableStateOf(routine.optText("bot_id")) }
        var editBotMenu by remember { mutableStateOf(false) }
        val hasSchedule = editCron.isNotBlank() || spec.optText("cron").isNotBlank()
        val editBotName = bots.firstOrNull { it.id == editBotId }?.name
            ?: routine.optText("botName").ifBlank { "Bot Buddy" }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editOpen = false },
            title = { Text("Edit routine") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editName,
                        onValueChange = { editName = it },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (hasSchedule) {
                        OutlinedTextField(
                            value = editCron,
                            onValueChange = { editCron = it },
                            label = { Text("Schedule (cron)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (bots.isNotEmpty()) {
                        Box {
                            OutlinedButton(onClick = { editBotMenu = true }) {
                                Text("Bot: $editBotName ⌄")
                            }
                            DropdownMenu(expanded = editBotMenu, onDismissRequest = { editBotMenu = false }) {
                                for (bot in bots) {
                                    DropdownMenuItem(
                                        text = { Text(bot.name) },
                                        onClick = {
                                            editBotId = bot.id
                                            editBotMenu = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = editName.trim().isNotEmpty(),
                    onClick = {
                        onEdit(editName, if (hasSchedule) editCron else "", editBotId)
                        editOpen = false
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editOpen = false }) { Text("Cancel") }
            },
        )
    }

    // Delete (AUTO-03): states the blast radius — schedule, trigger, history; the host
    // also expires the routine's pending waits.
    if (deleteOpen) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleteOpen = false },
            title = { Text("Delete routine?") },
            text = { Text("Removes the schedule, its trigger and its run history on the laptop — this cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete()
                    deleteOpen = false
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteOpen = false }) { Text("Cancel") }
            },
        )
    }
}

/**
 * The newest run's final assistant message: routine_runs carry the task id; the task's
 * timeline names its session; /messages then yields the briefing (AUTO-02). Best effort —
 * any gap reads as "no briefing yet", never an error dialog.
 */
private suspend fun fetchLatestBriefing(api: ApiClient, runs: List<JSONObject>): String {
    for (run in runs) {
        val taskId = run.optText("task_id")
        if (taskId.isBlank()) continue
        val timeline = runCatching { withContext(Dispatchers.IO) { JSONObject(api.request("/tasks/$taskId/timeline")) } }.getOrNull()
            ?: continue
        val session = timeline.optJSONArray("runs")?.optJSONObject(0)?.optText("session_id").orEmpty()
        if (session.isBlank()) continue
        val messages = runCatching { withContext(Dispatchers.IO) { api.request("/messages?sessionId=$session") } }.getOrNull()
            ?: continue
        return lastAssistantBriefing(messages)
    }
    return ""
}
