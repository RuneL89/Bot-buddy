package com.botbuddy.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.ImageLoader
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.ApprovalUi
import com.botbuddy.mobile.data.BotSummaryUi
import com.botbuddy.mobile.data.Mood
import com.botbuddy.mobile.data.RunCardStatus
import com.botbuddy.mobile.data.RunState
import com.botbuddy.mobile.data.StepUi
import com.botbuddy.mobile.data.cardLine
import com.botbuddy.mobile.data.displayStatus
import com.botbuddy.mobile.data.formatToolDuration
import com.botbuddy.mobile.data.humaniseToolName
import com.botbuddy.mobile.data.isFinished
import com.botbuddy.mobile.data.progressLine
import com.botbuddy.mobile.data.screenshotForRun
import com.botbuddy.mobile.ui.theme.success
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * The run card (sprint 6, R2-01; plan §4.2) — the one component that owns everything the
 * owner sees while Buddy works: the mascot (the live, animated one), what Buddy is doing
 * in words, how long it has been at it (reassurance included), the newest screenshot,
 * the expandable step list with the reasoning peek, and a Stop that is always reachable.
 * Long-press offers to ask for a progress summary (queued through the normal send path).
 *
 * Timing: a 1 Hz tick recomposes only this composable — the transcript's throttled
 * streaming keeps its own rhythm, so the card never rides on delta publishes.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RunCardView(
    state: RunState,
    pendingDecisions: Int,
    linkLive: Boolean,
    alert: ApprovalUi?,
    api: ApiClient,
    /** Receives the card's run id — the one Stop cancels THAT run (F-05), never all. */
    onStop: (runId: String) -> Unit,
    onAskProgress: () -> Unit,
    onOpenAlert: () -> Unit,
    activeBot: BotSummaryUi? = null,
) {
    val status = displayStatus(state, pendingDecisions, linkLive)
    var expanded by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    // The one-second heart of the card: elapsed and the reassurance line derive from it.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.sessionId, state.runId) {
        while (true) {
            delay(1000)
            nowMs = System.currentTimeMillis()
        }
    }
    // Latest screenshot THIS run took (R2-01, F-44): /activity rows are run-tagged now, so
    // the card filters on its own run id — a screenshot from another run never appears.
    // The poll runs only while the run is RUNNING (a finished run's thumbnail stops
    // refreshing and the requests stop entirely).
    var screenshotFile by remember(state.runId) { mutableStateOf("") }
    LaunchedEffect(state.runId, state.status.isFinished) {
        if (state.status.isFinished) return@LaunchedEffect
        while (isActive) {
            runCatching {
                withContext(Dispatchers.IO) { api.request("/activity?limit=120") }
            }.onSuccess { body -> screenshotFile = screenshotForRun(body, state.runId) }
            delay(15_000)
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "Run card: ${state.currentAction}" },
    ) {
        Box {
            Column(
                modifier = Modifier
                    // Tap toggles Details (plan §4.2: "Tap toggles ▸ Details"); long-press
                    // offers the progress summary. indication suppressed — not a button flash.
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { expanded = !expanded },
                        onLongClick = { menuOpen = true },
                    )
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // The card's mascot is THE live one while a run is active — the reply
                    // group's avatar holds still (sprint-3 single-animated-mascot rule).
                    BotAvatar(
                        api = api,
                        bot = activeBot,
                        mood = when {
                            !linkLive -> Mood.OFFLINE
                            status == RunCardStatus.WAITING_DECISION -> Mood.ALERT
                            else -> Mood.LISTENING
                        },
                        size = 32.dp,
                        animated = linkLive,
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            cardLine(state, nowMs, status),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            // A11Y-02: the action line is the run's narration — mark it
                            // polite-live so TalkBack speaks each phase change ("Running
                            // a command" → "Still running a command — 42 s") without
                            // stealing focus from whatever is being read.
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        Text(
                            progressLine(state, nowMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (screenshotFile.isNotBlank()) {
                        Spacer(Modifier.width(8.dp))
                        ScreenshotThumbnail(file = screenshotFile, api = api)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (expanded) "▾ Details" else "▸ Details",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .clickable(onClick = { expanded = !expanded })
                            .semantics {
                                contentDescription =
                                    "Step details. ${if (expanded) "Hide" else "Show"} each tool call"
                            },
                    )
                    // Visible summary affordance (sprint-6 R2-ISSUE-1): the plan's hidden
                    // long-press lost the gesture fight with Details toggling and the bubble
                    // menu beneath the card — a tappable chip is reachable every time. The
                    // long-press remains as a secondary path.
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "· Summary",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .clickable(onClick = onAskProgress)
                            .semantics { contentDescription = "Ask for a progress summary" },
                    )
                }
                // A decision pends: Buddy's line says so in words, tapping opens it — the
                // ThinkingRow's alert carried over, now on the card (plan §4.2, alert mood).
                if (status == RunCardStatus.WAITING_DECISION && alert != null) {
                    Spacer(Modifier.height(6.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onOpenAlert)
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .semantics { contentDescription = "Buddy needs your okay. Open approvals" },
                    ) {
                        Text("I need your okay to continue", style = MaterialTheme.typography.titleSmall)
                        if (alert.riskSummary.isNotBlank()) {
                            Text(
                                alert.riskSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                            )
                        }
                    }
                }
                if (expanded) {
                    Spacer(Modifier.height(6.dp))
                    StepList(state.steps)
                    if (state.reasoning.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Thinking…",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            state.reasoning,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("Ask for a progress summary") },
                    onClick = {
                        menuOpen = false
                        onAskProgress()
                    },
                )
            }
        }
        // Stop lives on the card, always reachable (plan §4.2). F-05: this is THE one Stop —
        // a labelled pill, 48 dp high, that stops THIS run ("Stop" said what; the unlabelled
        // 14 dp red square said nothing). The session bar and the composer have no Stop.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.width(42.dp))
            Spacer(Modifier.weight(1f))
            val stopView = androidx.compose.ui.platform.LocalView.current
            OutlinedButton(
                onClick = {
                    stopView.hapticStopFirm()
                    onStop(state.runId)
                },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .semantics { contentDescription = "Stop the run" },
            ) {
                Text("Stop", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** The expanded step list: ✓ / ⟳ / ✗, the exact tool name, and the call's duration. */
@Composable
private fun StepList(steps: List<StepUi>) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (step in steps) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (step.isOpen) "⟳" else if (step.ok) "✓" else "✗",
                    style = MaterialTheme.typography.labelMedium,
                    color = when {
                        step.isOpen -> MaterialTheme.colorScheme.tertiary
                        step.ok -> MaterialTheme.colorScheme.success
                        else -> MaterialTheme.colorScheme.error
                    },
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    humaniseToolName(step.name),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (!step.isOpen) {
                    Text(
                        formatToolDuration(step.endedAtMs - step.startedAtMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** The 48 × 32 dp screenshot thumbnail; tap opens it full screen (authenticated loader). */
@Composable
private fun ScreenshotThumbnail(file: String, api: ApiClient) {
    val context = LocalContext.current
    val loader = remember(api) {
        ImageLoader.Builder(context).okHttpClient(api.imageClient).build()
    }
    var fullscreen by remember { mutableStateOf(false) }
    AsyncImage(
        model = ImageRequest.Builder(context).data(api.screenshotUrl(file)).build(),
        imageLoader = loader,
        contentDescription = "Latest screenshot",
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .size(width = 48.dp, height = 32.dp)
            .clip(RoundedCornerShape(6.dp))
            .clickable { fullscreen = true },
    )
    if (fullscreen) {
        // Full screen over an authenticated loader — the screenshot route sits behind the
        // device token, so the plain-URL pattern from markdown images would load nothing.
        Dialog(
            onDismissRequest = { fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(api.screenshotUrl(file)).crossfade(true).build(),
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
