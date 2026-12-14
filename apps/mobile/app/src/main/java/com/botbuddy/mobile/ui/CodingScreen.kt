package com.botbuddy.mobile.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.botbuddy.mobile.data.FolderChoice
import com.botbuddy.mobile.data.ModelOption
import com.botbuddy.mobile.data.filterModelOptions
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.data.parseFolders
import com.botbuddy.mobile.data.parseModelOptions
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Coding v2 (R3-05, AUTO-04): the blind Windows-path field becomes a bounded project
 * picker — recent projects one tap away, drill-down listing from the laptop's configured
 * roots (HW-3) — plus model selection, and after start an in-place task link that jumps
 * to the run's live card in Tasks. The prompt field and the full-auto start are unchanged.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CodingScreen(
    api: ApiClient,
    onToast: (String) -> Unit,
    onOpenTasks: (String) -> Unit,
    linkLive: Boolean = true,
    pendingCount: Int = 0,
    onOpenDecisions: () -> Unit = {},
    onBack: () -> Unit = {},
    botsStore: BotsStore? = null,
) {
    val fallbackBots = remember { kotlinx.coroutines.flow.MutableStateFlow<List<BotSummaryUi>>(emptyList()) }
    val bots by (botsStore?.bots ?: fallbackBots).collectAsState()
    var selectedBotId by rememberSaveable { mutableStateOf("") }
    var botMenuOpen by remember { mutableStateOf(false) }
    val primaryBot = bots.firstOrNull { it.isPrimary } ?: bots.firstOrNull()
    val effectiveBot = bots.firstOrNull { it.id == selectedBotId } ?: primaryBot
    val effectiveBotId = effectiveBot?.id.orEmpty()
    val effectiveBotName = effectiveBot?.name?.ifBlank { null } ?: "Bot Buddy"

    var projectPath by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // HW-3 browser state: the current page (roots+recent, or one listing).
    var roots by remember { mutableStateOf<List<FolderChoice>>(emptyList()) }
    var recent by remember { mutableStateOf<List<FolderChoice>>(emptyList()) }
    var current by remember { mutableStateOf<com.botbuddy.mobile.data.FolderCurrent?>(null) }
    var browseError by remember { mutableStateOf("") }
    // The started run's task: the in-place link to Tasks (progress lives there).
    var startedTaskId by remember { mutableStateOf<String?>(null) }
    // Model selector: fetched when the menu opens, same refetch-on-open rule as chat.
    var models by remember { mutableStateOf<List<ModelOption>>(emptyList()) }
    var modelRef by remember { mutableStateOf("") }
    var modelsOpen by remember { mutableStateOf(false) }

    fun openFolders(path: String?) {
        scope.launch {
            try {
                val body = withContext(Dispatchers.IO) {
                    if (path == null) api.request("/folders")
                    else api.request("/folders?path=${URLEncoder.encode(path, "UTF-8")}")
                }
                val page = parseFolders(body)
                roots = page.roots
                if (path == null) {
                    recent = page.recent
                    current = null
                } else {
                    current = page.current
                }
                browseError = ""
            } catch (throwable: Exception) {
                browseError = throwable.message ?: "couldn't browse folders"
            }
        }
    }

    fun fetchModels() {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { parseModelOptions(api.request("/models")) }
            }.onSuccess { models = it }
        }
    }

    // Roots + recent on entry (AUTO-04: no more typing paths blind).
    LaunchedEffect(Unit) { openFolders(null) }
    LaunchedEffect(modelsOpen) { if (modelsOpen && models.isEmpty()) fetchModels() }

    fun start() {
        busy = true
        scope.launch {
            try {
                val body = JSONObject()
                    .put("projectPath", projectPath.trim())
                    .put("prompt", prompt.trim())
                if (effectiveBotId.isNotEmpty()) body.put("botId", effectiveBotId)
                if (modelRef.isNotEmpty()) body.put("model", modelRef)
                val result = withContext(Dispatchers.IO) { JSONObject(api.request("/coding/start", "POST", body)) }
                onToast("Coding run started")
                prompt = ""
                startedTaskId = result.optText("taskId").ifBlank { null }
            } catch (throwable: Exception) {
                onToast(throwable.message ?: "start failed")
            } finally {
                busy = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        // Shared shell header (sprint 8) — Coding is a Hub sub-screen now.
        ShellTopBar(title = "Coding", linkLive = linkLive, pendingCount = pendingCount, onOpenDecisions = onOpenDecisions, onBack = onBack)
        Text(
            "Starts a full-auto ZCode run on the laptop in the chosen project folder.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(modifier = Modifier.padding(12.dp)) {
                OutlinedTextField(
                    value = projectPath,
                    onValueChange = { projectPath = it },
                    label = { Text("Project folder on the laptop") },
                    placeholder = { Text("C:\\Users\\atavi\\Documents\\projects\\…") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                // The started run's task link — progress lives in Tasks (plan §4.9).
                startedTaskId?.let { taskId ->
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Run started — follow it in Tasks",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onOpenTasks(taskId) }) { Text("Open Tasks →") }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("What should $effectiveBotName do?") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 6,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 10.dp),
                ) {
                    Button(
                        onClick = { start() },
                        enabled = !busy && projectPath.isNotBlank() && prompt.isNotBlank(),
                    ) { Text(if (busy) "Starting…" else "Start coding run") }
                    if (bots.isNotEmpty()) {
                        Box {
                            OutlinedButton(onClick = { botMenuOpen = true }) {
                                Text("Bot: $effectiveBotName ⌄", maxLines = 1, softWrap = false)
                            }
                            DropdownMenu(expanded = botMenuOpen, onDismissRequest = { botMenuOpen = false }) {
                                for (bot in bots) {
                                    DropdownMenuItem(
                                        text = { Text(bot.name) },
                                        onClick = {
                                            selectedBotId = bot.id
                                            botMenuOpen = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                    // Model for this run (existing /models; same refs the chat composer sends).
                    Box {
                        androidx.compose.material3.OutlinedButton(onClick = { modelsOpen = true }) {
                            Text(
                                models.firstOrNull { it.ref == modelRef }?.label ?: "Model: automatic",
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        DropdownMenu(expanded = modelsOpen, onDismissRequest = { modelsOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Model: automatic") },
                                onClick = {
                                    modelRef = ""
                                    modelsOpen = false
                                },
                            )
                            for (option in filterModelOptions(models, "")) {
                                DropdownMenuItem(
                                    text = { Text(option.label) },
                                    onClick = {
                                        modelRef = option.ref
                                        modelsOpen = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        if (browseError.isNotBlank()) {
            Text(
                "$browseError — check the link and retry",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = { openFolders(current?.path) }) { Text("Retry") }
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
            // Recent projects (AUTO-04): the fastest path to "the same project again".
            if (recent.isNotEmpty()) {
                item(key = "recent-header") {
                    Text(
                        "Recent projects",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                items(recent, key = { "recent-${it.path}" }) { choice ->
                    FolderRow(
                        name = choice.name.ifBlank { choice.path },
                        detail = choice.path,
                        primaryAction = "Use",
                        onSelect = {
                            projectPath = choice.path
                            openFolders(choice.path)
                        },
                    )
                }
            }
            // The bounded drill-down (HW-3): roots first, then the current listing.
            if (current == null) {
                item(key = "roots-header") {
                    Text(
                        "Browse",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                items(roots, key = { "root-${it.path}" }) { choice ->
                    FolderRow(
                        name = choice.name.ifBlank { choice.path },
                        detail = choice.path,
                        primaryAction = "Use",
                        onSelect = {
                            projectPath = choice.path
                            openFolders(choice.path)
                        },
                    )
                }
            } else {
                val listing = current!!
                item(key = "listing-path") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            listing.name.ifBlank { listing.path },
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f),
                        )
                        if (listing.parent != null) {
                            TextButton(onClick = { openFolders(listing.parent) }) { Text("↑ Up") }
                        }
                        TextButton(onClick = { openFolders(null) }) { Text("Roots") }
                    }
                }
                item(key = "listing-select") {
                    Text(
                        "Tap a folder to open it · “Use” makes it the project folder",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(listing.directories, key = { "dir-${it.path}" }) { choice ->
                    FolderRow(
                        name = choice.name,
                        detail = "",
                        primaryAction = "Use",
                        onSelect = { projectPath = choice.path },
                        onOpen = { openFolders(choice.path) },
                    )
                }
                if (listing.truncated) {
                    item(key = "listing-truncated") {
                        Text(
                            "Showing the first 200 folders — keep typing the path to go deeper.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * One row of the browser: the folder name (tap = drill in when [onOpen] is set) and a
 * trailing "Use" that makes it the picked project. Recent rows open too, so the owner
 * can look around before committing.
 */
@Composable
private fun FolderRow(
    name: String,
    detail: String,
    primaryAction: String,
    onSelect: () -> Unit,
    onOpen: (() -> Unit)? = null,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier)
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .semantics { contentDescription = "Folder $name" },
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyMedium)
                if (detail.isNotBlank()) {
                    Text(
                        detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = onSelect) { Text(primaryAction) }
        }
    }
}
