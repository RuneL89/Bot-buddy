package com.botbuddy.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ActivityStore
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.ApprovalUi
import com.botbuddy.mobile.data.ApprovalsStore
import com.botbuddy.mobile.data.HoldConfirm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Approval cards, identical policy to the desktop: tone follows the action class
 * (A5 payments red, A4 deletes/security amber, other classes cyan), and a decision
 * goes straight to the laptop's policy engine.
 */
@Composable
fun ApprovalsScreen(
    api: ApiClient,
    approvals: ApprovalsStore,
    activity: ActivityStore,
    onToast: (String) -> Unit,
) {
    val pending by approvals.pending.collectAsState()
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

    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching { approvals.load(api.request("/approvals")) }
        }
    }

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
                approvals.onExpiredOrGone(id)
                onToast(if (decision == "allow") "Allowed ($scopeValue)" else "Denied")
            } catch (throwable: Exception) {
                onToast(throwable.message ?: "decision failed")
            } finally {
                deciding = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("Approvals", style = MaterialTheme.typography.titleLarge)
        Text(
            if (pending.isEmpty()) "Nothing is waiting on you." else "${pending.size} waiting on you",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
            items(pending, key = { it.id }) { approval ->
                ApprovalCard(
                    approval = approval,
                    enabled = !deciding,
                    nowMs = nowMs,
                    onAllow = { decide(approval.id, "allow", "once") },
                    // A plain tap never decides — it explains what "Always" means first.
                    onAlways = { alwaysTarget = approval },
                    onDeny = { decide(approval.id, "deny", "once") },
                )
            }
        }
    }

    alwaysTarget?.let { approval ->
        AlwaysAllowDialog(
            approval = approval,
            onHoldConfirmed = {
                alwaysTarget = null // dismiss, then decide exactly as the old path did
                decide(approval.id, "allow", "always")
            },
            onDismiss = { alwaysTarget = null },
        )
    }
}

@Composable
private fun toneBorder(actionClass: String) = when (actionClass) {
    "A5" -> MaterialTheme.colorScheme.error
    "A4" -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.secondary
}

@Composable
private fun ApprovalCard(approval: ApprovalUi, enabled: Boolean, nowMs: Long, onAllow: () -> Unit, onAlways: () -> Unit, onDeny: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, toneBorder(approval.actionClass)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    approval.actionClass,
                    style = MaterialTheme.typography.labelSmall,
                    color = toneBorder(approval.actionClass),
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 6.dp, vertical = 2.dp),
                )
                // HW-7: the host's human title ("Run command") since sprint 5; the local
                // humaniser covers older hosts.
                Text(approval.displayTitle, style = MaterialTheme.typography.titleSmall)
            }
            Spacer(Modifier.height(6.dp))
            if (approval.riskSummary.isNotBlank()) {
                Text(approval.riskSummary, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (approval.expiresAt.isBlank()) "waits for you" else "expires ${formatExpiry(approval.expiresAt, nowMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAllow, enabled = enabled) { Text("Allow once") }
                OutlinedButton(onClick = onAlways, enabled = enabled) { Text("Always allow") }
                OutlinedButton(onClick = onDeny, enabled = enabled) { Text("Deny", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

private fun formatExpiry(iso: String, nowMs: Long): String {
    val millis = runCatching { java.time.Instant.parse(iso).toEpochMilli() }.getOrNull() ?: return iso
    val minutes = (millis - nowMs) / 60_000
    return when {
        minutes <= 0 -> "now"
        minutes < 60 -> "in ${minutes}m"
        else -> "in ${minutes / 60}h ${minutes % 60}m"
    }
}

/**
 * APPR-04 (gate D-06): creating a standing rule is a deliberate gesture. The card button
 * only opens this sheet; the rule is created by the 600 ms hold below. Cancelling (release
 * early, back, tap outside) never decides.
 */
@Composable
private fun AlwaysAllowDialog(approval: ApprovalUi, onHoldConfirmed: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Always allow ${approval.toolName}?") },
        text = {
            Column {
                Text(
                    "Buddy will do this without asking again. You can undo it in Desktop ▸ Settings ▸ Rules.",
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

/** A ring fills over [HoldConfirm.HOLD_MS] while pressed; releasing early cancels and resets. */
@Composable
private fun HoldToAllowButton(onConfirmed: () -> Unit) {
    var progress by remember { mutableStateOf(0f) }
    val haptic = LocalHapticFeedback.current
    // Captured for the draw scope, which cannot read the theme itself.
    val ringColor = MaterialTheme.colorScheme.secondary
    androidx.compose.foundation.layout.Box(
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
    val completed = java.util.concurrent.atomic.AtomicBoolean(false)
    var ticks = 0
}
