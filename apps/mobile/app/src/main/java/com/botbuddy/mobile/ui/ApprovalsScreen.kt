package com.botbuddy.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ActivityStore
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.ApprovalUi
import com.botbuddy.mobile.data.ApprovalsStore
import com.botbuddy.mobile.ui.theme.Cyan
import com.botbuddy.mobile.ui.theme.Danger
import com.botbuddy.mobile.ui.theme.Warn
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
                    onAlways = { decide(approval.id, "allow", "always") },
                    onDeny = { decide(approval.id, "deny", "once") },
                )
            }
        }
    }
}

private fun toneBorder(actionClass: String) = when (actionClass) {
    "A5" -> Danger
    "A4" -> Warn
    else -> Cyan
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
                Text(approval.toolName, style = MaterialTheme.typography.titleSmall)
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
