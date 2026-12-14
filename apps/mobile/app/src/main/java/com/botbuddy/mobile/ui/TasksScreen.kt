package com.botbuddy.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.BotSummaryUi
import com.botbuddy.mobile.data.BotsStore
import com.botbuddy.mobile.data.TaskKind
import com.botbuddy.mobile.data.TaskSegment
import com.botbuddy.mobile.data.TasksStore
import com.botbuddy.mobile.data.TasksTask
import com.botbuddy.mobile.data.TimelineRow
import com.botbuddy.mobile.data.TimelineRowKind
import com.botbuddy.mobile.data.filterByKind
import com.botbuddy.mobile.data.filterTasksByBot
import com.botbuddy.mobile.data.formatToolDuration
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.data.segmentCounts
import com.botbuddy.mobile.data.taskIsStalled
import com.botbuddy.mobile.data.taskSegment
import com.botbuddy.mobile.data.taskKind
import com.botbuddy.mobile.data.taskStatusWord
import com.botbuddy.mobile.data.tasksInSegment
import com.botbuddy.mobile.data.timelineMark
import com.botbuddy.mobile.ui.theme.success
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Tasks v2 (sprint 9, R3-02): the audit trail of what Buddy did (plan §4.7). Segments
 * Active · Waiting on you · Done with counts (TASK-02), source filters, timeline rows per
 * task (✓/⟳/✗ + humanised step + duration, TASK-03/05), Stop on the active card
 * (TASK-04), the Take-control round trip into Remote (TASK-03), and live updates — the
 * `task.updated` SSE event moves tasks between segments in place (TASK-08) while a slow
 * poll keeps ordering and counts true. Sprint-2 error honesty (TASK-06) and the R0-03
 * deep-link focus carry over unchanged.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun TasksScreen(
    api: ApiClient,
    tasksStore: TasksStore,
    onToast: (String) -> Unit,
    focusId: String? = null,
    linkLive: Boolean = true,
    pendingCount: Int = 0,
    onOpenDecisions: () -> Unit = {},
    onOpenRemote: () -> Unit = {},
    botsStore: BotsStore? = null,
) {
    val tasks by tasksStore.tasks.collectAsState()
    val timelines by tasksStore.timelines.collectAsState()
    val activity by tasksStore.activity.collectAsState()
    val handbacks by tasksStore.handbacks.collectAsState()
    val fallbackBots = remember { kotlinx.coroutines.flow.MutableStateFlow<List<BotSummaryUi>>(emptyList()) }
    val bots by (botsStore?.bots ?: fallbackBots).collectAsState()

    var openTaskId by rememberSaveable { mutableStateOf("") }
    // TASK-06: the fetch failure is a state, not a swallowed exception — an unreachable
    // laptop must never read as "No tasks yet."
    var loadError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var retryTrigger by remember { mutableIntStateOf(0) }
    // F-31: the segment, the source filter, bot filter and open card survive a tab switch.
    var segment by rememberSaveable { mutableStateOf(TaskSegment.ACTIVE.name) }
    var kindFilter by rememberSaveable { mutableStateOf("") }
    var botFilter by rememberSaveable { mutableStateOf("") }
    // F-11: pull-to-refresh indicator state.
    var pullRefreshing by remember { mutableStateOf(false) }
    // Elapsed durations are presentation: a 30 s tick re-derives them without polling.
    var tickMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    val botScopedTasks = remember(tasks, botFilter) { filterTasksByBot(tasks, botFilter) }
    val counts = remember(botScopedTasks) { segmentCounts(botScopedTasks) }
    val segmentValue = remember(segment) { TaskSegment.valueOf(segment) }
    val kindFilterValue = remember(kindFilter) { kindFilter.takeIf { it.isNotEmpty() }?.let { TaskKind.valueOf(it) } }
    val visible = remember(botScopedTasks, segmentValue, kindFilterValue) {
        filterByKind(tasksInSegment(botScopedTasks, segmentValue), kindFilterValue)
    }

    /** Timelines for the live tasks plus the open one; the feed is shared across cards. */
    suspend fun fetchTimelines() = withContext(Dispatchers.IO) {
        try {
            val live = tasksStore.tasks.value.filter { taskSegment(it) != TaskSegment.DONE }
            val open = tasksStore.tasks.value.firstOrNull { it.id == openTaskId }
            for (task in (live + listOfNotNull(open)).distinctBy { it.id }.take(7)) {
                tasksStore.putTimeline(task.id, api.request("/tasks/${task.id}/timeline"))
            }
            tasksStore.putActivity(api.request("/activity?limit=300"))
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Timeline detail is best-effort: the list itself already loaded, and the next
            // poll retries. A missed feed must not wipe the tasks (TASK-06 lesson).
        }
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        loading = true
        try {
            tasksStore.load(api.request("/tasks"))
            loadError = null
            fetchTimelines()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (throwable: Exception) {
            loadError = throwable.message ?: "couldn't reach the laptop"
        } finally {
            loading = false
        }
    }

    // Fetch on entry, on Retry, and on every reconnect; then a slow poll while anything is
    // live (or a card is open) so durations, steps and ordering stay true. `task.updated`
    // moves statuses in place instantly — the poll exists for the rest, not as a crutch.
    LaunchedEffect(retryTrigger, linkLive) {
        refresh()
        while (isActive && linkLive) {
            delay(5_000)
            val anythingLive = tasksStore.tasks.value.any { taskSegment(it) != TaskSegment.DONE }
            if (anythingLive || openTaskId.isNotEmpty()) refresh()
        }
    }

    LaunchedEffect(Unit) {
        while (isActive) {
            delay(30_000)
            tickMs = System.currentTimeMillis()
        }
    }

    // R0-03: a deep link lands here with an id — the linked card must be VISIBLE (a
    // "needs you" notification points at a waiting task even while Active is selected),
    // then scrolled to and marked with the coral focus highlight.
    LaunchedEffect(focusId, visible) {
        if (focusId == null) return@LaunchedEffect
        val focusedTask = tasks.firstOrNull { it.id == focusId } ?: return@LaunchedEffect
        if (visible.none { it.id == focusId }) {
            segment = taskSegment(focusedTask).name
            if (kindFilterValue != null && taskKind(focusedTask) != kindFilterValue) kindFilter = ""
            if (botFilter.isNotBlank() && focusedTask.botId != botFilter) botFilter = ""
        }
        val index = visible.indexOfFirst { it.id == focusId }
        if (index >= 0) listState.animateScrollToItem(index)
    }

    fun call(path: String, done: () -> Unit = {}) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { api.request(path, "POST") } }
                .onSuccess { onToast("Done") }
                .onFailure { onToast(it.message ?: "failed") }
            done()
            refresh()
        }
    }

    /** TASK-04: stop ONE run. The run id comes from the task's timeline (cached or fresh). */
    fun stopTask(task: TasksTask) {
        scope.launch {
            val runId = withContext(Dispatchers.IO) {
                runningRunId(tasksStore.timelines.value[task.id])
                    ?: runCatching {
                        val body = api.request("/tasks/${task.id}/timeline")
                        tasksStore.putTimeline(task.id, body)
                        runningRunId(tasksStore.timelines.value[task.id])
                    }.getOrNull()
            }
            if (runId == null) {
                onToast("No running step to stop")
                return@launch
            }
            runCatching { withContext(Dispatchers.IO) { api.request("/runs/$runId/cancel", "POST") } }
                .onSuccess { onToast("Stopping") }
                .onFailure { onToast(it.message ?: "failed") }
            refresh()
        }
    }

    /** TASK-03: the real handoff route (focuses Chrome, audited), then the Remote round trip. */
    fun takeControl(task: TasksTask) {
        scope.launch {
            val ok = runCatching { withContext(Dispatchers.IO) { api.request("/tasks/${task.id}/handoff", "POST") } }
                .isSuccess
            if (!ok) {
                onToast("couldn't reach the laptop")
                return@launch
            }
            tasksStore.beginHandoff(task.id, task.title)
            onOpenRemote()
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        // Shared shell header (sprint 8): Tasks is a bottom tab; the pill waits above it.
        ShellTopBar(title = "Tasks", linkLive = linkLive, pendingCount = pendingCount, onOpenDecisions = onOpenDecisions)

        // Segments with counts (TASK-02) — the chips ARE the counts' home. F-17: a FlowRow
        // so the largest font wraps to a second line instead of crushing or hiding chips.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            SegmentChip("Active", counts.active, segmentValue == TaskSegment.ACTIVE) { segment = TaskSegment.ACTIVE.name }
            SegmentChip("Waiting", counts.waiting, segmentValue == TaskSegment.WAITING) { segment = TaskSegment.WAITING.name }
            SegmentChip("Done", counts.done, segmentValue == TaskSegment.DONE) { segment = TaskSegment.DONE.name }
        }
        // Source filters: All · Chats · Routines · Coding (kind derived from the host's own
        // origin/title stamps — there is no kind column). F-17: wraps the same way.
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 4.dp),
        ) {
            SegmentChip("All", counts.total, kindFilterValue == null) { kindFilter = "" }
            SegmentChip("Chats", counts.total - countKind(botScopedTasks, TaskKind.ROUTINE) - countKind(botScopedTasks, TaskKind.CODING), kindFilterValue == TaskKind.CHAT) { kindFilter = TaskKind.CHAT.name }
            SegmentChip("Routines", countKind(botScopedTasks, TaskKind.ROUTINE), kindFilterValue == TaskKind.ROUTINE) { kindFilter = TaskKind.ROUTINE.name }
            SegmentChip("Coding", countKind(botScopedTasks, TaskKind.CODING), kindFilterValue == TaskKind.CODING) { kindFilter = TaskKind.CODING.name }
        }
        // Horizontal bot filter chips (D-MB-11): All + each bot.
        if (bots.size > 1) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .horizontalScroll(rememberScrollState()),
            ) {
                FilterChip(
                    selected = botFilter.isBlank(),
                    onClick = { botFilter = "" },
                    label = { Text("All bots", style = MaterialTheme.typography.labelSmall) },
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

        when {
            loadError != null -> {
                Text(
                    "Couldn't load tasks — $loadError",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = { retryTrigger++ }) { Text("Retry") }
            }
            loading && tasks.isEmpty() -> Text(
                "Loading tasks…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            visible.isEmpty() -> Text(
                when (segmentValue) {
                    TaskSegment.ACTIVE -> "No active tasks right now."
                    TaskSegment.WAITING -> "Nothing is waiting on you."
                    TaskSegment.DONE -> "No finished tasks here yet."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> Text(
                "${counts.total} tasks · showing ${visible.size}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(10.dp))
        // F-11: a pull reloads the tasks and their feeds.
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(
            isRefreshing = pullRefreshing,
            onRefresh = {
                scope.launch {
                    pullRefreshing = true
                    refresh()
                    pullRefreshing = false
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
                items(visible, key = { it.id }) { task ->
                    TaskCard(
                        task = task,
                        api = api,
                        bots = bots,
                        tickMs = tickMs,
                        focused = focusId != null && task.id == focusId,
                        expanded = openTaskId == task.id,
                        timeline = timelines[task.id],
                        activity = activity,
                        handbackAtMs = handbacks[task.id],
                        rows = { tasksStore.rowsFor(task.id) },
                        onToggle = {
                            val wasOpen = openTaskId == task.id
                            openTaskId = if (wasOpen) "" else task.id
                            if (!wasOpen) scope.launch { fetchTimelines() }
                        },
                        onStop = { stopTask(task) },
                        onTakeControl = { takeControl(task) },
                        onResume = { waitId -> call("/waits/$waitId/fire") },
                    )
                }
            }
        }
    }
}

@Composable
private fun SegmentChip(label: String, count: Int, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text("$label $count", style = MaterialTheme.typography.labelSmall) },
    )
}

/** Count of one kind in the whole list — the filter chips' badges. */
private fun countKind(tasks: List<TasksTask>, kind: TaskKind): Int =
    tasks.count { taskKind(it) == kind }

/** The latest running run's id in a timeline body, or null. */
private fun runningRunId(timeline: JSONObject?): String? {
    val runs = timeline?.optJSONArray("runs") ?: return null
    var found: String? = null
    for (index in 0 until runs.length()) {
        val run = runs.optJSONObject(index) ?: continue
        if (run.optText("status") == "running") found = run.optText("id").ifEmpty { found }
    }
    return found
}

/** A pending owner-facing wait (not a timer) — the Take control / Resume trigger. */
private fun pendingOwnerWait(timeline: JSONObject?): JSONObject? {
    val waits = timeline?.optJSONArray("waits") ?: return null
    for (index in 0 until waits.length()) {
        val wait = waits.optJSONObject(index) ?: continue
        if (wait.optText("status") == "pending" && wait.optText("kind") != "timer") return wait
    }
    return null
}

@Composable
private fun TaskCard(
    task: TasksTask,
    api: ApiClient,
    bots: List<BotSummaryUi>,
    tickMs: Long,
    focused: Boolean,
    expanded: Boolean,
    timeline: JSONObject?,
    activity: org.json.JSONArray?,
    handbackAtMs: Long?,
    rows: () -> List<TimelineRow>,
    onToggle: () -> Unit,
    onStop: () -> Unit,
    onTakeControl: () -> Unit,
    onResume: (String) -> Unit,
) {
    val active = taskSegment(task) == TaskSegment.ACTIVE
    val wait = pendingOwnerWait(timeline)
    // Derived rows, recomputed when any source moves (timeline fetch, feed poll,
    // hand-back) — the poll touches one shared array, not N cards.
    val allRows = remember(expanded, timeline, activity, handbackAtMs) { rows() }
    val stepCount = allRows.count { it.kind == TimelineRowKind.STEP }
    // F-41: a task with no steps that has sat past the stall window is STALLED — no
    // ticking timer, no Stop, no Take control; the chip says what actually happened.
    val stalled = taskIsStalled(task, hasSteps = stepCount > 0, nowMs = tickMs)
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            if (focused) 2.dp else 1.dp,
            if (focused) MaterialTheme.colorScheme.primary else statusColor(task.status),
        ),
        onClick = onToggle,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // F-41: the chip speaks a word ("Starting", "Working"), never the raw token.
                // The colour still keys on the raw status (Shared.statusColor).
                StatusChip(statusWord = taskStatusWord(task.status), status = task.status)
                Spacer(Modifier.width(8.dp))
                // F-17: the title has a line budget inside the weighted column, so the
                // largest font wraps within its share instead of pushing everything out.
                Text(
                    task.title,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                // Right edge: how long it ran (or has been running) — the number one says.
                // A stalled task gets NO ticking timer (that clock was a lie).
                val durationText = when {
                    task.startedAtMs <= 0L -> ""
                    stalled -> ""
                    active -> formatToolDuration((tickMs - task.startedAtMs).coerceAtLeast(0L))
                    else -> formatToolDuration((task.finishedAtMs - task.startedAtMs).coerceAtLeast(0L))
                }
                if (durationText.isNotEmpty()) {
                    Text(durationText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            // Source line + bot badge (D-MB-11).
            val kind = taskKind(task)
            val taskBot = bots.firstOrNull { it.id == task.botId }
            val taskBotName = task.botName.ifBlank { taskBot?.name.orEmpty() }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                Text(
                    when (kind) {
                        TaskKind.ROUTINE -> "Routine"
                        TaskKind.CODING -> "Coding"
                        TaskKind.CHAT -> "Chat"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (taskBotName.isNotBlank()) {
                    BotBadge(
                        botName = taskBotName,
                        api = api,
                        bot = taskBot,
                        botId = task.botId,
                        avatarUpdatedAt = task.botAvatarUpdatedAt,
                    )
                }
            }
            if (expanded) {
                Spacer(Modifier.height(8.dp))
                // F-41: the goal is omitted when it only repeats the title.
                if (task.goal.isNotEmpty() && task.goal.trim() != task.title.trim()) {
                    Text(task.goal, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                }
                if (allRows.isEmpty()) {
                    Text(
                        "No recorded steps yet.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    for (row in allRows.take(40)) {
                        TimelineRowItem(row, tickMs)
                    }
                }
            } else {
                // Collapsed: last step + count (plan §4.7). Only when a timeline is known —
                // an empty line would read as "no work", which we cannot claim yet.
                if (stepCount > 0) {
                    Spacer(Modifier.height(6.dp))
                    val last = allRows.last { it.kind == TimelineRowKind.STEP }
                    Text(
                        "$stepCount ${if (stepCount == 1) "step" else "steps"} · ${timelineMark(last)} ${last.title}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            // Actions: Stop lives on every live card (TASK-04) and Take control opens the
            // Remote round trip (TASK-03) — F-41: two EQUAL outlined buttons (no filled
            // primary that read as the recommended action), and neither appears on a
            // stalled card (there is nothing to stop and nothing to take over).
            if ((active || wait != null) && !stalled) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = onTakeControl, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Take control")
                    }
                    if (wait != null) {
                        OutlinedButton(
                            onClick = { onResume(wait.optText("id")) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Resume") }
                    }
                    Spacer(Modifier.weight(1f))
                    if (active) {
                        val view = LocalView.current
                        OutlinedButton(
                            onClick = {
                                view.hapticStopFirm()
                                onStop()
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Stop", color = MaterialTheme.colorScheme.error) }
                    }
                }
            } else if (stalled) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "No steps were recorded — Buddy never got going. Open the chat to nudge it.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** One timeline row: mark + human title + small detail + duration/time on the right. */
@Composable
private fun TimelineRowItem(row: TimelineRow, tickMs: Long) {
    val mark = timelineMark(row)
    val markColor = when {
        row.kind == TimelineRowKind.STEP && row.isOpen -> MaterialTheme.colorScheme.primary
        row.kind == TimelineRowKind.STEP && row.ok -> MaterialTheme.colorScheme.success
        row.kind == TimelineRowKind.STEP -> MaterialTheme.colorScheme.error
        else -> statusColor(row.status)
    }
    val time = when {
        row.kind == TimelineRowKind.HAND_BACK && row.startedAtMs > 0 ->
            DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(row.startedAtMs))
        row.isOpen && row.startedAtMs > 0 && row.kind == TimelineRowKind.STEP ->
            formatToolDuration((tickMs - row.startedAtMs).coerceAtLeast(0L))
        row.endedAtMs > row.startedAtMs && row.startedAtMs > 0 ->
            formatToolDuration(row.endedAtMs - row.startedAtMs)
        else -> ""
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .semantics {
                // A11Y: the mark is decoration; TalkBack gets the verdict in words.
                contentDescription = when {
                    row.kind == TimelineRowKind.STEP && row.isOpen -> "Running: ${row.title}"
                    row.kind == TimelineRowKind.STEP && row.ok -> "Done: ${row.title}"
                    row.kind == TimelineRowKind.STEP -> "Failed: ${row.title}"
                    else -> row.title
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            mark.ifEmpty { "·" },
            style = MaterialTheme.typography.labelMedium,
            color = markColor,
            modifier = Modifier.width(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(row.title, style = MaterialTheme.typography.labelMedium)
            if (row.detail.isNotEmpty()) {
                Text(
                    row.detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (time.isNotEmpty()) {
            Text(time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
