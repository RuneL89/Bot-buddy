package com.botbuddy.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.ApprovalUi
import com.botbuddy.mobile.data.BotSummaryUi
import com.botbuddy.mobile.data.DecisionUi
import com.botbuddy.mobile.data.HoldConfirm
import com.botbuddy.mobile.data.approvalStatusLine
import com.botbuddy.mobile.data.classInWords
import com.botbuddy.mobile.data.decisionTitle
import com.botbuddy.mobile.data.expiryLine
import com.botbuddy.mobile.data.expiryUrgent
import com.botbuddy.mobile.data.factsFor
import com.botbuddy.mobile.data.isHighStakes
import com.botbuddy.mobile.data.sessionRelativeTime
import com.botbuddy.mobile.ui.theme.success
import kotlinx.coroutines.launch
import androidx.compose.runtime.withFrameMillis
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Decision card v2 (sprint 7, R2-04; plan §4.4) — one component, three surfaces:
 * the Approvals tab, the in-chat compact card above the composer, and the decision
 * sheet behind the Needs-you pill. The card states WHAT is about to happen (class in
 * words, key facts from the redacted arguments), WHEN it stops being a live wait (the
 * host's 80-second window → "paused here" wording), and WHAT saying yes costs
 * (Approve primary / Deny outlined red / always → hold-to-confirm).
 */

/** The class tone (plan §4.4): payment red, delete/security amber, send cyan, rest muted. */
@Composable
fun classTone(actionClass: String): androidx.compose.ui.graphics.Color = when (actionClass) {
    "A5" -> MaterialTheme.colorScheme.error
    "A4" -> MaterialTheme.colorScheme.tertiary
    "A3" -> MaterialTheme.colorScheme.secondary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** "14:32" for the decided-card collapse line (APPR-06). */
internal fun formatDecisionTime(iso: String): String = runCatching {
    java.time.format.DateTimeFormatter.ofPattern("HH:mm")
        .withZone(java.time.ZoneId.systemDefault())
        .format(java.time.Instant.parse(iso))
}.getOrDefault("")

/**
 * The full card. [enabled] is false while a decision POSTs (buttons disable in flight —
 * acceptance check 5); [nowMs] drives the expiry countdown and the 80-second wording.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApprovalCardV2(
    approval: ApprovalUi,
    enabled: Boolean,
    nowMs: Long,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    onAlways: () -> Unit,
    api: ApiClient? = null,
    bot: BotSummaryUi? = null,
) {
    val tone = classTone(approval.actionClass)
    val facts = remember(approval.id, approval.argsJson) { factsFor(approval.toolName, approval.argsJson) }
    // APPR-03: "▸ Show exactly what runs" — the raw redacted arguments, monospace, scrollable.
    var showRaw by rememberSaveable(approval.id) { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, tone),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Class in WORDS, never the A5/A4 code (APPR-03), on the class colour.
                Text(
                    classInWords(approval.actionClass),
                    style = MaterialTheme.typography.labelSmall,
                    color = tone,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                val resolvedBotName = approval.botName.ifBlank { bot?.name.orEmpty() }
                if (resolvedBotName.isNotBlank()) {
                    if (api != null) {
                        BotBadge(
                            botName = resolvedBotName,
                            api = api,
                            bot = bot,
                            botId = approval.botId.ifBlank { bot?.id.orEmpty() },
                            avatarUpdatedAt = approval.botAvatarUpdatedAt.ifBlank { bot?.avatarUpdatedAt.orEmpty() },
                        )
                    } else {
                        Text(
                            resolvedBotName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(MaterialTheme.colorScheme.secondaryContainer)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                ExpiryChip(approval, nowMs)
            }
            Spacer(Modifier.height(4.dp))
            // HW-7's human title is the verb-phrase row.
            Text(approval.displayTitle, style = MaterialTheme.typography.titleSmall)
            if (approval.riskSummary.isNotBlank()) {
                Text(
                    approval.riskSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (facts.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    facts.forEach { (label, value) ->
                        Row {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(76.dp),
                            )
                            Text(
                                value,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "▸ ${if (showRaw) "Hide" else "Show"} exactly what runs",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showRaw = !showRaw }
                    .padding(horizontal = 4.dp, vertical = 4.dp)
                    .semantics {
                        contentDescription = if (showRaw) "Hide the exact arguments" else "Show the exact arguments"
                    },
            )
            if (showRaw && approval.argsJson.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    prettyJson(approval.argsJson),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            // APPR-09 (HOST-06): inside the host's 80-second hook window this is a live
            // wait; after it, the step went on and a later approval resumes the task —
            // the card says so instead of leaving the owner guessing.
            Text(
                approvalStatusLine(approval.createdAt, nowMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            ApprovalActionsRow(
                enabled = enabled,
                onAllow = onAllow,
                onDeny = onDeny,
                alwaysLabel = "always ▸",
                onAlways = onAlways,
            )
        }
    }
}

/** The compact in-chat variant (APPR-02): class, verb phrase, one fact row, quick actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CompactApprovalCard(
    approval: ApprovalUi,
    enabled: Boolean,
    nowMs: Long,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    onDetails: () -> Unit,
    api: ApiClient? = null,
    bot: BotSummaryUi? = null,
) {
    val tone = classTone(approval.actionClass)
    val firstFact = remember(approval.id, approval.argsJson) {
        factsFor(approval.toolName, approval.argsJson).firstOrNull()
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, tone),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    classInWords(approval.actionClass),
                    style = MaterialTheme.typography.labelSmall,
                    color = tone,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                val resolvedBotName = approval.botName.ifBlank { bot?.name.orEmpty() }
                if (resolvedBotName.isNotBlank()) {
                    if (api != null) {
                        BotBadge(
                            botName = resolvedBotName,
                            api = api,
                            bot = bot,
                            botId = approval.botId.ifBlank { bot?.id.orEmpty() },
                            avatarUpdatedAt = approval.botAvatarUpdatedAt.ifBlank { bot?.avatarUpdatedAt.orEmpty() },
                        )
                    } else {
                        Text(
                            resolvedBotName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(MaterialTheme.colorScheme.secondaryContainer)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                ExpiryChip(approval, nowMs)
            }
            Text(approval.displayTitle, style = MaterialTheme.typography.titleSmall)
            firstFact?.let { (label, value) ->
                Text(
                    "$label · $value",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                approvalStatusLine(approval.createdAt, nowMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            ApprovalActionsRow(
                enabled = enabled,
                onAllow = onAllow,
                onDeny = onDeny,
                alwaysLabel = "details ▸",
                onAlways = onDetails,
            )
        }
    }
}

/**
 * APPR-07/12: Approve = single filled primary, Deny = outlined red, third slot is the
 * always/details text button — all 48 dp minimum, in a FlowRow so the largest font
 * scales wrap instead of overflowing. Approve/deny carry the platform's CONFIRM/REJECT
 * haptics (ui/Haptics.kt); buttons disable while a decision is in flight.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ApprovalActionsRow(
    enabled: Boolean,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    alwaysLabel: String,
    onAlways: () -> Unit,
) {
    val view = LocalView.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = {
                view.hapticApprove()
                onAllow()
            },
            enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text("Approve") }
        OutlinedButton(
            onClick = {
                view.hapticDeny()
                onDeny()
            },
            enabled = enabled,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text("Deny") }
        TextButton(
            onClick = onAlways,
            enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(alwaysLabel) }
    }
}

/** The expiry countdown (APPR-10): ticking, red under five minutes, "waits for you" otherwise. */
@Composable
private fun ExpiryChip(approval: ApprovalUi, nowMs: Long) {
    val line = expiryLine(approval.expiresAt, nowMs)
    Text(
        line ?: "waits for you",
        style = MaterialTheme.typography.labelSmall,
        color = if (line != null && expiryUrgent(approval.expiresAt, nowMs)) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = Modifier.semantics { contentDescription = line ?: "Waits for you" },
    )
}

/** Redacted arguments, pretty-printed when parseable; the raw string otherwise (never blank-only). */
internal fun prettyJson(argsJson: String): String = runCatching {
    org.json.JSONObject(argsJson).toString(2)
}.getOrElse { argsJson }

/** One decided card collapsed to a single trail line (APPR-06): "✓ You approved · 14:32". */
@Composable
fun DecisionTrailRow(decision: DecisionUi) {
    // F-19: verb-phrase headline + class words — a raw `mcp__…` identifier never shows;
    // the time is relative-or-today (the drawer's vocabulary: 14:32 / Yesterday / Mon).
    val when_ = sessionRelativeTime(decision.decidedAt).ifBlank { formatDecisionTime(decision.decidedAt) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .semantics {
                contentDescription = "${decision.verb} ${decision.displayTitle} at $when_"
            },
    ) {
        Text(
            when (decision.status) {
                "allowed" -> "✓"
                "denied" -> "✗"
                else -> "·"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = when (decision.status) {
                "allowed" -> MaterialTheme.colorScheme.success
                "denied" -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                "${decision.verb} · ${decision.displayTitle}${if (when_.isNotBlank()) " · $when_" else ""}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                listOf(classInWords(decision.actionClass), decision.botName)
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = classTone(decision.actionClass),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The Needs-you pill (plan §3.3): "! 2" in amber — red when a payment or delete waits —
 * hidden when nothing pends. Sits in the top bar's pill slot; a tap opens the decision
 * sheet with every pending card. Sprint 8 (APPR-11/A11Y-03): the count is spoken plainly
 * ("Needs you: 2 pending") instead of only living in the visual "!".
 */
@Composable
fun NeedsYouPill(pending: List<ApprovalUi>, onOpen: () -> Unit) {
    NeedsYouPill(
        pendingCount = pending.size,
        loud = pending.any { isHighStakes(it.actionClass) },
        onOpen = onOpen,
    )
}

/** Count-based variant for screens that know only the shell's pending count. */
@Composable
fun NeedsYouPill(pendingCount: Int, onOpen: () -> Unit, loud: Boolean = false) {
    if (pendingCount <= 0) return
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (loud) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary)
            .clickable(onClick = onOpen)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .semantics {
                contentDescription = "Needs you: $pendingCount pending. Opens the decision sheet"
            },
    ) {
        Text(
            "! $pendingCount",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.surface,
        )
    }
}

/**
 * The decision sheet (plan §4.4 route 2): every pending card, full actions inline —
 * the same card the Approvals tab renders, so deciding from anywhere is identical.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun DecisionSheet(
    pending: List<ApprovalUi>,
    enabled: Boolean,
    nowMs: Long,
    onAllow: (ApprovalUi) -> Unit,
    onDeny: (ApprovalUi) -> Unit,
    onAlways: (ApprovalUi) -> Unit,
    onDismiss: () -> Unit,
    api: ApiClient,
    bots: List<BotSummaryUi> = emptyList(),
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                // F-15: the sheet's last buttons must clear the system navigation bar, and
                // the sheet must climb above the keyboard when it opens.
                .navigationBarsPadding()
                .imePadding()
                // F-16: several pending cards exceed the sheet's height — the last card's
                // buttons must be REACHABLE, so the content scrolls.
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                if (pending.size == 1) "1 decision needs you" else "${pending.size} decisions need you",
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                pending.forEach { approval ->
                    val resolvedBot = bots.firstOrNull { it.id == approval.botId }
                    ApprovalCardV2(
                        approval = approval,
                        enabled = enabled,
                        nowMs = nowMs,
                        onAllow = { onAllow(approval) },
                        onDeny = { onDeny(approval) },
                        onAlways = { onAlways(approval) },
                        api = api,
                        bot = resolvedBot,
                    )
                }
            }
        }
    }
}

/**
 * APPR-04 / gate D-06: creating a standing rule is a deliberate gesture. The card's
 * "always ▸" only opens this dialog; the rule itself is created by the 600 ms hold
 * inside it. Cancelling (release early, back, tap outside) never decides.
 */
@Composable
fun AlwaysAllowDialogV2(approval: ApprovalUi, onHoldConfirmed: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Always allow ${approval.toolName}?") },
        text = {
            Column {
                Text(
                    // D-AP-10/11: the rule is narrow when a target exists, and the phone's
                    // rules surface now exists — Hub ▸ Approval rules can remove it. The
                    // host falls back to a tool-only rule when no target applies, so the
                    // copy must not promise more narrowness than the rule has.
                    "Buddy will do this without asking again. This creates a narrow standing rule (same tool and target when one applies), and you can remove it in Hub ▸ Approval rules.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    HoldToAllowButton(onConfirmed = onHoldConfirmed)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Hold to confirm",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * A ring fills over [HoldConfirm.HOLD_MS] while pressed; releasing early cancels and
 * resets. Quarter-turns give a light tick; completion is the firm LongPress haptic so
 * "confirmed" feels different (R2-08). Lives here because the Approvals tab and the
 * decision-sheet always-flow open the same [AlwaysAllowDialogV2].
 */
@Composable
fun HoldToAllowButton(onConfirmed: () -> Unit) {
    var progress by remember { mutableStateOf(0f) }
    val haptic = LocalHapticFeedback.current
    // Captured for the draw scope, which cannot read the theme itself.
    val ringColor = MaterialTheme.colorScheme.secondary
    Box(
        modifier = Modifier
            .size(72.dp)
            .semantics { contentDescription = "Hold to always allow" }
            .pointerInput(Unit) {
                // Compose 1.7's PointerInputScope is not a CoroutineScope anymore — wrap in
                // one so the frame-loop can launch beside the restricted gesture scope.
                kotlinx.coroutines.coroutineScope {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        // State shared between the restricted gesture scope (which can only
                        // await pointer events) and the frame-loop job below.
                        val hold = HoldRun()
                        val fillJob = launch {
                            try {
                                val start = withFrameMillis { it }
                                while (true) {
                                    val now = withFrameMillis { it }
                                    val fraction = HoldConfirm.fraction(now - start)
                                    progress = fraction
                                    // Light ticks as the ring passes each quarter; the completion
                                    // haptic is a firm one so "confirmed" feels different.
                                    val reached = (fraction * HOLD_TICKS).toInt()
                                    if (reached > hold.ticks && fraction < 1f) {
                                        hold.ticks = reached
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    if (fraction >= 1f) {
                                        hold.completed.set(true)
                                        break
                                    }
                                }
                            } finally {
                                if (!hold.completed.get()) progress = 0f
                            }
                            if (hold.completed.get()) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onConfirmed()
                            }
                        }
                        // Releasing early — or the gesture being invalidated — cancels the fill.
                        try {
                            while (fillJob.isActive && currentEvent.changes.any { it.pressed }) {
                                awaitPointerEvent()
                            }
                        } finally {
                            if (!hold.completed.get()) {
                                fillJob.cancel()
                                progress = 0f
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
            drawArc(
                color = ringColor.copy(alpha = 0.30f),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = stroke,
            )
            if (progress > 0f) {
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * progress,
                    useCenter = false,
                    style = stroke,
                )
            }
        }
        Icon(Icons.Filled.Check, contentDescription = null, tint = ringColor)
    }
}

private const val HOLD_TICKS = 4

/** Gesture-side ↔ fill-loop shared state for one hold ([HoldToAllowButton]). */
private class HoldRun {
    val completed = AtomicBoolean(false)
    var ticks = 0
}
