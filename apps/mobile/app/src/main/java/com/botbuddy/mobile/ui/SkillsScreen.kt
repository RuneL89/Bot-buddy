package com.botbuddy.mobile.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.AvailablePluginUi
import com.botbuddy.mobile.data.MarketplaceUi
import com.botbuddy.mobile.data.McpServerUi
import com.botbuddy.mobile.data.PAYMENT_TOOL_ENTRY
import com.botbuddy.mobile.data.PluginUi
import com.botbuddy.mobile.data.SkillsStore
import com.botbuddy.mobile.data.botToolsPath
import com.botbuddy.mobile.data.isPaymentEntry
import com.botbuddy.mobile.data.parseDisabledTools
import com.botbuddy.mobile.data.serverEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URLEncoder

/**
 * Hub ▸ Skills & plugins (docs/SKILLS_PHONE_PLAN.md §4, SP-03…SP-05): everything the
 * laptop's runs can use, browsed read-only — MCP servers, installed plugins with their
 * marketplaces (+ an on-demand read-only availability list), skills (name + description
 * only; body_md never leaves the desktop) — and the per-bot tool toggles matrix, the
 * phone adaptation of the desktop's table: bot-selector chips, one full-width switch row
 * per MCP server, the payment tool locked "Always on · carded" (D-SP-2), a read-only
 * disclosure for non-server entries, and the effective summary.
 *
 * The screen's only write is PUT /bots/:id/tools (full-list replace, ≤200): confirm-
 * then-update (D-SP-6) — no optimistic flip, the switch moves when the route's answer
 * lands and reverts by never having moved on failure. Plugin install/enable, marketplace
 * add, MCP add/remove and skills authoring stay desktop-only; nothing here offers them.
 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SkillsScreen(
    api: ApiClient,
    skills: SkillsStore,
    onToast: (String) -> Unit,
    linkLive: Boolean,
    pendingCount: Int,
    onOpenDecisions: () -> Unit,
    onBack: () -> Unit = {},
) {
    // F-03: bar and content stacked in one Column (weight(1f)) — the scroll never draws
    // over the top bar.
    Column(modifier = Modifier.fillMaxSize()) {
        ShellTopBar(
            title = "Skills & plugins",
            linkLive = linkLive,
            pendingCount = pendingCount,
            onOpenDecisions = onOpenDecisions,
            onBack = onBack,
        )

        val mcpServers by skills.mcpServers.collectAsState()
        val installedPlugins by skills.plugins.collectAsState()
        val marketplaces by skills.marketplaces.collectAsState()
        val skillList by skills.skills.collectAsState()
        val bots by skills.bots.collectAsState()
        val disabledByBot by skills.disabledByBot.collectAsState()
        val busyByBot by skills.busyByBot.collectAsState()
        val availableByMarketplace by skills.availableByMarketplace.collectAsState()
        val extensionsReady by skills.extensionsReady.collectAsState()
        val skillsReady by skills.skillsReady.collectAsState()
        val botsReady by skills.botsReady.collectAsState()

        var loadError by remember { mutableStateOf("") }
        var retryTrigger by remember { mutableIntStateOf(0) }
        // The selected bot (Saveable: tab switches keep the owner's bot); "" = not chosen yet.
        var selectedBotId by rememberSaveable { mutableStateOf("") }
        // The one marketplace whose read-only availability list is open.
        var expandedMarketplace by rememberSaveable { mutableStateOf("") }
        var availabilityLoading by remember { mutableStateOf(false) }
        var availabilityError by remember { mutableStateOf("") }
        // D-SP-6's inline feedback: the toggle's failure/reason line lives under the matrix.
        var toolsError by remember { mutableStateOf("") }

        val scope = rememberCoroutineScope()
        val view = LocalView.current

        // The 30 s pull loop (HubSettingsScreen pattern): the three read-only lists, the
        // bots, and each bot's tools list (skipping a bot whose PUT is in flight so a poll
        // never clobbers a pending confirm-then-update answer). linkLive re-keys it so a
        // reconnect re-pulls immediately.
        LaunchedEffect(linkLive, retryTrigger) {
            while (true) {
                try {
                    val mcpBody = withContext(Dispatchers.IO) { api.request("/zcode/mcp") }
                    skills.loadMcpServers(mcpBody)
                    val pluginsBody = withContext(Dispatchers.IO) { api.request("/zcode/plugins") }
                    skills.loadPlugins(pluginsBody)
                    val skillsBody = withContext(Dispatchers.IO) { api.request("/skills") }
                    skills.loadSkills(skillsBody)
                    val botsBody = withContext(Dispatchers.IO) { api.request("/bots") }
                    skills.loadBots(botsBody)
                    loadError = ""
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (throwable: Exception) {
                    loadError = throwable.message ?: "laptop unreachable"
                }
                for (bot in skills.bots.value) {
                    if (skills.isBusy(bot.id)) continue
                    try {
                        val body = withContext(Dispatchers.IO) { api.request(botToolsPath(bot.id)) }
                        skills.adoptTools(bot.id, parseDisabledTools(body))
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (throwable: Exception) {
                        // Route not answered — the honest "unavailable" state, never all-on.
                        skills.adoptTools(bot.id, null)
                    }
                }
                delay(30_000)
            }
        }

        // Primary bot preselected: the host answers creation-ordered and the first bot is
        // the primary; re-selecting falls back to it if the saved id no longer resolves.
        LaunchedEffect(bots) {
            if (bots.isNotEmpty() && bots.none { it.id == selectedBotId }) {
                selectedBotId = bots.first().id
            }
        }

        /** One toggle = read → flip → PUT through the store (D-SP-6/7), with its feedback. */
        fun submitToggle(botId: String, entry: String, enable: Boolean) {
            if (skills.isBusy(botId)) return
            scope.launch {
                when (val outcome = skills.toggle(api, botId, entry, enable)) {
                    is SkillsStore.ToggleOutcome.Applied -> {
                        toolsError = ""
                        view.hapticApprove()
                        onToast(if (enable) "Enabled for that bot's new runs" else "Disabled for that bot's new runs")
                    }
                    is SkillsStore.ToggleOutcome.Refused -> {
                        toolsError = outcome.reason
                        view.hapticDeny()
                    }
                    is SkillsStore.ToggleOutcome.Failed -> {
                        toolsError = outcome.message
                        view.hapticDeny()
                        onToast("Tool toggle failed: ${outcome.message}".take(120))
                    }
                }
            }
        }

        /** Expand/collapse one marketplace's read-only availability list (fetch on open). */
        fun openMarketplace(id: String) {
            val next = if (expandedMarketplace == id) "" else id
            expandedMarketplace = next
            availabilityError = ""
            if (next.isEmpty()) return
            scope.launch {
                availabilityLoading = true
                try {
                    val body = withContext(Dispatchers.IO) {
                        api.request("/zcode/plugins/available?marketplace=${URLEncoder.encode(next, "UTF-8")}")
                    }
                    skills.loadAvailable(next, body)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (throwable: Exception) {
                    availabilityError = throwable.message ?: "marketplace read failed"
                } finally {
                    availabilityLoading = false
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (loadError.isNotEmpty()) {
                Text(loadError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = { retryTrigger++ }) { Text("Retry") }
            }

            // ---- 1 · MCP servers (read-only) ----
            SectionTitle("MCP servers")
            if (mcpServers.isEmpty()) {
                MutedLine(if (extensionsReady) "No MCP servers listed yet." else "…")
            } else {
                mcpServers.forEach { server -> McpServerRow(server) }
            }

            // ---- 2 · Plugins + marketplaces (read-only) ----
            SectionTitle("Plugins")
            if (installedPlugins.isEmpty()) {
                MutedLine(if (extensionsReady) "No plugins installed." else "…")
            } else {
                installedPlugins.forEach { plugin -> PluginRow(plugin) }
            }
            SectionTitle("Marketplaces")
            if (marketplaces.isEmpty()) {
                MutedLine(if (extensionsReady) "No marketplaces added." else "…")
            } else {
                marketplaces.forEach { marketplace ->
                    MarketplaceRow(marketplace, expandedMarketplace == marketplace.id, onClick = { openMarketplace(marketplace.id) })
                }
                if (expandedMarketplace.isNotEmpty()) {
                    if (availabilityError.isNotEmpty()) {
                        Text(
                            "Marketplace read failed: $availabilityError",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        val available = availableByMarketplace[expandedMarketplace] ?: emptyList()
                        if (available.isEmpty()) {
                            MutedLine(if (availabilityLoading) "Loading plugins…" else "Nothing listed in this marketplace.")
                        } else {
                            available.forEach { row -> AvailablePluginRow(row) }
                        }
                    }
                }
            }

            // ---- 3 · Skills (read-only; body_md stays desktop-side) ----
            SectionTitle("Skills")
            Text(
                "Reusable instructions a new session receives — managed on the desktop.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (skillList.isEmpty()) {
                MutedLine(if (skillsReady) "No skills saved yet." else "…")
            } else {
                skillList.forEach { skill ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Text(skill.name.ifBlank { "Skill" }, style = MaterialTheme.typography.titleSmall)
                            if (skill.description.isNotBlank()) {
                                Text(
                                    skill.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            // ---- 4 · Per-bot tool toggles (the one interactive section) ----
            SectionTitle("Per-bot tool toggles")
            Text(
                "Off = passed to that bot's runs as --disallowed-tools, so Buddy cannot call it. " +
                    "Payment tools (A5) are always carded and never disableable.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (toolsError.isNotEmpty()) {
                Text(toolsError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (bots.isEmpty()) {
                MutedLine(if (botsReady) "No bots found." else "…")
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    bots.forEach { bot ->
                        FilterChip(
                            selected = bot.id == selectedBotId,
                            onClick = { selectedBotId = bot.id },
                            label = { Text(bot.name.ifBlank { bot.slug }, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
                val selectedBot = bots.firstOrNull { it.id == selectedBotId }
                if (selectedBot != null) {
                    val list = disabledByBot[selectedBot.id]
                    val busy = busyByBot[selectedBot.id] ?: false
                    val unavailable = list == null
                    val disabled = list ?: emptyList()

                    // Payment row first, locked (D-SP-2): "Always on · carded" with a
                    // disabled switch; a STORED payment-family entry renders loud with the
                    // one re-enable action instead (desktop parity :439-460). The exact
                    // stored entry is re-enabled — pay_with_saved_card when present, else
                    // whichever family entry the list carries.
                    val storedPaymentEntry =
                        disabled.firstOrNull { it == PAYMENT_TOOL_ENTRY }
                            ?: disabled.firstOrNull { isPaymentEntry(it) }
                    val paymentStored = storedPaymentEntry != null
                    if (storedPaymentEntry != null) {
                        PaymentDisabledCard(
                            busy = busy,
                            onReEnable = { submitToggle(selectedBot.id, storedPaymentEntry, true) },
                        )
                    } else {
                        ToolRow(
                            title = "pay_with_saved_card",
                            tag = "payment · A5",
                            tagColor = MaterialTheme.colorScheme.error,
                            description = "Executes a saved-card payment — always behind an approval card + one-time token.",
                            stateLine = if (unavailable) null else "Always on · carded",
                            checked = !unavailable, // never rendered as off: the switch is disabled
                            enabled = false, // never disableable — the switch can't flip a payment entry
                            unavailable = unavailable,
                            onToggle = { },
                        )
                    }

                    // One row per MCP server: switch ON = allowed, OFF = disabled for that
                    // bot's new runs; core servers toggle like any other (desktop parity).
                    mcpServers.forEach { server ->
                        val entry = serverEntry(server.name)
                        ToolRow(
                            title = server.name,
                            tag = if (server.botbuddy) "core" else "mcp",
                            tagColor = if (server.botbuddy) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                            description = if (server.botbuddy) "Bot Buddy core server — all of its tools" else "External server · ${server.command}",
                            stateLine = null,
                            checked = !unavailable && entry !in disabled,
                            enabled = !unavailable && !busy,
                            unavailable = unavailable,
                            onToggle = { enable -> submitToggle(selectedBot.id, entry, enable) },
                        )
                    }

                    // Non-server entries disclosure (desktop :497-522): never silently
                    // hidden, never silently dropped by a phone PUT.
                    val others = disabled.filter { entry ->
                        entry != PAYMENT_TOOL_ENTRY && mcpServers.none { serverEntry(it.name) == entry }
                    }
                    if (others.isNotEmpty()) {
                        Text(
                            "Other disabled entries (${others.size})",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.semantics { heading() },
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            others.forEach { entry -> EntryChip(entry) }
                        }
                    }

                    // Effective summary line + the payment warning when applicable.
                    Text(
                        when {
                            unavailable -> "Tools state unavailable for this bot"
                            disabled.isEmpty() -> "nothing disabled"
                            else -> "${disabled.size} disabled"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (unavailable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (paymentStored) {
                        Text(
                            "a payment tool is disabled — re-enable it to keep payments carded",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** A section heading (A11Y-02): TalkBack jumps between sections by heading. */
@Composable
private fun SectionTitle(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
}

/** Loading ("…") and empty lines share one muted style. */
@Composable
private fun MutedLine(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** A tiny word badge (core / mcp / on / off / payment · A5 / unavailable). */
@Composable
private fun TagChip(text: String, color: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** One MCP server's read-only row: name + core/mcp badge, command line, env key NAMES only. */
@Composable
private fun McpServerRow(server: McpServerUi) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(server.name, style = MaterialTheme.typography.titleSmall)
                TagChip(if (server.botbuddy) "core" else "mcp", if (server.botbuddy) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val commandLine = listOf(server.command, *server.args.toTypedArray())
                .filter { it.isNotBlank() }
                .joinToString(" ")
            if (commandLine.isNotBlank()) {
                Text(
                    commandLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (server.envKeys.isNotEmpty()) {
                Text(
                    "env: ${server.envKeys.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** One installed plugin's read-only row: name, version, "from <marketplace>", on/off badge. */
@Composable
private fun PluginRow(plugin: PluginUi) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(plugin.name, style = MaterialTheme.typography.titleSmall)
                Text(
                    buildString {
                        if (plugin.version.isNotBlank()) append("v${plugin.version} ")
                        if (plugin.marketplace.isNotBlank()) append("· from ${plugin.marketplace}")
                    }.trim(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TagChip(
                if (plugin.enabled) "on" else "off",
                if (plugin.enabled) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** One marketplace row — clickable, expanding the read-only availability list below. */
@Composable
private fun MarketplaceRow(marketplace: MarketplaceUi, expanded: Boolean, onClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(marketplace.name.ifBlank { marketplace.id }, style = MaterialTheme.typography.titleSmall)
                Text(
                    "${marketplace.pluginCount} plugin${if (marketplace.pluginCount == 1) "" else "s"} · ${marketplace.source}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                if (expanded) "Hide" else "Browse",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
    }
}

/**
 * One availability row — informational only: an uninstalled plugin renders
 * "not installed — install on the desktop" and NO install control exists anywhere.
 */
@Composable
private fun AvailablePluginRow(row: AvailablePluginUi) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(row.name, style = MaterialTheme.typography.titleSmall)
                TagChip(
                    if (row.installed) "installed" else "not installed — install on the desktop",
                    if (row.installed) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (row.description.isNotBlank()) {
                Text(
                    row.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * One matrix row: label + tag, a description line, the honest "unavailable" badge when
 * the bot's tools route failed, and the trailing Switch. Switch ON = allowed, OFF =
 * disabled. Confirm-then-update: [enabled] is false while the bot's PUT is in flight or
 * the state is unavailable, and the checked value only moves when the store adopts the
 * route's answer (D-SP-6).
 */
@Composable
private fun ToolRow(
    title: String,
    tag: String?,
    tagColor: Color,
    description: String,
    stateLine: String?,
    checked: Boolean,
    enabled: Boolean,
    unavailable: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    tag?.let { TagChip(it, tagColor) }
                    if (unavailable) TagChip("unavailable", MaterialTheme.colorScheme.error)
                }
                if (description.isNotBlank()) {
                    Text(
                        description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                stateLine?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                }
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = checked,
                onCheckedChange = if (enabled) onToggle else null,
                enabled = enabled,
            )
        }
    }
}

/**
 * The loud stored-payment state (desktop :439-452): the payment-family entry sits in the
 * bot's disabled list, so payments would run WITHOUT the card — the row says so in the
 * error tone and offers exactly one action, re-enable. Never a toggle.
 */
@Composable
private fun PaymentDisabledCard(busy: Boolean, onReEnable: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.10f),
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("pay_with_saved_card", style = MaterialTheme.typography.titleSmall)
                TagChip("payment · A5", MaterialTheme.colorScheme.error)
            }
            Text(
                "payment tool disabled — re-enable to keep payments carded",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = onReEnable, enabled = !busy) {
                Text("Re-enable (was disabled)", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** A raw stored entry, read-only — the "Other disabled entries" chip list. */
@Composable
private fun EntryChip(entry: String) {
    Text(
        entry,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}
