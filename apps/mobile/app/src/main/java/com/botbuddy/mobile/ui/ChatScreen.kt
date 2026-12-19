package com.botbuddy.mobile.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.AttachmentState
import com.botbuddy.mobile.data.mentionedPaths
import com.botbuddy.mobile.data.ApprovalUi
import com.botbuddy.mobile.data.ApprovalsStore
import com.botbuddy.mobile.data.BotSummaryUi
import com.botbuddy.mobile.data.BotsStore
import com.botbuddy.mobile.data.ChatMessageUi
import com.botbuddy.mobile.data.ChatNotice
import com.botbuddy.mobile.data.ChatStore
import com.botbuddy.mobile.data.ComposerButtonMode
import com.botbuddy.mobile.data.ConnState
import com.botbuddy.mobile.data.ConnectionStore
import com.botbuddy.mobile.data.HAPPY_HOLD_MS
import com.botbuddy.mobile.data.ModelOption
import com.botbuddy.mobile.data.Mood
import com.botbuddy.mobile.data.effortAt
import com.botbuddy.mobile.data.effortForRef
import com.botbuddy.mobile.data.effortIndex
import com.botbuddy.mobile.data.effortLabel
import com.botbuddy.mobile.data.modelDisplayLabel
import com.botbuddy.mobile.data.parseModelCatalog
import com.botbuddy.mobile.data.splitModelRef
import com.botbuddy.mobile.data.withEffort
import com.botbuddy.mobile.data.OutcomeStatus
import com.botbuddy.mobile.data.RunStore
import com.botbuddy.mobile.data.SendState
import com.botbuddy.mobile.data.SessionUi
import com.botbuddy.mobile.data.ToolCallUi
import com.botbuddy.mobile.data.TranscriptItem
import com.botbuddy.mobile.data.VaultRequestsStore
import com.botbuddy.mobile.data.THINKING_CAP_CHARS
import com.botbuddy.mobile.data.WIDGET_RE
import com.botbuddy.mobile.data.isAskEndingGroup
import com.botbuddy.mobile.data.isAskWidget
import com.botbuddy.mobile.data.isHighStakes
import com.botbuddy.mobile.data.needsYouCount
import com.botbuddy.mobile.data.attachmentLimitReason
import com.botbuddy.mobile.data.buildTranscript
import com.botbuddy.mobile.data.chipLineLabel
import com.botbuddy.mobile.data.composerButtonMode
import com.botbuddy.mobile.data.ClassificationState
import com.botbuddy.mobile.data.duplicateTitles
import com.botbuddy.mobile.data.filterModelOptions
import com.botbuddy.mobile.data.filterSessions
import com.botbuddy.mobile.data.firstChatLine
import com.botbuddy.mobile.data.formatFileSize
import com.botbuddy.mobile.data.formatToolDuration
import com.botbuddy.mobile.data.groupModelOptions
import com.botbuddy.mobile.data.groupSessionsByDate
import com.botbuddy.mobile.data.humaniseToolName
import com.botbuddy.mobile.data.isPlaceholder
import com.botbuddy.mobile.data.isOpen
import com.botbuddy.mobile.data.latestSentencePreview
import com.botbuddy.mobile.data.mascotMoodFor
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.data.resolveActiveBotId
import com.botbuddy.mobile.data.sentTimeHeader
import com.botbuddy.mobile.data.sessionRelativeTime
import com.botbuddy.mobile.data.thinkingChipVisible
import com.botbuddy.mobile.ui.theme.CoralDeep
import com.botbuddy.mobile.ui.theme.Danger
import com.botbuddy.mobile.ui.theme.success
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A chat bubble is text plus optional widget cards parsed from bb-widget fences. */
private data class Segment(val text: String, val widget: JSONObject? = null)

private fun splitContent(content: String): List<Segment> {
    val segments = mutableListOf<Segment>()
    var cursor = 0
    for (match in WIDGET_RE.findAll(content)) {
        if (match.range.first > cursor) segments.add(Segment(content.substring(cursor, match.range.first)))
        val json = runCatching { JSONObject(match.groupValues[1].trim()) }.getOrNull()
        // A fence that is not a JSON object stays visible as text — a widget must never vanish silently.
        segments.add(if (json != null) Segment("", json) else Segment(match.value))
        cursor = match.range.last + 1
    }
    if (cursor < content.length) segments.add(Segment(content.substring(cursor)))
    return segments.filter { it.text.isNotBlank() || it.widget != null }
}

/** Where a bubble's 6 dp tail sits (plan §4.1): assistant left, user right. */
private enum class TailSide { Left, Right }

/**
 * The desktop's speech-bubble outline (styles.css:400-428): 18 dp radius with a small
 * 6 dp tail pulled out at one top corner — top-left for Buddy, top-right for the owner.
 */
private class BubbleShape(tail: TailSide) : Shape {
    private val tailLeft = tail == TailSide.Left

    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: LayoutDirection, density: androidx.compose.ui.unit.Density): Outline {
        val (radius, tailSize) = with(density) { 18.dp.toPx() to 6.dp.toPx() }
        val w = size.width
        val h = size.height
        val t = tailSize
        val path = Path()
        if (tailLeft) {
            path.moveTo(radius, 0f)
            path.lineTo(w - radius, 0f)
            path.quadraticBezierTo(w, 0f, w, radius)
            path.lineTo(w, h - radius)
            path.quadraticBezierTo(w, h, w - radius, h)
            path.lineTo(radius, h)
            path.quadraticBezierTo(0f, h, 0f, h - radius)
            path.lineTo(0f, t * 2f)
            // The tail: a soft point curving from the left edge back up to the top edge.
            path.quadraticBezierTo(0f, t * 0.4f, t * 1.2f, 0f)
        } else {
            path.moveTo(radius, 0f)
            path.lineTo(w - t * 1.2f, 0f)
            // Mirrored tail at the top-right corner.
            path.quadraticBezierTo(w, t * 0.4f, w, t * 2f)
            path.lineTo(w, h - radius)
            path.quadraticBezierTo(w, h, w - radius, h)
            path.lineTo(radius, h)
            path.quadraticBezierTo(0f, h, 0f, h - radius)
            path.lineTo(0f, radius)
            path.quadraticBezierTo(0f, 0f, radius, 0f)
        }
        path.close()
        return Outline.Generic(path)
    }
}

private const val ASSISTANT_AVATAR_DP = 28
private const val AVATAR_GAP_DP = 8

/**
 * Material's "Stop" glyph (the filled 6..18 square) as a local [ImageVector]: the app
 * depends only on material-icons-core, which has no Stop (material-icons-extended is not
 * a dependency and this loop is UI-only). Same 24 dp viewport as `Icons.Default.Stop`, so
 * `Icon` tints it like any core icon.
 */
