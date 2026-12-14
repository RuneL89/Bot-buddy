package com.botbuddy.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.ApprovalRuleUi
import com.botbuddy.mobile.data.BotSummaryUi
import com.botbuddy.mobile.data.BotsStore
import com.botbuddy.mobile.data.RULE_MATCH_TYPES
import com.botbuddy.mobile.data.buildRuleBody
import com.botbuddy.mobile.data.filterRulesByBot
import com.botbuddy.mobile.data.parseRules
import com.botbuddy.mobile.data.ruleCreatedLabel
import com.botbuddy.mobile.data.ruleEffectLabel
import com.botbuddy.mobile.data.ruleExpiryLabel
import com.botbuddy.mobile.data.ruleScopeLabel
import com.botbuddy.mobile.data.validateNewRule
import com.botbuddy.mobile.ui.theme.success
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URLEncoder

/**
 * Hub ▸ Approval rules (docs/APPROVAL_POLICY_PLAN.md §2 D-AP-11, §4, §6): the phone's
 * full-parity rules screen. Lists the standing rules with bot filter chips, deletes one
 * behind a confirm dialog (`DELETE /rules/:id`), and adds one through a bottom sheet
 * (`POST /rules`: scope All bots / a bot, effect Allow / Ask first, match type Tool /
 * Path prefix / Domain / Command pattern / Recipient, value). The pure logic — parsing,
 * validation, body building, filtering, labels — lives in data/ApprovalRulesData.kt; the
 * screen stays thin. Writes are audited by the host as `phone:<device-id>`.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ApprovalRulesScreen(
    api: ApiClient,
    botsStore: BotsStore,
    onToast: (String) -> Unit,
    linkLive: Boolean,
    pendingCount: Int,
    onOpenDecisions: () -> Unit,
    onBack: () -> Unit = {},
) {
    val bots by botsStore.bots.collectAsState()
    var rules by remember { mutableStateOf<List<ApprovalRuleUi>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf("") }
    var retryTrigger by remember { mutableIntStateOf(0) }
    var selectedBotId by rememberSaveable { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<ApprovalRuleUi?>(null) }
    var deletingId by remember { mutableStateOf("") }
    var addOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Chips + the add sheet's bot picker need the inventory; pull it once if the shell's
    // connect refresh has not landed yet.
    LaunchedEffect(linkLive) {
        if (!linkLive || botsStore.bots.value.isNotEmpty()) return@LaunchedEffect
        runCatching { withContext(Dispatchers.IO) { botsStore.refresh(api) } }
    }
    // A saved filter for a bot that no longer exists falls back to All.
    LaunchedEffect(bots) {
        if (bots.isNotEmpty() && selectedBotId.isNotEmpty() && bots.none { it.id == selectedBotId }) {
            selectedBotId = ""
        }
    }

    // The 30 s pull loop (HubSettingsScreen/SkillsScreen pattern); linkLive re-keys it so
    // a reconnect re-pulls immediately and retryTrigger forces one.
    LaunchedEffect(linkLive, retryTrigger) {
        while (true) {
            try {
                val body = withContext(Dispatchers.IO) { api.request("/rules") }
                rules = parseRules(body)
                loaded = true
                loadError = ""
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Exception) {
                loaded = true
                loadError = throwable.message ?: "laptop unreachable"
            }
            delay(30_000)
        }
    }

    fun deleteRule(rule: ApprovalRuleUi) {
        if (deletingId.isNotEmpty()) return
        deletingId = rule.id
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    // Form encoding turns spaces into "+", wrong inside a path segment.
                    val encodedId = URLEncoder.encode(rule.id, "UTF-8").replace("+", "%20")
                    api.request("/rules/$encodedId", "DELETE")
                }
                deleteTarget = null
                onToast("Rule deleted")
                retryTrigger++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Exception) {
                onToast("Delete failed: ${throwable.message ?: "unknown error"}".take(120))
            } finally {
                deletingId = ""
            }
        }
    }

    // F-03: bar and content stacked in one Column (weight(1f)) — the scroll never draws
    // over the top bar.
    Column(modifier = Modifier.fillMaxSize()) {
        ShellTopBar(
            title = "Approval rules",
            linkLive = linkLive,
            pendingCount = pendingCount,
            onOpenDecisions = onOpenDecisions,
            onBack = onBack,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = selectedBotId.isEmpty(),
                onClick = { selectedBotId = "" },
                label = { Text("All") },
            )
            bots.forEach { bot ->
                FilterChip(
                    selected = selectedBotId == bot.id,
                    onClick = { selectedBotId = bot.id },
                    label = { Text(bot.name.ifBlank { bot.slug }) },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Standing rules skip the card (Allow) or always ask (Ask first). Payments and hard limits still apply.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { addOpen = true },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("+ Add rule") }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                !loaded -> item {
                    Text(
                        "Loading rules…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                loadError.isNotEmpty() && rules.isEmpty() -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            loadError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        OutlinedButton(
                            onClick = { retryTrigger++ },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Retry") }
                    }
                }
                else -> {
                    if (loadError.isNotEmpty()) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    "Couldn't refresh: $loadError",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                OutlinedButton(
                                    onClick = { retryTrigger++ },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) { Text("Retry") }
                            }
                        }
                    }
                    val visible = filterRulesByBot(rules, selectedBotId)
                    if (visible.isEmpty()) {
                        item {
                            val selected = bots.firstOrNull { it.id == selectedBotId }
                            Text(
                                when {
                                    rules.isEmpty() -> "No standing rules yet. Use + Add rule to create one."
                                    selected != null -> "No rules for ${selected.name.ifBlank { selected.slug }}."
                                    else -> "No rules match this filter."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        items(visible, key = { it.id }) { rule ->
                            ApprovalRuleCard(
                                rule = rule,
                                deleteBusy = deletingId.isNotEmpty(),
                                deleting = deletingId == rule.id,
                                onDelete = { deleteTarget = rule },
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }

    deleteTarget?.let { rule ->
        AlertDialog(
            onDismissRequest = { if (deletingId.isEmpty()) deleteTarget = null },
            title = { Text("Delete this rule?") },
            text = {
                Text(
                    "\"${rule.label.ifBlank { rule.matchSummary }}\" will stop applying — Buddy will ask or allow by the normal policy again.",
                )
            },
            confirmButton = {
                TextButton(
                    enabled = deletingId.isEmpty(),
                    onClick = { deleteRule(rule) },
                ) {
                    Text(
                        if (deletingId == rule.id) "Deleting…" else "Delete",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = deletingId.isEmpty(),
                    onClick = { deleteTarget = null },
                ) { Text("Cancel") }
            },
        )
    }

    if (addOpen) {
        AddRuleSheet(
            api = api,
            bots = bots,
            onDismiss = { addOpen = false },
            onSaved = {
                addOpen = false
                onToast("Rule added")
                retryTrigger++
            },
        )
    }
}

/** One standing rule card: label, effect badge, scope, match summary, created date, Delete. */
@Composable
private fun ApprovalRuleCard(
    rule: ApprovalRuleUi,
    deleteBusy: Boolean,
    deleting: Boolean,
    onDelete: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    rule.label.ifBlank { rule.matchSummary },
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                EffectChip(rule.effect)
            }
            Text(
                ruleScopeLabel(rule),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(rule.matchSummary, style = MaterialTheme.typography.bodySmall)
            val created = ruleCreatedLabel(rule.createdAt)
            val until = ruleExpiryLabel(rule.expiresAt)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    if (created.isNotBlank()) {
                        Text(
                            "Created $created",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // Temporary rules must never look permanent: the expiry sits on its
                    // own amber line ("until 31 Dec 2026").
                    if (until.isNotBlank()) {
                        Text(
                            until,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
                TextButton(
                    onClick = onDelete,
                    enabled = !deleteBusy,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        if (deleting) "Deleting…" else "Delete",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

/** Allow (success green) / Ask first (amber) word badge. */
@Composable
private fun EffectChip(effect: String) {
    val color: Color = if (effect == "allow") MaterialTheme.colorScheme.success else MaterialTheme.colorScheme.tertiary
    Text(
        ruleEffectLabel(effect),
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/**
 * The add-rule form as a bottom sheet: scope chips (All bots / each bot), effect chips
 * (Allow / Ask first), match-type chips (Tool / Path prefix / Domain / Command pattern /
 * Recipient), the value field with inline validation + server errors, and Save/Cancel.
 * Busy-disabled while the POST is in flight; the sheet dismisses only when idle.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun AddRuleSheet(
    api: ApiClient,
    bots: List<BotSummaryUi>,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    // "" = All bots (global scope); otherwise the selected bot's id.
    var scopePick by remember { mutableStateOf("") }
    var effect by remember { mutableStateOf("allow") }
    var matchType by remember { mutableStateOf("tool") }
    var value by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val selectedType = RULE_MATCH_TYPES.firstOrNull { it.key == matchType } ?: RULE_MATCH_TYPES.first()

    fun submit() {
        if (saving) return
        val invalid = validateNewRule(effect, matchType, value)
        if (invalid != null) {
            error = invalid
            return
        }
        val botId = if (scopePick.isNotEmpty()) scopePick else null
        val body = buildRuleBody(
            scope = if (botId != null) "bot" else "global",
            botId = botId,
            effect = effect,
            matchType = matchType,
            value = value,
        )
        error = null
        saving = true
        coroutineScope.launch {
            try {
                withContext(Dispatchers.IO) { api.request("/rules", "POST", body) }
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Exception) {
                error = throwable.message ?: "Couldn't save the rule"
            } finally {
                saving = false
            }
        }
    }

    ModalBottomSheet(onDismissRequest = { if (!saving) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "Add approval rule",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                "Allow skips the card for matching actions; Ask first always asks. Payments and the deny list still apply.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("Scope", style = MaterialTheme.typography.labelMedium)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = scopePick.isEmpty(),
                    onClick = { scopePick = "" },
                    label = { Text("All bots") },
                    enabled = !saving,
                )
                bots.forEach { bot ->
                    FilterChip(
                        selected = scopePick == bot.id,
                        onClick = { scopePick = bot.id },
                        label = { Text(bot.name.ifBlank { bot.slug }) },
                        enabled = !saving,
                    )
                }
            }
            Text("Effect", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = effect == "allow",
                    onClick = { effect = "allow"; error = null },
                    label = { Text("Allow") },
                    enabled = !saving,
                )
                FilterChip(
                    selected = effect == "ask",
                    onClick = { effect = "ask"; error = null },
                    label = { Text("Ask first") },
                    enabled = !saving,
                )
            }
            Text("Match type", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RULE_MATCH_TYPES.forEach { type ->
                    FilterChip(
                        selected = matchType == type.key,
                        onClick = { matchType = type.key; error = null },
                        label = { Text(type.label) },
                        enabled = !saving,
                    )
                }
            }
            OutlinedTextField(
                value = value,
                onValueChange = {
                    value = it
                    if (error != null) error = null
                },
                label = { Text("Value") },
                placeholder = { Text(selectedType.hint) },
                singleLine = true,
                enabled = !saving,
                isError = error != null,
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !saving,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("Cancel") }
                Button(
                    onClick = { submit() },
                    enabled = !saving,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text(if (saving) "Saving…" else "Save") }
            }
        }
    }
}
