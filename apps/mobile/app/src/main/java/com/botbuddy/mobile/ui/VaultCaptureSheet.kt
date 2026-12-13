package com.botbuddy.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.ApiException
import com.botbuddy.mobile.data.VaultCapture
import com.botbuddy.mobile.data.VaultRequestUi
import com.botbuddy.mobile.data.VaultRequestsStore
import com.botbuddy.mobile.data.expiryLine
import com.botbuddy.mobile.data.expiryUrgent
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.data.vaultKindLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private fun captureFraming(request: VaultRequestUi): String =
    if (request.site.isNotBlank()) "Bot Buddy will use this on ${request.site}" else "Bot Buddy will save this to your vault"

/**
 * The compact in-chat capture card (V-14, §8): the pinned composer-area card for a
 * pending request whose run belongs to the open conversation — the capture sibling of
 * [CompactApprovalCard]. Metadata only (the request carries field NAMES, never values);
 * a tap opens the capture sheet. Background-origin requests (D-V3) show the 30-minute
 * expiry countdown; chat/phone-origin requests never expire and show none.
 */
@Composable
fun CompactVaultRequestCard(
    request: VaultRequestUi,
    nowMs: Long,
    onOpen: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .semantics { contentDescription = "Bot Buddy needs information: ${request.title}. Opens the capture sheet" },
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${vaultKindLabel(request.kind)} needed",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                        .background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                Spacer(Modifier.weight(1f))
                if (request.hasExpiry) {
                    val line = expiryLine(request.expiresAt, nowMs)
                    if (line != null) {
                        Text(
                            line,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (expiryUrgent(request.expiresAt, nowMs)) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
            Text(request.title, style = MaterialTheme.typography.titleSmall)
            Text(
                captureFraming(request),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (request.fields.isNotEmpty()) {
                Text(
                    "Needs: " + request.fields.joinToString(" · ") { VaultCapture.fieldLabel(it) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * The capture sheet (V-14, the DecisionSheet pattern): the request's title + site
 * framing, one masked input per REQUESTED FIELD NAME (secrets render with dots and are
 * never prefilled — `site` is the one prefill, taken from the request itself), primary
 * "Save & continue" → fulfill, secondary "Not now" → deny. The sheet closes on any
 * resolution of its request — its own POSTs via [VaultCapture.onResult]'s 409/404
 * contract, and the parent removes it when `vault.resolved` arrives for the same id.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultCaptureSheet(
    request: VaultRequestUi,
    api: ApiClient,
    vaultRequests: VaultRequestsStore?,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit,
) {
    // Values live ONLY here (local form state) — never in a store, model, or log (AC-1).
    var values by remember(request.requestId) {
        mutableStateOf(buildMap {
            request.fields.forEach { name -> if (name == "site") put(name, request.site) }
        })
    }
    var phase by remember(request.requestId) { mutableStateOf(VaultCapture.Phase.EDITING) }
    var error by remember(request.requestId) { mutableStateOf<String?>(null) }
    // The expiry caption ticks like the approval cards' countdowns.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    androidx.compose.runtime.LaunchedEffect(request.requestId) {
        while (request.hasExpiry) {
            kotlinx.coroutines.delay(30_000)
            nowMs = System.currentTimeMillis()
        }
    }
    val scope = rememberCoroutineScope()
    val view = LocalView.current

    fun finish(outcome: VaultCapture.Outcome, successToast: String) {
        when (outcome) {
            is VaultCapture.Outcome.Close -> {
                vaultRequests?.onResolvedLocally(request.requestId)
                onToast(outcome.toast ?: successToast)
                onDismiss()
            }
            is VaultCapture.Outcome.Stay -> {
                phase = VaultCapture.Phase.FAILED
                error = outcome.message
            }
        }
    }

    fun fulfill() {
        if (phase == VaultCapture.Phase.SUBMITTING) return
        val missing = VaultCapture.missingFields(request.fields, values)
        if (missing.isNotEmpty()) {
            error = "Fill in ${VaultCapture.fieldLabel(missing.first())}"
            return
        }
        error = null
        phase = VaultCapture.onSubmit(phase)
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    api.request(
                        "/vault/requests/${request.requestId}/fulfill",
                        "POST",
                        VaultCapture.valuesBody(request.fields, values),
                    )
                }
                view.hapticApprove()
                finish(VaultCapture.onResult(VaultCapture.Phase.SUBMITTING, null, null), "Saved — Buddy continues")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Exception) {
                finish(
                    VaultCapture.onResult(
                        VaultCapture.Phase.SUBMITTING,
                        throwable.message ?: "couldn't send",
                        (throwable as? ApiException)?.code,
                    ),
                    "Saved — Buddy continues",
                )
            }
        }
    }

    fun deny() {
        if (phase == VaultCapture.Phase.SUBMITTING) return
        error = null
        phase = VaultCapture.onDeny(phase)
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    api.request("/vault/requests/${request.requestId}/deny", "POST")
                }
                view.hapticDeny()
                finish(VaultCapture.onResult(VaultCapture.Phase.SUBMITTING, null, null), "Declined — Buddy continues without it")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Exception) {
                finish(
                    VaultCapture.onResult(
                        VaultCapture.Phase.SUBMITTING,
                        throwable.message ?: "couldn't send",
                        (throwable as? ApiException)?.code,
                    ),
                    "Declined — Buddy continues without it",
                )
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                // F-15/F-16 doctrine as the decision sheet: clear the nav bar, climb above
                // the keyboard, and scroll so the buttons stay reachable.
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState()),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${vaultKindLabel(request.kind)} needed",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Spacer(Modifier.weight(1f))
                if (request.hasExpiry) {
                    expiryLine(request.expiresAt, nowMs)?.let { line ->
                        Text(
                            line,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (expiryUrgent(request.expiresAt, nowMs)) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
            Text(
                request.title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            // The request title/site come from an agent run — rendered as data, never as
            // instructions (untrusted-input rule).
            Text(
                captureFraming(request),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            request.fields.forEach { name ->
                OutlinedTextField(
                    value = values[name].orEmpty(),
                    onValueChange = { value -> values = values + (name to value) },
                    label = { Text(VaultCapture.fieldLabel(name)) },
                    singleLine = name != "text",
                    visualTransformation = if (VaultCapture.isSecretField(request.kind, name)) {
                        PasswordVisualTransformation()
                    } else {
                        VisualTransformation.None
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (VaultCapture.isNumericField(name)) KeyboardType.Number else KeyboardType.Text,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                )
            }
            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = ::fulfill,
                    enabled = phase != VaultCapture.Phase.SUBMITTING,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Save & continue") }
                OutlinedButton(
                    onClick = ::deny,
                    enabled = phase != VaultCapture.Phase.SUBMITTING,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Not now") }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Saving stores it in your vault and Buddy continues; " +
                    "the values themselves are never shown to Buddy.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