private val StopGlyph: ImageVector = ImageVector.Builder(
    name = "Stop",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(6f, 6f)
        horizontalLineToRelative(12f)
        verticalLineToRelative(12f)
        horizontalLineToRelative(-12f)
        close()
    }
}.build()

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    api: ApiClient,
    chat: ChatStore,
    runs: RunStore,
    store: ConnectionStore,
    conn: ConnState,
    approvals: ApprovalsStore,
    // V-14: pending vault captures — the pill count merges them and this session's
    // requests surface as the compact capture card above the composer.
    vaultRequests: VaultRequestsStore,
    onToast: (String) -> Unit,
    onOpenApprovals: () -> Unit,
    botsStore: BotsStore? = null,
    onOpenBots: () -> Unit = {},
    onOpenBotSettings: (String) -> Unit = {},
    // Stuck-chat fix (2026-12-19): settles the open session against the laptop on entry /
    // reconnect (GET /runs/:id for pending rows' run) — MainActivity wires AppGraph's
    // reconcile; the screen never reaches the app graph directly.
    onReconcileSession: (String) -> Unit = {},
) {
    val messages by chat.messages.collectAsState()
    val sessions by chat.sessions.collectAsState()
    val running by chat.running.collectAsState()
    val sessionId by chat.sessionId.collectAsState()
    // R1-09: the current run's tool calls, rendered as the chip line under the latest group.
    val toolCalls by chat.toolCalls.collectAsState()
    val sendState by chat.sendState.collectAsState()
    val outcome by chat.outcome.collectAsState()
    // Buddy's own update lines (CHAT-13) — memory-only, rendered as muted centred rows.
    val notices by chat.notices.collectAsState()
    // CU-04 (docs/CHAT_UX_PLAN.md §5): per-run thinking buffers (64 000-char tails), the
    // runId currently streaming reasoning, and the lazy-probe memory behind the chip.
    val thinkingBuffers by chat.thinkingBuffers.collectAsState()
    val thinkingLiveRunId by chat.thinkingLive.collectAsState()
    val thinkingProbed by chat.thinkingProbed.collectAsState()
    val pendingCards by approvals.pending.collectAsState()
    val attachments by chat.attachments.collectAsState()
    val models by chat.models.collectAsState()
    val modelRef by chat.modelRef.collectAsState()
    // The draft lives in the store (and plain prefs) so neither a tab switch nor process death eats it.
    val composer by chat.draft.collectAsState()
    fun setComposer(value: String) {
        chat.setDraft(value)
    }
    // One wire at a time: while the machine is InFlight the button is disabled.
    val sending = sendState is SendState.InFlight
    // Chat-scoped permission lives in the store: every opened chat starts Full Access,
    // the choice sticks across sends until the user changes it, and it is not persisted.
    val elevated by chat.elevated.collectAsState()
    var permissionOpen by remember { mutableStateOf(false) }
    // Multi-bot state (MB-2): observe the shared BotsStore so switching bots from the
    // front-page inventory, deep link, or drawer updates avatar, title, welcome & sends immediately.
    val fallbackBots = remember { kotlinx.coroutines.flow.MutableStateFlow<List<BotSummaryUi>>(emptyList()) }
    val fallbackActiveBot = remember { kotlinx.coroutines.flow.MutableStateFlow(store.activeBotId) }
    val botSummaries by (botsStore?.bots ?: fallbackBots).collectAsState()
    val reactiveBotId by (botsStore?.activeBotId ?: fallbackActiveBot).collectAsState()
    val currentBotId = reactiveBotId.ifBlank { store.activeBotId }.ifBlank { botSummaries.firstOrNull()?.id.orEmpty() }
    val activeBot = remember(botSummaries, currentBotId) {
        botSummaries.firstOrNull { it.id == currentBotId } ?: botSummaries.firstOrNull()
    }
    val activeBotName = activeBot?.name?.ifBlank { null } ?: "Buddy"
    var modelsError by remember { mutableStateOf("") }
    var modelsOpen by remember { mutableStateOf(false) }
    var sessionsOpen by remember { mutableStateOf(false) }
    // CU-04 (D-CU-11): the ThinkingSheet's state is hoisted here — the ISSUE-4 lesson
    // (:1347-1369) forbids hosting dialogs/sheets inside LazyColumn-item unstable slots.
    // Holds the runId whose thought process is open, null when closed.
    var thinkingOpen by remember { mutableStateOf<String?>(null) }
    var uploading by remember { mutableStateOf(false) }
    var attachMenu by remember { mutableStateOf(false) }
    var previewPath by remember { mutableStateOf<String?>(null) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val density = LocalDensity.current

    // CU-02/03 (docs/CHAT_UX_PLAN.md §4.2): runIds of PENDING asks — approvals + vault
    // requests; blank-runId cards never enter the set (they cannot be attributed to a run).
    // The set rides in the transcript's remember keys so a card arriving or resolving
    // re-renders the group's ask-ending layout — derived, never persisted. (vaultPending
    // is collected here, above its other use below, so the ask set can include it.)
    val vaultPending by vaultRequests.pending.collectAsState()
    val askRunIds = remember(pendingCards, vaultPending) {
        (pendingCards.map { it.runId } + vaultPending.map { it.runId }).filter { it.isNotBlank() }.toSet()
    }
    // CU-10 (docs/ANSWER_CLASSIFIER_PLAN.md §5.1): the per-run classification cache — the
    // transcript reads it as an input so label arrival recomposes the fold (§5.2).
    val classifications by chat.classifications.collectAsState()
    // R1-01: the desktop-shaped transcript. Recomputed per delta — buildTranscript is a
    // single pure list pass, cheap enough to run on every streamed token. The label-driven
    // fold (CU-11) is part of that recompute, which is what makes it retroactive for old
    // chats: the fold appears the moment a run's ready labels land, and disappears
    // (everything visible) whenever labels are absent, loading or unavailable (D-AC-1).
    val transcript = remember(messages, outcome, askRunIds, classifications) {
        val labels = classifications.mapNotNull { (runId, state) ->
            (state as? ClassificationState.Ready)?.labels?.let { runId to it }
        }.toMap()
        buildTranscript(messages, outcome, labels = labels)
    }
    val streaming = messages.any { it.role == "assistant" && it.pending }
    // The happy hold expires on its own; one delayed tick flips the mood back to idle
    // instead of a polling loop recomposing the whole screen.
    var moodTick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(outcome) {
        // Reset first: a stale tick from the previous run would make nowMs < finishedAtMs
        // (negative window) and skip HAPPY entirely on every completion after the first.
        moodTick = 0L
        if (outcome?.status == OutcomeStatus.COMPLETED) {
            delay(HAPPY_HOLD_MS + 200)
            moodTick = System.currentTimeMillis()
        }
    }
    val liveMood = mascotMoodFor(
        running = running,
        streaming = streaming,
        pendingDecisions = pendingCards.size,
        linkLive = conn.live,
        lastOutcome = outcome,
        outcomeShownAtMs = outcome?.finishedAtMs,
        nowMs = if (moodTick > 0L) moodTick else System.currentTimeMillis(),
    )
    // The live mascot is the newest assistant group's avatar (or the working row before the
    // run's first token). It must be the last GROUP, not the last transcript item — after a
    // run ends a summary/failure/stopped row trails the group, and keying on the last item
    // would leave the finished run's avatar stuck on idle instead of happy/concerned/offline.
    val liveGroupKey = transcript.filterIsInstance<TranscriptItem.AssistantGroup>().lastOrNull()?.key
    val showWelcome = messages.isEmpty() && !running && sendState is SendState.Idle
    val alertLineVisible = !running && pendingCards.isNotEmpty() && !showWelcome
    // The active run state (R2-01): the open session's run, present from the instant a
    // send is requested (ACKNOWLEDGED) until the run finishes. Since the run-strip loop
    // (2026-12-19) it feeds the composer's display-only RunStrip (which dissolved the
    // run card), the alert-mascot hand-off and sentinel-placeholder suppression below.
    val runStates by runs.states.collectAsState()
    val runCard = remember(runStates, sessionId) { runs.cardFor(sessionId) }
    // Conditional presence of the strip inside the composer card — keys the
    // composer-height viewport effects (the same role an appearing attachments FlowRow
    // plays through viewportEnd); RunState changes every event, presence does not.
    val stripVisible = runCard != null
    // R2-04 (APPR-02): approvals that belong to THIS chat surface above the composer.
    // A card belongs here when its run matches the open session's run (kept even after
    // the card finished — the 80-second window outlives the run row) or when its
    // provenance is unknown (blank run id — desktop-origin asks still deserve a decision
    // surface; everything else stays reachable via the Needs-you pill and the tab).
    val sessionRunId = runStates[sessionId]?.runId.orEmpty()
    val sessionCards = remember(pendingCards, sessionRunId) {
        pendingCards.filter { it.runId.isBlank() || it.runId == sessionRunId }
    }
    // V-14 (docs/VAULT_PLAN.md §8): the same session-scoping for pending vault captures —
    // a request whose run belongs to the open conversation pins the compact capture card
    // above the composer; the rest stay reachable via the pill and the Vault screen's
    // requests list. (`vaultPending` itself is collected up with the ask-run-ids above.)
    val sessionRequests = remember(vaultPending, sessionRunId) {
        vaultPending.filter { it.runId.isBlank() || it.runId == sessionRunId }
    }
    // The decision sheet behind the Needs-you pill lists EVERY pending card, not just
    // this session's (plan §3.3: one place with all of them). The capture sheet (V-14)
    // is the same pill's fallback surface: when only vault captures pend, the pill opens
    // THAT instead of an empty decisions list.
    var decisionsOpen by remember { mutableStateOf(false) }
    var captureOpen by remember { mutableStateOf(false) }
    var alwaysTarget by remember { mutableStateOf<ApprovalUi?>(null) }
    var pauseMenuOpen by remember { mutableStateOf(false) }
    var pauseConfirmOpen by remember { mutableStateOf(false) }
    // One chat-side decision in flight at a time — a double tap must not post twice
    // (same rule as the Approvals tab's `deciding` guard); buttons disable while true.
    var decidingChat by remember { mutableStateOf(false) }
    // The compact card's countdown + 80-second wording need a clock that ticks.
    var approvalNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            approvalNowMs = System.currentTimeMillis()
        }
    }

    // Follow the end of the transcript only while the owner is at the end. Stop following when
    // they scroll up to read; resume when they return. Evaluated when a scroll settles, so a
    // delta that arrives mid-drag never flips it. The initial value is skipped: before the first
    // scroll it only reflects wherever the list happened to start.
    // F-31: `follow` AND the reading position survive a tab switch — rememberSaveable
    // inside the shell's SaveableStateProvider restores both when the owner comes back.
    var follow by rememberSaveable { mutableStateOf(true) }
    val restoredFirstVisible = rememberSaveable { mutableIntStateOf(-1) }
    LaunchedEffect(sessionId) {
        // Coming back to a transcript the owner was reading: land on the same first
        // visible item (sprint-1 "exact pixel" bar), then retire the saved position.
        val saved = restoredFirstVisible.intValue
        if (saved >= 0 && listState.layoutInfo.totalItemsCount > saved) {
            listState.scrollToItem(saved)
            restoredFirstVisible.intValue = -1
        }
    }
    androidx.compose.runtime.DisposableEffect(listState) {
        onDispose {
            val info = listState.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull()
            if (first != null) restoredFirstVisible.intValue = first.index
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .drop(1)
            .filter { !it }
            .collect {
                val info = listState.layoutInfo
                if (info.totalItemsCount == 0) return@collect
                val last = info.visibleItemsInfo.lastOrNull()
                val slack = with(density) { 64.dp.roundToPx() }
                // "At the end" includes having the last message in view with only the small
                // working row still below it.
                follow = last != null && last.index >= info.totalItemsCount - 2 &&
                    last.offset + last.size <= info.viewportEndOffset + slack
            }
    }

    fun fetchModels() {
        scope.launch {
            try {
                // R1-04: pure parser; one row per model, with a concrete default whenever
                // no explicit pick is stored yet (Automatic is gone).
                val catalog = withContext(Dispatchers.IO) { parseModelCatalog(api.request("/models")) }
                chat.applyModelCatalog(catalog)
                modelsError = ""
            } catch (throwable: Exception) {
                modelsError = throwable.message ?: "could not load models"
            }
        }
    }

    // Refetch every time the dropdown opens (mirrors the desktop's onOpen refetch) —
    // a first-try failure at composition time must never leave an empty picker.
    LaunchedEffect(modelsOpen) {
        if (modelsOpen || models.isEmpty()) fetchModels()
    }

    /**
     * CU-04 lazy history (D-CU-12): one `GET /runs/:id` per unknown runId, on IO. The store
     * parses the persisted `reasoning.delta` rows (pure [parseThinkingHistory]) into the
     * in-memory buffer and records the probe either way, so a runId with no reasoning — or
     * a dead runId — never retries. Blank runIds never fetch; the in-flight set keeps a
     * chip probe and a sheet open from racing into two concurrent fetches for one runId.
     */
    val thinkingFetchInFlight = remember { mutableSetOf<String>() }
    fun fetchThinkingHistory(runId: String) {
        if (runId.isBlank() || chat.isThinkingProbed(runId) || !thinkingFetchInFlight.add(runId)) return
        scope.launch {
            val body = runCatching {
                withContext(Dispatchers.IO) { api.request("/runs/$runId") }
            }.getOrNull()
            chat.onThinkingProbed(runId, body)
            thinkingFetchInFlight.remove(runId)
        }
    }

    /**
     * CU-10 lazy classification (§5.1): one `GET /runs/<id>/classification` per DUE runId,
     * on IO — the same shape as [fetchThinkingHistory] (screen owns api + scope; the store
     * owns state, parsing and dedupe). The store's claim/epoch gate decides "due"; any
     * failure (exception, non-2xx → null body) publishes Unavailable and every row stays
     * visible (D-AC-1: never hide on failure), retrying on the next chat open, run
     * finish or reconnect.
     */
    fun requestClassification(runId: String) {
        if (!chat.claimClassification(runId)) return
        scope.launch {
            try {
                val body = runCatching {
                    withContext(Dispatchers.IO) { api.request("/runs/$runId/classification") }
                }.getOrNull()
                chat.onClassification(runId, body)
            } finally {
                chat.releaseClassification(runId)
            }
        }
    }

    // CU-10 retry trigger (3): an SSE reconnect resets every Unavailable run to absent —
    // one attempt per reconnect. classifyRound re-drives the closed groups' fetch effects
    // below (§5.3 "reconnects re-drive it"); the claim gate keeps it to one fetch per run.
    var classifyRound by remember { mutableIntStateOf(0) }
    LaunchedEffect(conn.live) {
        if (conn.live) {
            chat.onReconnected()
            classifyRound += 1
        }
    }

    fun displayName(uri: Uri): String =
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && index >= 0) cursor.getString(index) else null
            }
        }.getOrNull() ?: "file-${System.currentTimeMillis()}.bin"

    /** The picked file's size from the provider (OpenableColumns.SIZE); 0 when unknown. */
    fun fileSize(uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
            if (cursor.moveToFirst() && index >= 0 && !cursor.isNull(index)) cursor.getLong(index) else 0L
        } ?: 0L
    }.getOrDefault(0L)

    /**
     * F-24: pick → chip (UPLOADING) → stream to the laptop → READY (or FAILED). The plan's
     * limits (8 files / 25 MB) are checked BEFORE any bytes move — over the limit is a
     * toast, never a request.
     */
    fun uploadAttachment(uri: Uri, fallbackName: String) {
        scope.launch {
            var key = ""
            try {
                val name = withContext(Dispatchers.IO) { displayName(uri) }.ifBlank { fallbackName }
                val size = withContext(Dispatchers.IO) { fileSize(uri) }
                val over = attachmentLimitReason(chat.attachments.value.size, size)
                if (over != null) {
                    onToast(over)
                    return@launch
                }
                key = chat.addUploadingAttachment(name, size, uri.toString())
                uploading = true
                val result = withContext(Dispatchers.IO) {
                    api.uploadStreaming(name, size) { context.contentResolver.openInputStream(uri) }
                }
                chat.markAttachmentReady(key, result.optText("uploadId"))
                onToast("Attached $name")
            } catch (throwable: Exception) {
                onToast(throwable.message ?: "upload failed")
                if (key.isNotEmpty()) chat.markAttachmentFailed(key)
            } finally {
                uploading = false
            }
        }
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { uploadAttachment(it, "photo.jpg") }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { uploadAttachment(it, "document.bin") }
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) cameraUri?.let { uploadAttachment(it, "camera-${System.currentTimeMillis()}.jpg") }
    }

    /**
     * R3-07 / MB-2: load the enriched bot list and the active bot's sessions. The stored
     * choice wins when the bot still exists; otherwise (fresh pairing, bot removed) the
     * laptop's first bot is adopted and remembered — sessions stay filtered by botId.
     */
    fun refreshBotsAndSessions() {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val list = if (botsStore != null) {
                        botsStore.refresh(api)
                    } else {
                        val parsed = com.botbuddy.mobile.data.parseBotSummaries(api.request("/bots"))
                        fallbackBots.value = parsed
                        parsed
                    }
                    val ids = list.map { it.id }.filter { it.isNotBlank() }
                    val active = resolveActiveBotId(ids, store.activeBotId)
                    if (active.isNotEmpty()) {
                        store.activeBotId = active
                        if (botsStore != null) botsStore.setActiveBotId(active) else fallbackActiveBot.value = active
                        chat.loadSessions(api.request("/sessions?botId=$active"))
                    }
                }
            }
        }
    }

    // The drawer needs the list on first composition too, and whenever the active bot changes.
    LaunchedEffect(Unit) { refreshBotsAndSessions() }
    LaunchedEffect(currentBotId) {
        if (currentBotId.isNotEmpty()) {
            runCatching {
                withContext(Dispatchers.IO) {
                    chat.loadSessions(api.request("/sessions?botId=$currentBotId"))
                }
            }
        }
    }

    // The laptop owns message truth; refresh whenever a run ends (and on entry). The tick,
    // not just the `running` flip, is the trigger: when run.started was missed (SSE gap, a
    // process opened mid-run) `running` never went true, so a flip-keyed effect never fired
    // and the transcript sat with pending rows until the chat was reopened (2026-12-19 fix).
    val runFinishedTick by chat.runFinishedTick.collectAsState()
    LaunchedEffect(running, runFinishedTick) {
        if (!running) {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val sid = chat.sessionId.value
                    if (sid.isNotEmpty()) chat.loadMessages(sid, api.request("/messages?sessionId=$sid"))
                    refreshBotsAndSessions()
                }
            }
        }
    }

    // WORK-08 sibling: settle THIS chat against the laptop on entry and on every (re)connect —
    // pending rows whose run finished (or is still running) while the link was down are
    // reconciled from GET /runs/:id, so the transcript, strip and outcome follow the host's
    // truth even before the link's next event. The store early-returns when nothing pends.
    LaunchedEffect(sessionId, conn.live) {
        if (conn.live && sessionId.isNotBlank()) onReconcileSession(sessionId)
    }

    // A fresh process starts with an empty chat: reopen the conversation the owner left off in.
    LaunchedEffect(Unit) {
        val last = store.lastSessionId
        if (chat.sessionId.value.isEmpty() && last.isNotEmpty()) {
            runCatching {
                withContext(Dispatchers.IO) { chat.loadMessages(last, api.request("/messages?sessionId=$last")) }
            }
        }
    }

    // Sync activeBotId when opening any session whose bot_id is known (sessions list or bot summaries).
    LaunchedEffect(sessionId, sessions, botSummaries) {
        if (sessionId.isBlank()) return@LaunchedEffect
        val ownerBotId = sessions.firstOrNull { it.id == sessionId }?.botId?.ifBlank { null }
            ?: botSummaries.firstOrNull { it.lastChat?.sessionId == sessionId }?.id
        if (!ownerBotId.isNullOrBlank() && ownerBotId != store.activeBotId) {
            store.activeBotId = ownerBotId
            if (botsStore != null) botsStore.setActiveBotId(ownerBotId) else fallbackActiveBot.value = ownerBotId
        }
    }

    fun openSession(id: String) {
        follow = true
        chat.resetPermissionForChat()
        val ownerBotId = sessions.firstOrNull { it.id == id }?.botId?.ifBlank { null }
            ?: botSummaries.firstOrNull { it.lastChat?.sessionId == id }?.id
        if (!ownerBotId.isNullOrBlank()) {
            store.activeBotId = ownerBotId
            if (botsStore != null) botsStore.setActiveBotId(ownerBotId) else fallbackActiveBot.value = ownerBotId
        }
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { chat.loadMessages(id, api.request("/messages?sessionId=$id")) }
            }
        }
    }

    // Keep the true end of the list in view: while a run is active that is the working row
    // (the item after the last message), otherwise the last message. The second scroll pins
    // the end of that item to the bottom of the viewport, so a streaming reply shows its
    // newest line instead of freezing on its first screen.
    // F-07: the viewport end is part of the key — when the run ends the composer shrinks
    // back to one line, the list grows, and WITHOUT this key nothing re-followed (the
    // "✓ Done" row ended up just below the fold). The dissolved run card adds no list item
    // any more (run-strip loop, 2026-12-19); the strip's conditional presence keys the
    // composer-height re-follow the same way the attachments FlowRow's height change is
    // felt through viewportEnd.
    val viewportEnd by remember { derivedStateOf { listState.layoutInfo.viewportEndOffset } }
    LaunchedEffect(transcript.size, messages.lastOrNull()?.content?.length, sendState, stripVisible, follow, viewportEnd, showWelcome) {
        if (!follow || listState.isScrollInProgress) return@LaunchedEffect
        // F-27: the welcome opens at its TOP — the mascot and greeting are the point of
        // the screen, and pinning an empty list's end scrolled them off the first frame.
        if (showWelcome) {
            listState.scrollToItem(0)
            return@LaunchedEffect
        }
        val pendingVisible = sendState !is SendState.Idle
        val trailing = (if (pendingVisible) 1 else 0) +
            (if (alertLineVisible) 1 else 0) +
            (if (showWelcome) 1 else 0) +
            // Buddy's notify lines are transcript items rendered after the messages.
            notices.size
        val total = transcript.size + trailing
        if (total == 0) return@LaunchedEffect
        val lastIndex = total - 1
        listState.scrollToItem(lastIndex)
        // On a freshly composed list the scroll request is queued until the first layout.
        if (listState.layoutInfo.visibleItemsInfo.isEmpty()) withFrameNanos { }
        val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()
        if (last != null && last.index == lastIndex) listState.scrollBy(last.size.toFloat())
    }

    // F-07: the frame the run strip turns absent (run finished → runCard flips to null)
    // the composer is still shrinking on the next layout pass — re-pin the end once the
    // frames land, so the "✓ Done" row is visible without a manual scroll. Keyed on the
    // strip's conditional presence, not the RunState object: only appear/disappear changes
    // composer height, and idle scroll behaviour is untouched.
    LaunchedEffect(stripVisible, follow, showWelcome) {
        if (!stripVisible && follow && transcript.isNotEmpty() && !showWelcome) {
            withFrameNanos { }
            withFrameNanos { }
            if (!listState.isScrollInProgress) {
                val total = listState.layoutInfo.totalItemsCount
                if (total > 0) listState.scrollToItem(total - 1)
            }
        }
    }

    // One POST for send and retry alike; the send machine holds the state either way.
    // F-01: `sendSession` is the session id captured AT SEND TIME — the instant card is
    // keyed by it, and it stays the card's key for the whole POST. Reading the live
    // `sessionId` after the await races `run.started` (which switches the open session the
    // moment it arrives) and left orphan acknowledged cards behind a new chat.
    fun postMessage(text: String, interrupt: Boolean, sendSession: String) {
        scope.launch {
            try {
                val sendBotId = currentBotId
                    .ifBlank { store.activeBotId }
                    .ifBlank { botSummaries.firstOrNull()?.id.orEmpty() }
                if (sendBotId.isEmpty()) {
                    runs.onSendAbandoned(sendSession)
                    chat.onSendFailed("Bots are still loading — reconnect and tap to retry")
                    onToast("Bots are still loading from your laptop — please wait a moment and retry")
                    refreshBotsAndSessions()
                    return@launch
                }
                val body = JSONObject()
                    .put("text", text)
                    // CRITICAL (MB-2): always send botId so specialist chats never fall back to primary.
                    .put("botId", sendBotId)
                if (sendSession.isNotEmpty()) body.put("sessionId", sendSession)
                if (modelRef.isNotEmpty()) body.put("model", modelRef)
                else {
                    // Explicit selection is required before send; this is only a guard.
                    onToast("Choose a model before sending")
                    runs.onSendAbandoned(sendSession)
                    chat.onSendFailed("Choose a model before sending")
                    return@launch
                }
                if (interrupt) body.put("interrupt", true)
                // Full Access rides on every message until the user switches the chip back.
                // A queued send keeps the intent on the message row and the host elevates
                // the drained run; payments and hard safety limits still apply.
                if (elevated) body.put("elevated", true)
                if (attachments.isNotEmpty()) {
                    val array = JSONArray()
                    // F-24: only READY uploads ride the send — a still-uploading or failed
                    // chip is not on the laptop yet and must not block the message.
                    attachments.filter { it.state == AttachmentState.READY }.forEach { attachment ->
                        array.put(JSONObject().put("uploadId", attachment.uploadId).put("name", attachment.name))
                    }
                    if (array.length() > 0) body.put("attachments", array)
                }
                val result = withContext(Dispatchers.IO) { JSONObject(api.request("/chat", "POST", body)) }
                val queued = result.optBoolean("queued")
                chat.onPosted(queued)
                if (queued) {
                    // The host parked the message behind the active run (same bot or another
                    // bot under D-MB-11 global serialization) — clear the acknowledged card
                    // and adopt the newly created session so the queued bubble confirms.
                    runs.onSendAbandoned(sendSession)
                    val queuedSession = result.optText("sessionId").ifEmpty { sendSession }
                    if (queuedSession.isNotEmpty()) {
                        chat.selectSession(queuedSession)
                        runCatching {
                            withContext(Dispatchers.IO) {
                                chat.loadMessages(queuedSession, api.request("/messages?sessionId=$queuedSession"))
                            }
                        }
                    }
                    val otherBotId = result.optText("activeBotId")
                    val otherBotName = result.optText("activeBotName")
                    val behindAnotherBot = otherBotId.isNotBlank() && otherBotId != sendBotId && otherBotName.isNotBlank()
                    onToast(
                        if (behindAnotherBot) "Queued — $activeBotName starts after $otherBotName finishes"
                        else "Queued — $activeBotName answers after the current step",
                    )
                } else {
                    val newSession = result.optText("sessionId").ifEmpty { sendSession }
                    chat.selectSession(newSession)
                    // The card's acknowledged state was keyed by the session at send time; a
                    // brand-new chat now has its real id, so the card moves with it. The
                    // store itself refuses to overwrite a card `run.started` already claimed.
                    runs.adoptSession(sendSession, chat.sessionId.value)
                    // Confirm immediately (don't wait for the run to end): the fresh
                    // /messages copy carries the user row and retires the pending bubble.
                    val sid = chat.sessionId.value
                    if (sid.isNotEmpty()) {
                        runCatching {
                            withContext(Dispatchers.IO) { chat.loadMessages(sid, api.request("/messages?sessionId=$sid")) }
                        }
                    }
                }
            } catch (throwable: Exception) {
                // The text stays on screen as "Not sent · Tap to retry" — never auto-retry.
                // No run will start either, so the acknowledged card goes with the failure.
                runs.onSendAbandoned(sendSession)
                chat.onSendFailed(throwable.message ?: "send failed")
            }
        }
    }

    /** R3-07 (HW-2): rename a conversation from the drawer; the laptop persists the title. */
    fun renameSession(id: String, title: String) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    api.request("/sessions/$id", "PATCH", JSONObject().put("title", title.trim()))
                }
            }.onSuccess {
                onToast("Renamed")
                refreshBotsAndSessions()
            }.onFailure { onToast(it.message ?: "rename failed") }
        }
    }

    /**
     * R3-07 (HW-2): delete a conversation — messages and the session go on the laptop
     * (the host cascades). If it was the open chat, the composer resets to New chat.
     */
    fun deleteSession(id: String) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { api.request("/sessions/$id", "DELETE") }
            }.onSuccess {
                onToast("Chat deleted")
                if (id == chat.sessionId.value) {
                    chat.newChat()
                    follow = true
                }
                refreshBotsAndSessions()
            }.onFailure { onToast(it.message ?: "delete failed") }
        }
    }

    /** R3-07 / MB-2: switch the bot the phone drives — keep the explicit model, open a fresh chat. */
    fun switchBot(id: String) {
        store.activeBotId = id
        if (botsStore != null) botsStore.setActiveBotId(id) else fallbackActiveBot.value = id
        chat.newChat()
        follow = true
        refreshBotsAndSessions()
    }

    /** The single send path: composer sends, retries and failure-row retries (suggestion
     * cards fill the composer instead — desktop parity, so they never call this). */
    fun sendText(text: String, interrupt: Boolean = false) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || chat.sendState.value is SendState.InFlight) return
        // Instant acknowledgment (WORK-03): the text becomes the pending bubble before any I/O,
        // so a slow or broken link still shows the send (COMP-06). Also retires the last
        // run's outcome row — a failed run's CONCERNED face lasts until the next message.
        chat.onSendRequested(trimmed)
        // R2-01: the run strip appears on the same instant — before run.started arrives
        // (acceptance check 1). The store skips this itself when a run is already active
        // (a send while Buddy works is queued, never a new acknowledged card).
        // F-01: capture the session id NOW — this is the key the instant card lives under
        // for the whole POST, even if run.started switches the open chat mid-flight.
        val sendSession = sessionId
        runs.onSendRequested(sendSession)
        follow = true
        postMessage(trimmed, interrupt, sendSession)
    }

    fun doSend(interrupt: Boolean) {
        val text = composer.trim()
        if (text.isEmpty() || chat.sendState.value is SendState.InFlight) return
        setComposer("")
        sendText(text, interrupt)
    }

    /**
     * F-05 (amended 2026-12-19, run-strip loop): THE one Stop now lives on the composer's
     * morphing Send↔Stop button (the dissolved run card's pill is gone). It cancels THIS
     * run by id; cancel-all remains only as the fallback for a run state that has no id
     * yet (the acknowledged gap). A second run in another chat must keep running. It is
     * an independent wire — usable while a send POST is InFlight and with a blank draft.
     */
    fun stopRun() {
        val runId = runCard?.runId.orEmpty()
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    if (runId.isNotBlank()) {
                        api.request("/runs/$runId/cancel", "POST")
                    } else {
                        api.request("/runs/cancel-all", "POST")
                    }
                }
            }
            chat.stopLocalRun()
            runs.onStoppedLocally(sessionId)
        }
    }

    fun retryFailedSend() {
        val text = chat.retrySend() ?: return
        follow = true
        // A retry rides the CURRENT session (the failed send's chat is the open one).
        postMessage(text, interrupt = false, sendSession = chat.sessionId.value)
    }

    /**
     * R2-04: deciding from the chat (compact card, decision sheet) posts the same
     * decision the Approvals tab does, and mirrors it into the store's trail right
     * away — the SSE `approval.decided` that follows is merged, not duplicated.
     */
    fun decideFromChat(id: String, decision: String, scopeValue: String = "once") {
        if (decidingChat) return
        decidingChat = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    api.request(
                        "/approvals/$id/decide",
                        "POST",
                        JSONObject().put("decision", decision).put("scope", scopeValue),
                    )
                }
                approvals.onDecidedLocally(id, decision)
                onToast(if (decision == "allow") "Allowed ($scopeValue)" else "Denied")
            } catch (throwable: Exception) {
                onToast(throwable.message ?: "decision failed")
            } finally {
                decidingChat = false
            }
        }
    }

    /** R2-05 (STAT-02): the phone's equivalent of the desktop kill switch. */
    fun pauseEverything() {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    api.request("/runs/cancel-all", "POST")
                    api.request("/autonomy/pause", "POST", JSONObject().put("paused", true))
                }
                chat.autonomyPaused.value = true
                onToast("Everything paused on the laptop")
            } catch (throwable: Exception) {
                onToast(throwable.message ?: "pause failed")
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Session bar — the chevron keeps the title from reading like a user message (SESS-05).
        // One row with the plan's pill slot: Needs-you pill (R2-04) + the ⋮ overflow
        // (R2-05 "Pause all Buddy's work", the phone's kill-switch equivalent). Sprint 8
        // (R3-01, plan §5.4) adds Buddy in the 20 dp top-bar slot — a still frame wearing
        // the chat's live mood; the one ANIMATED mascot stays the group avatar / run strip.
        // F-04: the title gets weight(1f) + one line with an ellipsis so a long name can
        // never extend under the ⋮ button, and the ⋮ is a full 48 dp IconButton — a 40-
        // character title used to bury the overflow so its taps opened the chat drawer.
        // F-05 (amended 2026-12-19, run-strip loop): the session bar has NO Stop — the
        // composer's morphing Send↔Stop button owns Stop now (one visible control, one
        // meaning), superseding the sprint-6 run-card placement; the ⋮ entry keeps the
        // global pause meaning.
        val view = LocalView.current
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BotAvatar(
                api = api,
                bot = activeBot,
                mood = liveMood,
                size = 28.dp,
                animated = false,
                contentDescription = "Current bot: $activeBotName. Open all bots",
                onClick = onOpenBots,
            )
            Spacer(Modifier.width(8.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { sessionsOpen = true }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .semantics {
                        contentDescription = "$activeBotName · ${sessions.firstOrNull { it.id == sessionId }?.title?.ifBlank { "This chat" } ?: "New chat"}. Opens chats drawer"
                    },
            ) {
                Text(
                    activeBotName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    (sessions.firstOrNull { it.id == sessionId }?.title?.ifBlank { "This chat" } ?: "New chat") + " ⌄",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            // V-14: the pill's count merges approvals + pending vault captures; the tap
            // opens the decision sheet, falling back to the capture sheet when only
            // vault requests pend.
            NeedsYouPill(
                pendingCount = needsYouCount(pendingCards.size, vaultPending.size),
                loud = pendingCards.any { isHighStakes(it.actionClass) },
                onOpen = {
                    if (pendingCards.isEmpty() && vaultPending.isNotEmpty()) captureOpen = true
                    else decisionsOpen = true
                },
            )
            // F-30: unfinished runs in ANY chat — the pill's tap lands on Tasks.
            val (runningCount, onOpenTasks) = LocalRunningRuns.current
            RunningPill(runningCount, onOpenTasks)
            if (currentBotId.isNotEmpty()) {
                IconButton(
                    onClick = { onOpenBotSettings(currentBotId) },
                    modifier = Modifier.size(44.dp).semantics { contentDescription = "$activeBotName settings" },
                ) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Box {
                IconButton(
                    onClick = { pauseMenuOpen = true },
                    modifier = Modifier.size(44.dp).semantics { contentDescription = "More options" },
                ) { Text("⋮") }
                DropdownMenu(expanded = pauseMenuOpen, onDismissRequest = { pauseMenuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("All bots") },
                        onClick = {
                            pauseMenuOpen = false
                            onOpenBots()
                        },
                    )
                    if (currentBotId.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text("Bot settings") },
                            onClick = {
                                pauseMenuOpen = false
                                onOpenBotSettings(currentBotId)
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Pause all Buddy's work") },
                        onClick = {
                            pauseMenuOpen = false
                            pauseConfirmOpen = true
                        },
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
            state = listState,
            // 16 dp between transcript items; groups space their own segments at 4 dp.
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Welcome (CHAT-10 / MB-2): bot-specific mascot, name, tagline, suggestions, recent chats.
            if (showWelcome) {
                item(key = "welcome") {
                    WelcomeBlock(
                        api = api,
                        activeBot = activeBot,
                        sessions = sessions,
                        linkLive = conn.live,
                        // Desktop parity: a suggestion FILLS the composer, it does not send —
                        // a stray tap must not launch a long run (sprint-4 verification).
                        onSuggestion = { text -> setComposer(text) },
                        onOpenSession = ::openSession,
                    )
                }
            }
            items(transcript, key = { it.key }) { item ->
                when (item) {
                    is TranscriptItem.DateSeparator -> DateSeparatorRow(item.label)
                    is TranscriptItem.UserMessage -> UserBubble(item.message, onToast = onToast)
                    is TranscriptItem.AssistantGroup -> {
                        val live = item.key == liveGroupKey
                        // CU-12 (D-AC-5): the ask-focus layout is derived per render from the
                        // group's VISIBLE rows — a choice fence in any answer row (or a
                        // pending ask for this run's id) lifts the choice widget below the
                        // visible rows as the focus; only progress rows ever collapse. Live
                        // groups never collapse and never lift.
                        val askFocus = !item.isLive && isAskEndingGroup(item, askRunIds)
                        // CU-04: the live "Thinking…" bubble rides the group whose run is
                        // streaming reasoning; the finished chip uses the probe rule (§5.3).
                        val thinkingBuffer = thinkingBuffers[item.runId].orEmpty()
                        AssistantGroupRow(
                            group = item,
                            activeBot = activeBot,
                            mood = if (live) liveMood else Mood.IDLE,
                            // When Buddy's spoken alert line is up, THAT avatar carries the
                            // entrance bounce — otherwise the group avatar and the line's
                            // mascot would both bounce on a pending decision. With the run
                            // strip up, the strip's mascot is the live one instead (single-
                            // animated-mascot rule, sprint 3).
                            animated = live && !alertLineVisible && runCard == null,
                            // Tool chips belong to the latest reply group — ChatStore keeps the
                            // most recent run's calls until the next run starts (R1-09).
                            tools = if (live) toolCalls else emptyList(),
                            // F-32: the run strip narrates — the sentinel row stays hidden.
                            suppressPlaceholder = live && runCard != null,
                            askFocus = askFocus,
                            thinkingActive = item.isLive && item.runId == thinkingLiveRunId,
                            thinkingPreview = if (item.isLive) latestSentencePreview(thinkingBuffer) else "",
                            thinkingChip = !item.isLive &&
                                thinkingChipVisible(thinkingBuffer, item.runId, thinkingProbed),
                            onOpenThinking = { thinkingOpen = item.runId },
                            onProbeThinking = { fetchThinkingHistory(item.runId) },
                            // CU-11 fetch hook (§5.3): closed groups lazily ask the host for
                            // their label set; classifyRound re-drives after a reconnect.
                            onClassify = { requestClassification(item.runId) },
                            classifyRound = classifyRound,
                            onWidgetSend = { text -> setComposer(text); doSend(interrupt = true) },
                            onOpenFile = { previewPath = it },
                            onToast = onToast,
                            api = api,
                            online = conn.live,
                        )
                    }
                    is TranscriptItem.RunSummaryRow -> RunSummaryRowView(item)
                    is TranscriptItem.FailureRow -> FailureRowView(
                        error = item.error,
                        retryText = item.retryText,
                        onRetry = { sendText(item.retryText) },
                    )
                    is TranscriptItem.StoppedRow -> StoppedRowView()
                }
            }
            // Buddy's own updates (CHAT-13, R1-07): SSE `notify` text as a muted centred
            // row at the transcript's end. Memory-only — a reload drops them with the deltas.
            items(notices, key = { it.id }) { notice -> NoticeRow(notice) }
            // A decision waiting while nothing runs: Buddy's line beside its alert face,
            // tapping it opens the Approvals tab (plan §4.1).
            if (alertLineVisible) {
                item(key = "alert-line") {
                    AlertLine(pendingCards.first(), onOpen = onOpenApprovals)
                }
            }
            // The optimistic send bubble lives below the transcript (never inside `messages`,
            // so the server copy cannot duplicate it); it leaves once /messages confirms.
            if (sendState !is SendState.Idle) {
                item(key = "pending-send") { PendingSendBubble(sendState, onRetry = ::retryFailedSend) }
            }
            // The live run card was the last LazyColumn item (R2-01). The run-strip loop
            // (owner-directed 2026-12-19) dissolved it: the transcript keeps only the
            // streamed live rows, and the status now rides the composer's RunStrip below.
        }

        // R0-06: while the owner reads up-screen, a tap jumps back down without stealing the scroll.
        if (!follow && messages.isNotEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .clickable { follow = true }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp)
                        .semantics { contentDescription = "Jump to the newest messages" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "↓ New messages",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }

        // R2-04 (APPR-02): the decision surface inside the chat — a compact card for the
        // open conversation's pending approval, right above the composer, so a run
        // blocked on a decision never looks hung. `details ▸` opens the full decision
        // sheet (every pending card, full facts, raw arguments, always-flow).
        if (sessionCards.isNotEmpty()) {
            val topCard = sessionCards.first()
            CompactApprovalCard(
                approval = topCard,
                enabled = !decidingChat,
                nowMs = approvalNowMs,
                onAllow = { decideFromChat(topCard.id, "allow") },
                onDeny = { decideFromChat(topCard.id, "deny") },
                onDetails = { decisionsOpen = true },
                api = api,
                bot = botSummaries.firstOrNull { it.id == topCard.botId } ?: activeBot,
            )
        }

        // V-14: the capture card for this session's pending vault requests — same pinned
        // slot, tap opens the capture sheet (metadata only; the values are typed there).
        if (sessionRequests.isNotEmpty()) {
            CompactVaultRequestCard(
                request = sessionRequests.first(),
                nowMs = approvalNowMs,
                onOpen = { captureOpen = true },
            )
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.padding(8.dp)) {
            Column(modifier = Modifier.padding(8.dp)) {
                // The display-only run strip (run-strip loop, 2026-12-19): FIRST child inside
                // the composer card, above the input row. Guarded by the same runCard state
                // the dissolved run-card LazyColumn item used; its 10 dp headroom is inside
                // its own layout height, so nothing above (the pinned approval/vault cards,
                // AC-CU-3) is ever overlapped. The strip rides the shell's imePadding.
                if (runCard != null) {
                    RunStrip(
                        state = runCard,
                        pendingDecisions = pendingCards.size,
                        linkLive = conn.live,
                        api = api,
                        activeBot = activeBot,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                if (attachments.isNotEmpty()) {
                    // Wraps instead of overflowing: several attachments must stay visible (R0-12).
                    // F-24: each chip = type icon or image thumbnail + name + size + state, and
                    // an × — a wrong attach is REMOVED, not sent.
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        attachments.forEach { attachment ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                if (attachment.isImage && attachment.localUri.isNotEmpty()) {
                                    coil.compose.AsyncImage(
                                        model = attachment.localUri,
                                        contentDescription = null,
                                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .padding(end = 0.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                } else {
                                    Text(
                                        attachmentGlyph(attachment.name),
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(end = 4.dp),
                                    )
                                }
                                Text(
                                    attachment.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                    maxLines = 1,
                                    modifier = Modifier.padding(end = 2.dp),
                                )
                                formatFileSize(attachment.sizeBytes).takeIf { it.isNotEmpty() }?.let { size ->
                                    Text(
                                        size,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(end = 2.dp),
                                    )
                                }
                                when (attachment.state) {
                                    AttachmentState.UPLOADING -> Text(
                                        "⟳",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.padding(end = 2.dp),
                                    )
                                    AttachmentState.FAILED -> Text(
                                        "✗",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.padding(end = 2.dp),
                                    )
                                    AttachmentState.READY -> Unit
                                }
                                Text(
                                    "×",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { chat.removeAttachment(attachment.key) }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                        .semantics { contentDescription = "Remove attachment ${attachment.name}" },
                                )
                            }
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    OutlinedTextField(
                        value = composer,
                        onValueChange = { setComposer(it) },
                        // F-25 (amended 2026-12-19, run-strip loop): keyboard enter now
                        // INSERTS A NEWLINE — ImeAction.Default on a multi-line field
                        // (singleLine = false, maxLines = 5) makes the keyboard's enter
                        // key a newline, so sending happens only via the morphing send
                        // button / "Send now"; the old ↵ chip button is retired.
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            imeAction = androidx.compose.ui.text.input.ImeAction.Default,
                        ),
                        modifier = Modifier.weight(1f),
                        // Queue semantics (run-strip loop, 2026-12-19): the trailing button
                        // morphs Send↔Stop — a blank draft during a run shows Stop (F-05:
                        // the composer owns Stop now), typing morphs it back to Send, which
                        // queues behind the current step.
                        // F-07: the placeholder stays ONE line in every state — the wrapped
                        // two-liner grew the field from 56 px to 80 px mid-run and un-followed
                        // the transcript end when the run finished.
                        placeholder = {
                            Text(
                                if (running) "Queue a message…" else "Message $activeBotName…",
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        },
                        minLines = 1,
                        maxLines = 5,
                    )
                    Spacer(Modifier.width(8.dp))
                    // F-06: "Send now" lives IN the composer row — the horizontally scrolling
                    // options row ends at "Auto Review" at 320 dp, leaving the steering
                    // control off-screen mid-run.
                    if (running) {
                        TextButton(
                            onClick = {
                                view.hapticSendTick()
                                doSend(interrupt = true)
                            },
                            enabled = composer.isNotBlank() && !sending && modelRef.isNotBlank(),
                        ) {
                            Text("Send now", maxLines = 1, softWrap = false)
                        }
                    }
                    // The morphing send button (run-strip loop, 2026-12-19): driven by the
                    // same `running` signal as the placeholder and "Send now" — Stop iff
                    // running && draft blank, else Send (SendStateMachine.composerButtonMode).
                    when (composerButtonMode(running = running, draftBlank = composer.isBlank())) {
                        ComposerButtonMode.Stop -> Button(
                            onClick = {
                                view.hapticStopFirm()
                                stopRun()
                            },
                            // Always enabled: cancel is an independent wire — it works
                            // during the ACKNOWLEDGED window (blank runId → cancel-all
                            // fallback inside stopRun()) and while a send is InFlight with
                            // a blank draft.
                            enabled = true,
                            modifier = Modifier.size(52.dp).semantics {
                                contentDescription = "Stop the run"
                            },
                            contentPadding = PaddingValues(0.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                        ) {
                            Icon(StopGlyph, contentDescription = null)
                        }
                        ComposerButtonMode.Send -> Button(
                            onClick = {
                                view.hapticSendTick()
                                doSend(interrupt = false)
                            },
                            enabled = composer.isNotBlank() && !sending && modelRef.isNotBlank(),
                            modifier = Modifier.size(52.dp).semantics {
                                contentDescription = if (running) "Queue message" else "Send message"
                            },
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            Icon(Icons.Default.Send, contentDescription = null)
                        }
                    }
                }
                // Scrolls sideways as one line: a control must never be squeezed to zero width
                // (that used to stretch this card to three times its height while a run was active).
                // Touch-target enforcement is scoped to this row: Material's 48 dp minimum made
                // the Model trigger bleed upward into the composer's tap zone (sprint-5 ISSUE-2).
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalMinimumInteractiveComponentSize provides 40.dp,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp).horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                    // Attach photo / camera shot / file — uploads straight to the laptop.
                    Box {
                        TextButton(onClick = { attachMenu = true }, enabled = !uploading) {
                            if (uploading) CircularProgressIndicator(modifier = Modifier.width(16.dp).height(16.dp), strokeWidth = 2.dp) else Icon(Icons.Default.Add, contentDescription = "Attach a photo, camera shot or file")
                        }
                        DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Photo from gallery") },
                                onClick = {
                                    attachMenu = false
                                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Camera capture") },
                                onClick = {
                                    attachMenu = false
                                    val temp = File(context.cacheDir, "camera-${System.currentTimeMillis()}.jpg")
                                    val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", temp)
                                    cameraUri = uri
                                    runCatching { cameraLauncher.launch(uri) }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("File or document") },
                                onClick = {
                                    attachMenu = false
                                    filePicker.launch(arrayOf("*/*"))
                                },
                            )
                        }
                    }
                    // F-25 (amended 2026-12-19, run-strip loop): the old ↵ newline chip is
                    // retired — keyboard enter inserts a newline directly now; sending is
                    // via the morphing send button / "Send now".
                    // Model picker (R1-04): the trigger opens the grouped bottom sheet below.
                    TextButton(onClick = { modelsOpen = true }) {
                        Text(
                            modelDisplayLabel(models, modelRef),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            // F-17: single line with an ellipsis at the largest font — the
                            // chip shrinks instead of pushing the whole row sideways forever.
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            softWrap = false,
                            // A11Y-02: state in words — which model is picked, and that the
                            // tap opens the picker, not that a model is applied right away.
                            modifier = Modifier
                                .widthIn(max = 170.dp)
                                .semantics {
                                    contentDescription =
                                        "Model: ${modelDisplayLabel(models, modelRef)}. Opens the model picker"
                                },
                        )
                    }
                    // R3-08 (COMP-07): the chip reflects the REAL elevation state and opens
                    // the picker below. Full Access is the default for every chat and stays
                    // on across messages until the user switches back to Auto Review.
                    TextButton(onClick = { permissionOpen = true }) {
                        Text(
                            if (elevated) "⚡ Full access" else "Auto Review",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (elevated) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                            // F-17: one line that ellipsizes, never clipped mid-glyph.
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            softWrap = false,
                            // A11Y-02: the permission STATE matters — say which mode is
                            // active in words, not via the ⚡ glyph or the colour alone.
                            modifier = Modifier
                                .widthIn(max = 150.dp)
                                .semantics {
                                    contentDescription = if (elevated) {
                                        "Permission mode: full access until changed. Tap to change"
                                    } else {
                                        "Permission mode: Auto Review. Tap to change"
                                    }
                                },
                        )
                    }
                    // F-06: "Send now" moved into the composer row above — it must never
                    // depend on the owner scrolling this row sideways to reach it.
                    }
                }
            }
        }

        previewPath?.let { path ->
            FilePreviewDialog(path = path, api = api, onDismiss = { previewPath = null }, botId = currentBotId)
        }

        // Chats drawer (R1-05, SESS-01): search + date groups + relative times, no cap.
        // Sprint 10 (R3-07) + MB-2: bot switcher with custom avatars and per-chat rename/delete.
        if (sessionsOpen) {
            ChatsDrawer(
                sessions = sessions,
                sessionId = sessionId,
                bots = botSummaries,
                activeBotId = currentBotId,
                api = api,
                onOpen = { id ->
                    sessionsOpen = false
                    openSession(id)
                },
                onNewChat = {
                    sessionsOpen = false
                    chat.newChat()
                    follow = true
                },
                onRename = ::renameSession,
                onDelete = ::deleteSession,
                onPickBot = { id ->
                    sessionsOpen = false
                    switchBot(id)
                },
                onDismiss = { sessionsOpen = false },
            )
        }

        // R3-08 permission picker: the chip is the summary, this sheet is the decision —
        // two clearly-worded modes and an explicit warning on the strong one (plan §4.3).
        if (permissionOpen) {
            ModalBottomSheet(onDismissRequest = { permissionOpen = false }) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding().imePadding()) {
                    Text(
                        "Permissions for this chat",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                    Spacer(Modifier.height(8.dp))
                    PermissionRow(
                        label = "Auto Review",
                        detail = "Sensitive actions ask you first",
                        selected = !elevated,
                        onClick = {
                            chat.setElevated(false)
                            permissionOpen = false
                        },
                    )
                    PermissionRow(
                        label = "Full access",
                        detail = "Stays on until you switch back. Payments, blocked tools, and safety blocks still apply",
                        selected = elevated,
                        warn = true,
                        onClick = {
                            chat.setElevated(true)
                            permissionOpen = false
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { permissionOpen = false }) { Text("Cancel") }
                }
            }
        }

        // Model sheet (R1-04, COMP-08): provider groups, search, and the effort slider.
        if (modelsOpen) {
            ModelSheet(
                models = models,
                modelRef = modelRef,
                modelsError = modelsError,
                onPick = { chat.selectModel(it) },
                onRetry = { fetchModels() },
                onDismiss = { modelsOpen = false },
            )
        }

        // CU-04 thinking sheet (D-CU-11): hosted ONCE at this stable composition point —
        // the same ISSUE-4 lesson as the full-screen image dialog above; a sheet living
        // inside a LazyColumn item died on poll/refetch recompositions. Raw monospace
        // text only — reasoning is untrusted model output and is never markdown-rendered.
        thinkingOpen?.let { runId ->
            ThinkingSheet(
                runId = runId,
                sessionTitle = sessions.firstOrNull { it.id == sessionId }?.title.orEmpty(),
                text = thinkingBuffers[runId].orEmpty(),
                probed = runId in thinkingProbed,
                onProbe = { fetchThinkingHistory(runId) },
                onDismiss = { thinkingOpen = null },
            )
        }

        // The decision sheet (R2-04, plan §4.4 route 2): every pending card with full
        // actions inline; the always-flow opens the hold-to-confirm dialog from here.
        if (decisionsOpen) {
            DecisionSheet(
                pending = pendingCards,
                enabled = !decidingChat,
                nowMs = approvalNowMs,
                onAllow = { approval -> decideFromChat(approval.id, "allow") },
                onDeny = { approval -> decideFromChat(approval.id, "deny") },
                onAlways = { approval ->
                    decisionsOpen = false
                    alwaysTarget = approval
                },
                onDismiss = { decisionsOpen = false },
                api = api,
                bots = botSummaries,
            )
        }

        // V-14: the capture sheet — the compact card's tap target and the session-bar
        // pill's fallback when only vault requests pend. Session requests first, then
        // any pending one (the rest stay listed on the Vault screen).
        if (captureOpen) {
            (sessionRequests.firstOrNull() ?: vaultPending.firstOrNull())?.let { target ->
                VaultCaptureSheet(
                    request = target,
                    api = api,
                    vaultRequests = vaultRequests,
                    onDismiss = { captureOpen = false },
                    onToast = onToast,
                )
            }
        }

        // "Always allow" stays a deliberate 600 ms hold no matter which surface opened it.
        alwaysTarget?.let { approval ->
            AlwaysAllowDialogV2(
                approval = approval,
                onHoldConfirmed = {
                    alwaysTarget = null
                    decideFromChat(approval.id, "allow", "always")
                },
                onDismiss = { alwaysTarget = null },
            )
        }

        // R2-05 (STAT-02): the pause confirmation states exactly what will stop.
        if (pauseConfirmOpen) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { pauseConfirmOpen = false },
                title = { Text("Pause all Buddy's work?") },
                text = { Text("Stops all runs and pauses autonomy on the laptop. Nothing new starts until you resume.") },
                confirmButton = {
                    TextButton(onClick = {
                        pauseConfirmOpen = false
                        pauseEverything()
                    }) { Text("Pause", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = {
                    TextButton(onClick = { pauseConfirmOpen = false }) { Text("Cancel") }
                },
            )
        }

        // Full-screen markdown image (CHAT-09). Rendered ONCE here — a stable composition
        // point outside the LazyColumn — because hosting the dialog inside the image
        // transformer's slot made it flicker shut on poll/refetch recompositions (ISSUE-4).
        val fullscreenImage by CoilImageTransformer.fullscreen
        if (fullscreenImage != null) {
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { CoilImageTransformer.fullscreen.value = null },
                properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
            ) {
                coil.compose.AsyncImage(
                    model = fullscreenImage,
                    contentDescription = "image, full screen",
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    // Same loud failure as the inline image: a blocked URL shows the red
                    // box full-screen instead of a transparent, pixel-less window.
                    // F-39: the palette's Danger, not a raw literal.
                    error = androidx.compose.ui.graphics.painter.ColorPainter(Danger),
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { CoilImageTransformer.fullscreen.value = null },
                )
            }
        }
    }
}

/**
 * Welcome (CHAT-10): the desktop's empty-session screen — Buddy at 96 dp with the slow bob
 * and blink, the greeting, the capability line, the four one-tap suggestions and the most
 * recent chats as chips.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WelcomeBlock(
    api: ApiClient,
    activeBot: BotSummaryUi?,
    sessions: List<SessionUi>,
    linkLive: Boolean,
    onSuggestion: (String) -> Unit,
    onOpenSession: (String) -> Unit,
) {
    val isPrimary = activeBot == null || activeBot.isPrimary
    val botName = activeBot?.name?.ifBlank { null } ?: "Buddy"
    val subtitle = if (isPrimary) {
        "I can read your mail, make documents, use your browser, run routines, and work " +
            "through multi-step tasks. Anything sensitive waits for your okay."
    } else {
        activeBot?.tagline?.ifBlank { null }
            ?: "Your specialist assistant. I follow my personality.md and purpose.md on your laptop."
    }
    val suggestions = if (isPrimary) {
        listOf(
            "What is on my calendar today?",
            "Draft a reply to the last unread email.",
            "Research a good pair of running shoes and show me options.",
            "Create a Word doc from my notes and email it to me.",
        )
    } else {
        listOf(
            "Give me a quick overview of how you can help me.",
            "Check what reference files are in my workspace folder.",
            "Start a new task and save the deliverable to outputs/.",
        )
    }
    Column(modifier = Modifier.fillMaxWidth().padding(top = 32.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // The welcome mascot is the only one on screen, so it carries the link state too —
        // dash eyes when the laptop is unreachable, not a cheerful idle.
        BotAvatar(
            api = api,
            bot = activeBot,
            mood = if (linkLive) Mood.IDLE else Mood.OFFLINE,
            size = 96.dp,
            animated = linkLive,
            onClick = if (linkLive) ({}) else null,
        )
        Spacer(Modifier.height(12.dp))
        Text("Hey, I'm $botName.", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Spacer(Modifier.height(16.dp))
        for (text in suggestions) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clickable { onSuggestion(text) },
            ) {
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp).semantics {
                        // Fills the composer (desktop parity) — it does not send.
                        contentDescription = "Suggestion: $text"
                    },
                )
            }
        }
        if (sessions.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                "Recent chats",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(6.dp))
            // F-27: chips wrap in a FlowRow and each is a full 48 dp target — the old rows
            // sat on a 26 px pitch where neighbouring tappable bounds overlapped.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                sessions.take(3).forEach { session ->
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { onOpenSession(session.id) }
                            .padding(horizontal = 12.dp)
                            .semantics { contentDescription = "Open chat: ${session.title.ifBlank { "Chat" }}" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            session.title.ifBlank { "Chat" },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** Small muted centered date label between days (CHAT-04). */
@Composable
private fun DateSeparatorRow(label: String) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

/** The owner's message: coral gradient, dark text, tail at the top right, ≤ 82 % width. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserBubble(message: ChatMessageUi, onToast: (String) -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // Captured: `maxWidth` inside the nested Row lambda cannot be resolved implicitly.
        val maxBubbleWidth = maxWidth * 0.82f
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Column(horizontalAlignment = Alignment.End) {
                Box {
                    Box(
                        modifier = Modifier
                            .widthIn(max = maxBubbleWidth)
                            .clip(BubbleShape(TailSide.Right))
                            .background(
                                // plan §5.1: #FF7A59 → #E8624A — primary into the Palette's
                                // gradient-only deep coral.
                                Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, CoralDeep)),
                            )
                            // Long-press copies the owner's own words (CHAT-05); the tap half
                            // of the gesture stays inert so the bubble keeps its look.
                            .combinedClickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onLongClick = { menuOpen = true },
                                onClick = {},
                            )
                            .padding(horizontal = 13.dp, vertical = 10.dp),
                    ) {
                        Text(
                            message.content.trim(),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        // F-22: the message's time, non-selectable, above the actions.
                        sentTimeHeader(message.createdAtMs).takeIf { it.isNotEmpty() }?.let { stamp ->
                            Text(
                                stamp,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Copy text") },
                            onClick = {
                                menuOpen = false
                                clipboard.setText(AnnotatedString(message.content))
                                onToast("Copied")
                            },
                        )
                    }
                }
                if (message.queued) {
                    Text("queued", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                }
            }
        }
    }
}

/**
 * One assistant run as a single visual unit (CHAT-01, REQ-01): the 28 dp mascot beside the
 * group, its segments in one tailed panel-gradient bubble — text capped at 82 %, widgets
 * free to use the full bubble width (CHAT-15). Below the bubble: the run's tool-call chip
 * line (R1-09) and the "Done" exit for text-selection mode.
 *
 * CU-11 (docs/ANSWER_CLASSIFIER_PLAN.md §5.3, superseding CU-03's final/earlier expander):
 * a CLOSED group renders its [TranscriptItem.AssistantGroup.answerRows] visible through the
 * same segment path as the live bubble. The "▸ Earlier updates (N)" expander exists ONLY
 * when a ready label set folded [TranscriptItem.AssistantGroup.progressRows] — before
 * labels arrive, and on any classification failure, every row is visible and there is no
 * expander (D-AC-1 visibility-first). Collapsed default, state per group via
 * rememberSaveable (the item key + labels-presence scope it). Ask-focus groups (CU-12,
 * D-AC-5) keep their answer text visible and render the group's CHOICE widget(s) once
 * below the visible rows as the focus — a pending ask keeps its own pinned surface above
 * the composer and is never re-rendered here. Live groups render exactly as before. The
 * expander lives INSIDE this one transcript item, so item keys, the follow effects and
 * the "↓ New messages" pill are untouched — expanding changes one item's height only.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun AssistantGroupRow(
    group: TranscriptItem.AssistantGroup,
    activeBot: BotSummaryUi?,
    mood: Mood,
    animated: Boolean,
    tools: List<ToolCallUi>,
    // F-32: while the run strip is on screen it narrates the work — the host's "Working
    // on it…" sentinel would be a third working indicator saying nothing new, so it is
    // not drawn until real text streams (the blinking cursor takes over from there).
    suppressPlaceholder: Boolean = false,
    // CU-12: this closed group ended by handing the owner a choice widget/ask (D-AC-5) —
    // answer text stays visible, the choice widget lifts below it as the focus.
    askFocus: Boolean = false,
    // CU-04: the live "Thinking…" bubble (this run is streaming reasoning) …
    thinkingActive: Boolean = false,
    thinkingPreview: String = "",
    // … and the finished "✦ Thought process" chip (probe rule, ChatStore).
    thinkingChip: Boolean = false,
    onOpenThinking: () -> Unit = {},
    onProbeThinking: () -> Unit = {},
    // CU-11 fetch hook (§5.3): lazily asks the host for this run's label set. Fired from
    // a LaunchedEffect whenever the group enters the closed layout.
    onClassify: () -> Unit = {},
    // CU-10: bumped per SSE reconnect — re-drives the fetch effect so Unavailable runs
    // get their one-per-reconnect retry; the store's claim gate keeps it idempotent.
    classifyRound: Int = 0,
    onWidgetSend: (String) -> Unit,
    onOpenFile: (String) -> Unit,
    onToast: (String) -> Unit,
    api: ApiClient,
    // F-23: the places widget's Save address needs the live link.
    online: Boolean = true,
) {
    var menuOpen by remember { mutableStateOf(false) }
    // Selection mode (CHAT-05/A11Y-04): long-press offers "Select text"; the SelectionContainer
    // then owns long-press for its selection handles, so the exit lives in the Done button
    // below the bubble, not in the menu.
    var selecting by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    // CHAT-06: parse the bubble's content once per content change, not per recomposition —
    // a streaming reply used to re-segment (and re-parse every segment) on every token.
    val content = group.messages.joinToString("\n\n") { it.content }
    val segments = remember(group.key, content) { splitContent(content) }
    val visibleSegments = remember(segments, suppressPlaceholder) {
        if (suppressPlaceholder) {
            segments.filterNot { it.widget == null && isPlaceholder(pending = group.isLive, content = it.text) }
        } else {
            segments
        }
    }
    val plainText = remember(segments) {
        segments.filter { it.widget == null && it.text.isNotBlank() }.joinToString("\n\n") { it.text.trim() }
    }
    // Same idea for the download-path regex scan.
    val joinedContents = remember(group.key, content) { group.messages.joinToString(" ") { it.content } }
    val paths = remember(joinedContents) { mentionedPaths(joinedContents) }
    // Cached so MarkdownText stays skippable: two Modifier.semantics{} instances are never
    // equal, and an unstable modifier would re-run the parser on every recomposition.
    val liveModifier = remember(group.isLive) {
        if (group.isLive) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier
    }
    // The blinking cursor (CHAT-16, WORK-05) rides on the group's still-pending tail message:
    // visible once real text streams, hidden while the row is still the waiting sentinel
    // (the run strip covers "waiting", the cursor covers "writing"). HOST-05:
    // the host's `placeholder` flag decides; the literal string stays as fallback.
    val tail = group.messages.lastOrNull()
    val streamingCursor = group.isLive && tail != null && tail.pending &&
        !tail.placeholder && !isPlaceholder(true, tail.content)

    // ---- CU-11: the closed group's label-driven fold pieces (§5.2/§5.3) ----
    // The visible answer rows render as one bubble through the same segment path; the
    // expander renders ONLY the progress rows the ready labels folded (dimmed, original
    // order, placeholder suppression included — the fold already excluded sentinel rows,
    // this mirrors the old segment-level belt-and-braces). With no fold, both lists
    // collapse to "everything visible" and the expander never renders (D-AC-1).
    val answerSegments = remember(group.key, group.answerRows) {
        splitContent(group.answerRows.joinToString("\n\n") { it.content })
            .filterNot { it.widget == null && isPlaceholder(pending = false, content = it.text) }
    }
    val progressSegments = remember(group.key, group.progressRows) {
        splitContent(group.progressRows.joinToString("\n\n") { it.content })
            .filterNot { it.widget == null && isPlaceholder(pending = false, content = it.text) }
    }
    // Ask-focus lift (CU-12, D-AC-5): only CHOICE widget segments move out of the answer
    // bubble to render once below the visible rows; the rows' text segments stay visible
    // (no duplication — a widget is never in two surfaces). Chips/products/… stay inline
    // (answer content, never ask triggers); progressRows' widgets never lift.
    val askLiftedSegments = remember(answerSegments) {
        answerSegments.filter { it.widget != null && isAskWidget(it.widget) }
    }
    val answerInlineSegments = remember(answerSegments, askLiftedSegments) {
        answerSegments.filterNot { it in askLiftedSegments }
    }
    // D-CU-14: collapsed by default. The key carries the labels-presence (dispatch note on
    // §5.3): when a fold arrives on a refetch, the state re-scopes and re-collapses —
    // placement, counting and wording are unchanged.
    var earlierOpen by rememberSaveable(key = "${group.key}-earlier-open-${group.progressRows.isNotEmpty()}") {
        mutableStateOf(false)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            // Captured: `maxWidth` inside the nested Row lambda cannot be resolved implicitly.
            val textMax = maxWidth * 0.82f
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                // The avatar aligns to the group's first line; still frames for history so the
                // transcript does not shimmer while it is read (plan §4.1).
                BotAvatar(
                    api = api,
                    bot = activeBot,
                    mood = mood,
                    size = ASSISTANT_AVATAR_DP.dp,
                    animated = animated,
                    modifier = Modifier.padding(top = 10.dp),
                )
                Spacer(Modifier.width(AVATAR_GAP_DP.dp))
                Column(modifier = Modifier.weight(1f, fill = false)) {
                    if (group.isLive) {
                        // CU-04: the live thinking bubble sits next to the mascot, above the
                        // reply bubble; it hides the moment the run finishes (the chip takes
                        // over) and never renders for closed groups (§5.2).
                        if (thinkingActive) {
                            ThinkingLiveBubble(preview = thinkingPreview, onOpen = onOpenThinking)
                            Spacer(Modifier.height(4.dp))
                        }
                        // F-32: a fully-suppressed group (card up, sentinel only, no widgets)
                        // draws nothing at all — an empty gradient bubble would be worse.
                        if (visibleSegments.isNotEmpty() || streamingCursor) {
                            Box {
                                AssistantBubble(
                                    textMax = textMax,
                                    onLongPress = { menuOpen = true },
                                ) {
                                    val segmentContent: @Composable () -> Unit = {
                                        GroupSegmentList(
                                            segments = visibleSegments,
                                            groupIsLive = true,
                                            liveModifier = liveModifier,
                                            showCursor = streamingCursor,
                                            onToast = onToast,
                                            onWidgetSend = onWidgetSend,
                                            api = api,
                                            online = online,
                                        )
                                    }
                                    if (selecting) SelectionContainer(content = segmentContent) else segmentContent()
                                }
                                GroupLongPressMenu(
                                    expanded = menuOpen,
                                    onDismiss = { menuOpen = false },
                                    stampMs = group.messages.firstOrNull()?.createdAtMs ?: 0L,
                                    plainText = plainText,
                                    markdown = content,
                                    selecting = selecting,
                                    onToggleSelecting = { selecting = !selecting },
                                    onToast = onToast,
                                )
                            }
                        }
                    } else {
                        // CU-11 fetch hook (§5.3): fires whenever this group enters the closed
                        // layout — the run just finished, the item re-entered composition (a
                        // chat revisit), or a reconnect bumped classifyRound. The store's
                        // claim/dedupe makes repeat fires no-ops: one lazy request per
                        // trigger, never a retry loop (§5.1).
                        LaunchedEffect(group.runId, classifyRound) { onClassify() }
                        // ---- closed group: expander above the visible answer rows (CU-11) ----
                        // The expander exists ONLY when a ready label set folded progress rows
                        // (D-AC-1): before labels arrive, and on any classification failure,
                        // progressRows is empty and this renders nothing at all.
                        if (group.progressRows.isNotEmpty()) {
                            // The header carries the long-press menu only when no visible
                            // answer bubble exists to carry it (a pure-widget ask focus);
                            // the menu itself operates on the full group content.
                            EarlierUpdatesHeader(
                                count = group.progressRows.size,
                                expanded = earlierOpen,
                                onToggle = { earlierOpen = !earlierOpen },
                                onLongPress = if (askFocus && answerInlineSegments.isEmpty()) {
                                    { menuOpen = true }
                                } else {
                                    null
                                },
                            )
                            if (earlierOpen) {
                                // Expanded: the folded rows render dimmed, original order,
                                // same segment path — no streaming cursor (the group is
                                // closed); their widgets stay inside, never lifting.
                                Box(modifier = Modifier.padding(top = 2.dp)) {
                                    AssistantBubble(textMax = textMax, onLongPress = {}, dimmed = true) {
                                        val progressContent: @Composable () -> Unit = {
                                            GroupSegmentList(
                                                segments = progressSegments,
                                                groupIsLive = false,
                                                liveModifier = Modifier,
                                                showCursor = false,
                                                onToast = onToast,
                                                onWidgetSend = onWidgetSend,
                                                api = api,
                                                online = online,
                                            )
                                        }
                                        if (selecting) SelectionContainer(content = progressContent) else progressContent()
                                    }
                                }
                            }
                        }
                        // The visible answer rows, in order, through the same segment path
                        // as the live bubble (§5.3). The long-press menu stays attached here
                        // and operates on the FULL group content regardless of collapse (§4.3).
                        val inlineSegments = if (askFocus) answerInlineSegments else answerSegments
                        if (inlineSegments.isNotEmpty()) {
                            Box {
                                AssistantBubble(textMax = textMax, onLongPress = { menuOpen = true }) {
                                    val answerContent: @Composable () -> Unit = {
                                        GroupSegmentList(
                                            segments = inlineSegments,
                                            groupIsLive = false,
                                            liveModifier = Modifier,
                                            showCursor = false,
                                            onToast = onToast,
                                            onWidgetSend = onWidgetSend,
                                            api = api,
                                            online = online,
                                        )
                                    }
                                    if (selecting) SelectionContainer(content = answerContent) else answerContent()
                                }
                                GroupLongPressMenu(
                                    expanded = menuOpen,
                                    onDismiss = { menuOpen = false },
                                    stampMs = group.messages.firstOrNull()?.createdAtMs ?: 0L,
                                    plainText = plainText,
                                    markdown = content,
                                    selecting = selecting,
                                    onToggleSelecting = { selecting = !selecting },
                                    onToast = onToast,
                                )
                            }
                        }
                        if (askFocus) {
                            // Ask-focus (CU-12, D-AC-5): the group's CHOICE widget(s) render
                            // ONCE below the visible rows — the first thing the eye lands on;
                            // the answer rows' text stays visible above. The pending ask
                            // itself stays on its pinned surface above the composer; nothing
                            // is drawn for it here (D-CU-7).
                            for (segment in askLiftedSegments) {
                                segment.widget?.let { json ->
                                    WidgetCard(json, onWidgetSend, onToast, api = api, online = online)
                                }
                            }
                        }
                    }
                    // FILE-04: laptop paths Buddy produced render as ONE deliverables card
                    // (type glyphs, open/share) instead of a scatter of bare chips.
                    if (paths.isNotEmpty()) {
                        DeliverablesCard(
                            paths = paths,
                            api = api,
                            onOpen = onOpenFile,
                            onToast = onToast,
                            botId = activeBot?.id.orEmpty(),
                        )
                    }
                    if (selecting) {
                        Text(
                            "Done selecting",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { selecting = false }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                                .semantics { contentDescription = "Stop selecting text" },
                        )
                    }
                }
            }
        }
        if (!group.isLive && thinkingChip) {
            // CU-04 (§5.3/§5.5): the chip's own probe — an unknown historical runId resolves
            // the moment the chip appears; a probe that finds none turns the chip off (the
            // store's probed set drives recomposition, so this cannot loop).
            LaunchedEffect(group.runId) { onProbeThinking() }
            ThinkingChipRow(onOpen = onOpenThinking)
        }
        if (tools.isNotEmpty()) ToolChipsRow(tools)
    }
}

/**
 * The group's bubble shell (the tailed panel-gradient box, text capped at 82 %) — shared by
 * the live phase, the final answer and the dimmed expander content. Long-press opens the
 * copy/select menu (CHAT-05); indication is suppressed so the bubble never flashes like a
 * button. [dimmed] renders the expander's earlier rows at reduced alpha (CU-03).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AssistantBubble(
    textMax: androidx.compose.ui.unit.Dp,
    onLongPress: () -> Unit,
    dimmed: Boolean = false,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .alpha(if (dimmed) 0.62f else 1f)
            .widthIn(max = textMax)
            .clip(BubbleShape(TailSide.Left))
            .background(
                // panel gradient (plan §5.1): surfaceVariant fading into surface.
                Brush.verticalGradient(listOf(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.surface)),
            )
        // Long-press opens the copy/select menu (CHAT-05). indication is
        // suppressed — the bubble must not flash like a button.
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onLongClick = onLongPress,
                onClick = {},
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        content()
    }
}

/** The bubble's segment path (§4.3 "same segment path"): muted sentinel text, markdown
 *  (live groups announce politely), widget cards, and the streaming cursor when asked. */
@Composable
private fun GroupSegmentList(
    segments: List<Segment>,
    groupIsLive: Boolean,
    liveModifier: Modifier,
    showCursor: Boolean,
    onToast: (String) -> Unit,
    onWidgetSend: (String) -> Unit,
    api: ApiClient,
    online: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (segment in segments) {
            if (segment.text.isNotBlank()) {
                // CHAT-14: the pending flag decides; the literal string
                // only covers rows the host saved with the sentinel inside.
                if (isPlaceholder(pending = groupIsLive, content = segment.text)) {
                    Text(
                        segment.text.trim(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    // Assistant text is real markdown on the desktop — render it
                    // the same way; while streaming, new text is announced politely.
                    MarkdownText(
                        segment.text.trim(),
                        modifier = liveModifier,
                        onToast = onToast,
                    )
                }
            }
            segment.widget?.let { json -> WidgetCard(json, onWidgetSend, onToast, api = api, online = online) }
        }
        if (showCursor) StreamingCursor()
    }
}

/** The bubble's long-press menu (CHAT-05/F-22): stamp, copy text, copy markdown, select. */
@Composable
private fun GroupLongPressMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    stampMs: Long,
    plainText: String,
    markdown: String,
    selecting: Boolean,
    onToggleSelecting: () -> Unit,
    onToast: (String) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        // F-22: the group's time leads the menu, non-selectable.
        sentTimeHeader(stampMs).takeIf { it.isNotEmpty() }?.let { stamp ->
            Text(
                stamp,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        DropdownMenuItem(
            text = { Text("Copy text") },
            onClick = {
                onDismiss()
                clipboard.setText(AnnotatedString(plainText))
                onToast("Copied")
            },
        )
        // Desktop parity (App.tsx msg-copy): the raw markdown, fences included.
        DropdownMenuItem(
            text = { Text("Copy markdown") },
            onClick = {
                onDismiss()
                clipboard.setText(AnnotatedString(markdown))
                onToast("Copied markdown")
            },
        )
        DropdownMenuItem(
            text = { Text(if (selecting) "Stop selecting" else "Select text") },
            onClick = onToggleSelecting,
        )
    }
}

/**
 * CU-03 expander header (D-CU-14), now fed by the CU-11 label fold: "▸ Earlier updates (N)"
 * ABOVE the visible answer rows, collapsed by default, ≥ 48 dp tap target. N is the fold's
 * progressRows.size — counted, never guessed (D-CU-15). The header carries the long-press
 * menu only when no visible answer bubble exists to carry it (a pure-widget ask focus).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EarlierUpdatesHeader(
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onLongPress: (() -> Unit)?,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggle,
                onLongClick = onLongPress,
            )
            .padding(horizontal = 4.dp)
            .semantics {
                contentDescription = if (expanded) "Hide earlier updates" else "Show $count earlier updates"
            },
    ) {
        Text(
            (if (expanded) "▾" else "▸") + " Earlier updates ($count)",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * CU-04 live bubble (D-CU-10): "Thinking…" + the latest-sentence preview (≤ 2 lines,
 * ellipsised) for the run currently streaming reasoning, next to the mascot. Tapping opens
 * the ThinkingSheet. ≥ 48 dp tap target; coexists with the run strip and the cursor.
 */
@Composable
private fun ThinkingLiveBubble(preview: String, onOpen: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onOpen)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .semantics { contentDescription = "Buddy is thinking. Tap to read the thought process" },
    ) {
        Column {
            Text(
                "Thinking…",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
            if (preview.isNotBlank()) {
                Text(
                    preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * CU-04 finished chip (D-CU-10/12): a small muted "✦ Thought process" chip below the
 * bubble of a closed group whose run has (or may have) recorded thinking — the probe rule
 * lives in [com.botbuddy.mobile.data.thinkingChipVisible]. ≥ 48 dp tap target.
 */
@Composable
private fun ThinkingChipRow(onOpen: () -> Unit) {
    Box(
        modifier = Modifier
            .padding(top = 2.dp)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onOpen)
            .padding(horizontal = 12.dp)
            .semantics { contentDescription = "Read Buddy's thought process" },
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            "✦ Thought process",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * CU-04 ThinkingSheet (D-CU-11/12): the run's reasoning as RAW monospace text — never
 * markdown-interpreted (AC-CU-6; reasoning is untrusted model output) — inside a vertically
 * scrollable column that opens at the top (oldest first). "Jump to latest" is the only
 * scroll driver; there is no auto-follow. History recovery: an empty in-memory buffer with
 * a non-blank runId triggers the lazy `GET /runs/:id` probe ([onProbe]); while it is in
 * flight the sheet says so, and a probe that found nothing says so honestly. A buffer
 * trimmed at the 64 000-character tail cap says so ([THINKING_CAP_CHARS]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThinkingSheet(
    runId: String,
    sessionTitle: String,
    text: String,
    probed: Boolean,
    onProbe: () -> Unit,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(runId) { onProbe() }
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
        ) {
            Text(
                "Thought process",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                listOf(
                    sessionTitle.ifBlank { "This chat" },
                    if (runId.isBlank()) "" else "run …${runId.takeLast(6)}",
                ).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            Spacer(Modifier.height(8.dp))
            when {
                text.isNotBlank() -> Text(
                    // Raw text, monospace, never MarkdownText — reasoning renders as data.
                    text,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(scrollState),
                )
                probed -> Text(
                    "Thinking history unavailable.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> Text(
                    "Loading Buddy's earlier thinking…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (text.isNotBlank()) {
                TextButton(
                    onClick = { scope.launch { scrollState.animateScrollTo(scrollState.maxValue) } },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Jump to latest") }
            }
            if (text.length >= THINKING_CAP_CHARS) {
                Text(
                    "Showing the most recent ${THINKING_CAP_CHARS / 1000},000 characters — earlier thoughts were trimmed.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * The run's tool calls as one collapsed chip line under the reply group (R1-09): the run's
 * work as words ("Browsed 8 pages", F-32), ✓ when all calls closed / ⟳ while one is still
 * open. Tapping expands the per-call list with status and duration (use → result timestamps).
 */
@Composable
private fun ToolChipsRow(calls: List<ToolCallUi>) {
    var expanded by remember { mutableStateOf(false) }
    val running = calls.any { it.isOpen }
    val label = chipLineLabel(calls)
    Column(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .padding(start = (ASSISTANT_AVATAR_DP + AVATAR_GAP_DP).dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable { expanded = !expanded }
                .padding(horizontal = 6.dp, vertical = 4.dp)
                .semantics {
                    contentDescription = "Tool steps: $label. Tap to ${if (expanded) "hide" else "show"} each call"
                },
        ) {
            Text(
                "⚙ $label",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                if (running) " ⟳" else " ✓",
                style = MaterialTheme.typography.labelMedium,
                color = if (running) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.success,
            )
        }
        if (expanded) {
            for (call in calls) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = (ASSISTANT_AVATAR_DP + AVATAR_GAP_DP + 10).dp, top = 2.dp, bottom = 2.dp),
                ) {
                    Text(
                        if (call.isOpen) "⟳" else if (call.ok) "✓" else "✗",
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            call.isOpen -> MaterialTheme.colorScheme.tertiary
                            call.ok -> MaterialTheme.colorScheme.success
                            else -> MaterialTheme.colorScheme.error
                        },
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        humaniseToolName(call.name),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (!call.isOpen) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            formatToolDuration(call.endedAtMs - call.startedAtMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** The 1 s alpha-pulsing block appended while a reply's text is still growing (CHAT-16). */
@Composable
private fun StreamingCursor() {
    val transition = rememberInfiniteTransition(label = "stream-cursor")
    val alpha by transition.animateFloat(
        initialValue = 0.15f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 500, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "stream-cursor-alpha",
    )
    Text(
        "▍",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.secondary,
        modifier = Modifier.alpha(alpha),
    )
}

/** "✓ Done · 45 s · 9 steps · 1 ask" — the run summary row (WORK-09, F-21: zero parts omitted). */
@Composable
private fun RunSummaryRowView(row: TranscriptItem.RunSummaryRow) {
    val parts = buildList {
        add("✓ Done")
        formatDuration(row.durationMs).takeIf { it.isNotEmpty() }?.let { add(it) }
        if (row.steps > 0) add("${row.steps} ${if (row.steps == 1) "step" else "steps"}")
        if (row.asks > 0) add("${row.asks} ${if (row.asks == 1) "ask" else "asks"}")
    }
    Text(
        parts.joinToString(" · "),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.success,
        modifier = Modifier.padding(start = (ASSISTANT_AVATAR_DP + AVATAR_GAP_DP).dp),
    )
}

/** "⚠ Buddy hit a problem: … · Retry" — the failure row (CHAT-12, WORK-09). */
@Composable
private fun FailureRowView(error: String, retryText: String, onRetry: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (ASSISTANT_AVATAR_DP + AVATAR_GAP_DP).dp)
            .semantics { contentDescription = "Buddy hit a problem" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "⚠ Buddy hit a problem: $error",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            "· Retry",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = retryText.isNotBlank(), onClick = onRetry)
                .padding(horizontal = 4.dp, vertical = 2.dp)
                .semantics { contentDescription = "Retry the failed run" },
        )
    }
}

/** "— stopped by you —" (WORK-09). */
@Composable
private fun StoppedRowView() {
    Text(
        "— stopped by you —",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = (ASSISTANT_AVATAR_DP + AVATAR_GAP_DP).dp),
    )
}

/** Buddy asking for an okay while no run row is on screen; a tap opens the Approvals tab. */
@Composable
private fun AlertLine(approval: ApprovalUi, onOpen: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onOpen)
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .semantics { contentDescription = "Buddy needs your okay. Open approvals" },
        verticalAlignment = Alignment.Top,
    ) {
        // The one visible alert avatar animates its §5.4 double-bounce; alertLineVisible is
        // already mutually exclusive with the run strip's own alert mascot (the strip shows
        // its ALERT face and "Waiting for your okay…" line when a decision pends mid-run).
        BuddyMascot(mood = Mood.ALERT, size = ASSISTANT_AVATAR_DP.dp, animated = true)
        Spacer(Modifier.width(AVATAR_GAP_DP.dp))
        Column {
            Text("I need your okay to continue", style = MaterialTheme.typography.titleSmall)
            if (approval.riskSummary.isNotBlank()) {
                Text(
                    approval.riskSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
            }
        }
    }
}

private fun formatDuration(ms: Long): String = when {
    ms <= 0L -> ""
    ms < 60_000L -> "${ms / 1000} s"
    else -> "${ms / 60_000} m ${(ms % 60_000) / 1000} s"
}

/** F-24: the attachment chip's type glyph (images show their thumbnail instead). */
private fun attachmentGlyph(name: String): String = when (name.substringAfterLast('.').lowercase()) {
    "pdf" -> "📕"
    "docx", "doc" -> "📝"
    "xlsx", "csv" -> "📊"
    "pptx" -> "📽️"
    "zip" -> "🗜️"
    "mp4", "mov", "avi" -> "🎬"
    "txt", "md" -> "📄"
    else -> "📎"
}

/**
 * The optimistic send bubble (R0-05): the text the owner sent, with a state line under it —
 * "Sending…", the queued explanation, nothing once delivered, or the tap-to-retry invitation.
 */
@Composable
private fun PendingSendBubble(state: SendState, onRetry: () -> Unit) {
    val text = when (state) {
        is SendState.InFlight -> state.text
        is SendState.Delivered -> state.text
        is SendState.Queued -> state.text
        is SendState.Failed -> state.text
        SendState.Idle -> return
    }
    val caption = when (state) {
        is SendState.InFlight -> "Sending…" to MaterialTheme.colorScheme.onSurfaceVariant
        is SendState.Queued -> "Queued — Buddy answers after the current step" to MaterialTheme.colorScheme.secondary
        is SendState.Failed -> "Not sent · Tap to retry" to MaterialTheme.colorScheme.error
        else -> "" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.End) {
        Box(
            modifier = Modifier
                .widthIn(max = 340.dp)
                .clip(BubbleShape(TailSide.Right))
                .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, CoralDeep)))
                .then(if (state is SendState.Failed) Modifier.clickable(onClick = onRetry) else Modifier)
                .padding(horizontal = 13.dp, vertical = 10.dp),
        ) {
            Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onPrimary)
        }
        if (caption.first.isNotEmpty()) {
            // The invitation itself must be tappable (M1): on a failed send the words
            // "Not sent · Tap to retry" work, not just the bubble above them.
            Text(
                caption.first,
                style = MaterialTheme.typography.labelSmall,
                color = caption.second,
                modifier = if (state is SendState.Failed) {
                    Modifier
                        .clickable(onClick = onRetry)
                        .semantics { contentDescription = "Retry sending" }
                } else {
                    Modifier
                },
            )
        }
    }
}

/**
 * One "Buddy says: …" row (CHAT-13): muted and centred like the date separators — it
 * is Buddy talking about the run, not a reply. Memory-only (see ChatStore.onNotify).
 */
@Composable
private fun NoticeRow(notice: ChatNotice) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            "Buddy says: ${notice.text}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .semantics { contentDescription = "Buddy says: ${notice.text}" },
        )
    }
}

/**
 * The chats drawer (R1-05, SESS-01): the old dropdown showed at most 12 bare titles —
 * this sheet searches every session the host returned, groups them by last-active day
 * with relative times, highlights the open chat, and pins "New chat" first. Sprint 10
 * (R3-07): a bot switcher in the header (single primary bot today, ready for more) and
 * per-chat ⋮ actions — Rename and Delete via the host's HW-2 routes, so the owner can
 * finally clear the labelled test chats from the phone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatsDrawer(
    sessions: List<SessionUi>,
    sessionId: String,
    bots: List<BotSummaryUi>,
    activeBotId: String,
    api: ApiClient,
    onOpen: (String) -> Unit,
    onNewChat: () -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onPickBot: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(sessions, query) { filterSessions(sessions, query) }
    val groups = remember(filtered) { groupSessionsByDate(filtered) }
    // F-45: two chats with the same title are indistinguishable — those rows gain the
    // chat's first line as a subtitle (fetched once per duplicated session, best effort).
    val duplicatedTitles = remember(sessions) { duplicateTitles(sessions) }
    var firstLines by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val dupSessionIds = remember(sessions, duplicatedTitles) {
        sessions.filter { it.title.trim() in duplicatedTitles }.map { it.id }
    }
    LaunchedEffect(dupSessionIds) {
        for (id in dupSessionIds.take(6)) {
            val line = runCatching {
                withContext(Dispatchers.IO) { firstChatLine(api.request("/messages?sessionId=$id")) }
            }.getOrNull().orEmpty()
            if (line.isNotEmpty()) firstLines = firstLines + (id to line)
        }
    }
    // Per-row menu + the rename/delete dialogs (one open row at a time).
    var menuFor by remember { mutableStateOf<SessionUi?>(null) }
    var renameTarget by remember { mutableStateOf<SessionUi?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<SessionUi?>(null) }
    var botPickerOpen by remember { mutableStateOf(false) }
    val activeBot = bots.firstOrNull { it.id == activeBotId } ?: bots.firstOrNull()
    val activeBotName = activeBot?.name?.ifBlank { null } ?: "Buddy"
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding().imePadding()) {
            // Bot switcher entry point (SESS-03 / MB-2): avatar + current bot name; tap opens the
            // bot list.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { botPickerOpen = true }
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .semantics { contentDescription = "Bot: $activeBotName. Tap to switch bot" },
            ) {
                BotAvatar(api = api, bot = activeBot, mood = Mood.IDLE, size = 28.dp, animated = false)
                Spacer(Modifier.width(8.dp))
                Text(activeBotName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(
                    "⌄",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("Chats", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search chats…") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onNewChat)
                    .padding(horizontal = 10.dp, vertical = 10.dp)
                    .semantics { contentDescription = "Start a new chat" },
            ) {
                Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("New chat", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            if (groups.isEmpty()) {
                Text(
                    if (query.isBlank()) "No chats yet — say hello to Buddy." else "No chats match “${query.trim()}”.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
                )
            } else {
                // Every session the host returned renders — the 12-item cap is gone.
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    for (group in groups) {
                        item(key = "header-${group.label}") {
                            Text(
                                group.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                // A11Y-02: the date groups are the drawer's section headers.
                                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
                            )
                        }
                        items(group.sessions, key = { it.id }) { session ->
                            val active = session.id == sessionId
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                                    .clickable { onOpen(session.id) }
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                                    .semantics {
                                        contentDescription = "Open chat: ${session.title.ifBlank { "Untitled" }}${if (active) ", currently open" else ""}"
                                    },
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        session.title.ifBlank { "Untitled chat" },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    )
                                    // F-45: the first chat line tells same-titled chats apart.
                                    if (session.title.trim() in duplicatedTitles) {
                                        firstLines[session.id]?.takeIf { it.isNotBlank() }?.let { line ->
                                            Text(
                                                line,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    sessionRelativeTime(session.lastActiveAt),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (active) {
                                    Spacer(Modifier.width(6.dp))
                                    Text("✓", color = MaterialTheme.colorScheme.primary)
                                }
                                // Per-chat actions (SESS-02): rename / delete on every row.
                                Box {
                                    TextButton(
                                        onClick = { menuFor = session },
                                        modifier = Modifier.semantics { contentDescription = "Chat actions: ${session.title.ifBlank { "Untitled" }}" },
                                    ) { Text("⋮") }
                                    DropdownMenu(expanded = menuFor == session, onDismissRequest = { menuFor = null }) {
                                        DropdownMenuItem(
                                            text = { Text("Rename") },
                                            onClick = {
                                                menuFor = null
                                                renameTarget = session
                                                renameText = session.title
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                            onClick = {
                                                menuFor = null
                                                deleteTarget = session
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Rename: the current title prefilled; the host validates and persists (HW-2).
    renameTarget?.let { target ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename chat") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameText.trim().isNotEmpty(),
                    onClick = {
                        onRename(target.id, renameText)
                        renameTarget = null
                    },
                ) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            },
        )
    }

    // Delete: irreversible — the wording says exactly what goes (the owner's test chats
    // are the acceptance proof for this sprint).
    deleteTarget?.let { target ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete chat?") },
            text = {
                Text(
                    "Deletes the conversation and all its messages on the laptop — this cannot be undone.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(target.id)
                    deleteTarget = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            },
        )
    }

    // Bot list (SESS-03): one primary bot today; the sheet lists whatever /bots returns
    // and the tap switches — the drawer's sessions refetch for that bot.
    if (botPickerOpen) {
        ModalBottomSheet(onDismissRequest = { botPickerOpen = false }) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding().imePadding()) {
                Text("Bots", style = MaterialTheme.typography.titleMedium)
                if (bots.isEmpty()) {
                    Text(
                        "Loading bots…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
                for (bot in bots) {
                    val id = bot.id
                    val selected = id == activeBotId
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable(enabled = id.isNotEmpty()) {
                                botPickerOpen = false
                                onPickBot(id)
                            }
                            .padding(horizontal = 10.dp, vertical = 10.dp)
                            .semantics {
                                contentDescription = "${bot.name.ifBlank { "Bot" }}${if (selected) ", selected" else ""}"
                            },
                    ) {
                        BotAvatar(api = api, bot = bot, mood = Mood.IDLE, size = 24.dp, animated = false)
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                bot.name.ifBlank { "Bot" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            )
                            if (bot.tagline.isNotBlank()) {
                                Text(
                                    bot.tagline,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (selected) Text("✓", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

/** One row of the permission sheet (R3-08): mode name, plain-words detail, check mark. */
@Composable
private fun PermissionRow(label: String, detail: String, selected: Boolean, warn: Boolean = false, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .semantics { contentDescription = "$label. $detail${if (selected) ", selected" else ""}" },
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = when {
                    selected -> MaterialTheme.colorScheme.onPrimaryContainer
                    warn -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (selected) Text("✓", color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * The model sheet (R1-04, COMP-08): a searchable bottom sheet grouped by provider,
 * one row per model, and the in-picker Effort slider (Low / Medium / High / Max).
 * Picking stays open so the slider is usable; Done dismisses. No Automatic row.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelSheet(
    models: List<ModelOption>,
    modelRef: String,
    modelsError: String,
    onPick: (String) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(models, query) { filterModelOptions(models, query) }
    val groups = remember(filtered) { groupModelOptions(filtered) }
    val selectedBase = splitModelRef(modelRef).baseRef
    val selectedOption = models.firstOrNull { it.ref == selectedBase }
    val levels = selectedOption?.reasoningLevels.orEmpty()
    val effort = effortForRef(modelRef, levels)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding().imePadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Model",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                TextButton(onClick = onDismiss) { Text("Done") }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search models or providers…") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            if (models.isEmpty()) {
                Text(
                    if (modelsError.isEmpty()) "Loading models…" else "$modelsError — tap to retry",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = modelsError.isNotEmpty(), onClick = onRetry)
                        .padding(vertical = 12.dp),
                )
            } else if (groups.isEmpty()) {
                Text(
                    "No models match “${query.trim()}”.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    for ((provider, options) in groups) {
                        item(key = "provider-$provider") {
                            Text(
                                provider,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                // A11Y-02: provider groups are the sheet's section headers.
                                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
                            )
                        }
                        items(options, key = { it.ref }) { option ->
                            ModelRow(
                                label = option.label,
                                sublabel = "",
                                selected = option.ref == selectedBase,
                                onClick = {
                                    onPick(
                                        withEffort(
                                            option.ref,
                                            effortForRef(modelRef, option.reasoningLevels),
                                            option.reasoningLevels,
                                        ),
                                    )
                                },
                            )
                        }
                    }
                }
            }
            if (levels.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "Effort · ${effortLabel(effort)}",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (levels.size > 1) {
                    Slider(
                        value = effortIndex(effort, levels).toFloat(),
                        onValueChange = { value ->
                            val base = splitModelRef(modelRef).baseRef
                            if (base.isNotEmpty()) {
                                onPick(withEffort(base, effortAt(kotlin.math.round(value).toInt(), levels), levels))
                            }
                        },
                        valueRange = 0f..(levels.size - 1).toFloat(),
                        steps = (levels.size - 2).coerceAtLeast(0),
                        enabled = selectedBase.isNotEmpty(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics {
                                contentDescription = "Effort"
                                stateDescription = effortLabel(effort)
                            },
                    )
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        for (level in levels) {
                            Text(
                                effortLabel(level),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (level == effort) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** One pickable row of the model sheet; the selected one is highlighted (COMP-08). */
@Composable
private fun ModelRow(label: String, sublabel: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .semantics {
                contentDescription = "$label${if (selected) ", selected" else ""}"
            },
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            )
            if (sublabel.isNotBlank()) {
                Text(
                    sublabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (selected) {
            Text("✓", color = MaterialTheme.colorScheme.primary)
        }
    }
}
