package com.botbuddy.mobile.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.BotDetailUi
import com.botbuddy.mobile.data.BotFileUi
import com.botbuddy.mobile.data.BotsStore
import com.botbuddy.mobile.data.ModelCatalog
import com.botbuddy.mobile.data.ModelOption
import com.botbuddy.mobile.data.effortForRef
import com.botbuddy.mobile.data.modelDisplayLabel
import com.botbuddy.mobile.data.parseModelCatalog
import com.botbuddy.mobile.data.resolveInitialModelRef
import com.botbuddy.mobile.data.splitModelRef
import com.botbuddy.mobile.data.withEffort
import com.botbuddy.mobile.data.Mood
import com.botbuddy.mobile.data.activityRelativeTime
import com.botbuddy.mobile.data.formatFileSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Per-bot Settings & Workspace Files screen (docs/MULTI_BOT_PLAN.md §7, D-MB-1/D-MB-3/D-MB-4/D-MB-9):
 * - Identity (name, tagline) and explicit model selector.
 * - Live disk-backed editors for `personality.md` & `purpose.md` (specialist bots only; primary
 *   Bot Buddy keeps fixed built-in defaults per D-MB-3).
 * - Custom ArtCraft PhotoCraft mascot preview + Regenerate / Tweak (`POST /bots/:id/avatar/generate`).
 * - Workspace files browser (`files/` & `outputs/`) with upload into `files/`, download/open, and delete.
 * - Link to Hub ▸ Skills & plugins for per-bot MCP tool toggles.
 * - Loud permanent delete dialog naming the bot & full PC folder wipe (hidden for Bot Buddy).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BotSettingsScreen(
    botId: String,
    api: ApiClient,
    botsStore: BotsStore,
    linkLive: Boolean,
    pendingCount: Int,
    onOpenDecisions: () -> Unit,
    onBack: () -> Unit,
    onOpenSkills: () -> Unit,
    onDeleted: (String) -> Unit,
    onToast: (String) -> Unit,
    lastModelRef: String = "",
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var detail by remember(botId) { mutableStateOf<BotDetailUi?>(null) }
    var loading by remember(botId) { mutableStateOf(true) }
    var loadError by remember(botId) { mutableStateOf<String?>(null) }

    // Editable fields
    var name by remember(botId) { mutableStateOf("") }
    var tagline by remember(botId) { mutableStateOf("") }
    var modelRef by remember(botId) { mutableStateOf("") }
    var personalityMd by remember(botId) { mutableStateOf("") }
    var purposeMd by remember(botId) { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    // Models
    var models by remember { mutableStateOf<List<ModelOption>>(emptyList()) }
    var modelCatalog by remember { mutableStateOf(ModelCatalog(emptyList())) }
    var modelsError by remember { mutableStateOf("") }
    var modelsOpen by remember { mutableStateOf(false) }

    fun concreteOrResolved(raw: String): String {
        if (raw.isBlank()) return resolveInitialModelRef(modelCatalog, lastModelRef)
        val base = splitModelRef(raw).baseRef
        val option = modelCatalog.models.firstOrNull { it.ref == base } ?: return raw.trim()
        return withEffort(base, effortForRef(raw, option.reasoningLevels), option.reasoningLevels)
    }

    // Mascot regeneration
    var regenBusy by remember { mutableStateOf(false) }
    var tweakPrompt by remember(botId) { mutableStateOf("") }
    var regenError by remember { mutableStateOf<String?>(null) }

    // Workspace files (`files/` & `outputs/`)
    var files by remember(botId) { mutableStateOf<List<BotFileUi>>(emptyList()) }
    var filesLoading by remember(botId) { mutableStateOf(false) }
    var filesError by remember(botId) { mutableStateOf<String?>(null) }
    var folderFilter by remember(botId) { mutableStateOf("files") }
    var uploading by remember { mutableStateOf(false) }
    var busyFileKey by remember { mutableStateOf<String?>(null) }
    var deleteFileTarget by remember { mutableStateOf<BotFileUi?>(null) }

    // Bot deletion
    var deleteBotOpen by remember { mutableStateOf(false) }
    var deletingBot by remember { mutableStateOf(false) }

    fun fetchModels() {
        scope.launch {
            try {
                val catalog = withContext(Dispatchers.IO) { parseModelCatalog(api.request("/models")) }
                modelCatalog = catalog
                models = catalog.models
                modelRef = if (modelRef.isBlank()) {
                    resolveInitialModelRef(catalog, lastModelRef)
                } else {
                    concreteOrResolved(modelRef)
                }
                modelsError = ""
            } catch (error: Exception) {
                modelsError = error.message ?: "couldn't load models"
            }
        }
    }

    fun loadFiles() {
        if (botId.isBlank()) return
        filesLoading = true
        filesError = null
        scope.launch {
            try {
                files = withContext(Dispatchers.IO) { botsStore.listFiles(api, botId) }
            } catch (error: Exception) {
                filesError = error.message ?: "couldn't load files"
            } finally {
                filesLoading = false
            }
        }
    }

    fun loadDetail() {
        if (botId.isBlank()) {
            loadError = "no bot selected"
            loading = false
            return
        }
        loading = true
        loadError = null
        scope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) { botsStore.getDetail(api, botId) }
                if (loaded == null) {
                    loadError = "bot not found"
                } else {
                    detail = loaded
                    name = loaded.summary.name
                    tagline = loaded.summary.tagline
                    modelRef = concreteOrResolved(loaded.summary.model)
                    personalityMd = loaded.personalityMd
                    purposeMd = loaded.purposeMd
                }
            } catch (error: Exception) {
                loadError = error.message ?: "couldn't load bot settings"
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(botId) {
        loadDetail()
        loadFiles()
        fetchModels()
    }

    fun saveBot() {
        val current = detail ?: return
        if (saving) return
        saving = true
        scope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    botsStore.updateBot(
                        api = api,
                        botId = botId,
                        name = name,
                        tagline = tagline,
                        model = modelRef,
                        personalityMd = if (current.summary.isPrimary) null else personalityMd,
                        purposeMd = if (current.summary.isPrimary) null else purposeMd,
                    )
                }
                if (updated != null) {
                    detail = updated
                    name = updated.summary.name
                    tagline = updated.summary.tagline
                    modelRef = concreteOrResolved(updated.summary.model)
                    personalityMd = updated.personalityMd
                    purposeMd = updated.purposeMd
                }
                onToast("Saved changes")
            } catch (error: Exception) {
                onToast(error.message ?: "save failed")
            } finally {
                saving = false
            }
        }
    }

    fun regenerateMascot(tweak: String?) {
        if (regenBusy) return
        regenBusy = true
        regenError = null
        scope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    botsStore.regenerateAvatar(
                        api = api,
                        botId = botId,
                        tweak = tweak?.ifBlank { null },
                        model = modelRef.ifBlank { null },
                    )
                }
                if (res.ok) {
                    detail = detail?.let {
                        it.copy(
                            summary = it.summary.copy(
                                hasAvatar = true,
                                avatarUpdatedAt = res.avatarUpdatedAt,
                            ),
                        )
                    }
                    tweakPrompt = ""
                    onToast("Custom mascot updated")
                } else {
                    regenError = res.error.ifBlank { "mascot generation failed" }
                }
            } catch (error: Exception) {
                regenError = error.message ?: "mascot generation failed or timed out"
            } finally {
                regenBusy = false
            }
        }
    }

    fun queryDisplayName(uri: Uri): String =
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && idx >= 0) cursor.getString(idx) else null
            }
        }.getOrNull() ?: "file-${System.currentTimeMillis()}.bin"

    fun queryFileSize(uri: Uri): Long =
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst() && idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else 0L
            } ?: 0L
        }.getOrDefault(0L)

    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        uploading = true
        scope.launch {
            try {
                val fileName = withContext(Dispatchers.IO) { queryDisplayName(uri) }
                val size = withContext(Dispatchers.IO) { queryFileSize(uri) }
                withContext(Dispatchers.IO) {
                    botsStore.uploadFile(api, botId, fileName, size) {
                        context.contentResolver.openInputStream(uri)
                    }
                }
                onToast("Uploaded $fileName to files/")
                folderFilter = "files"
                loadFiles()
            } catch (error: Exception) {
                onToast(error.message ?: "upload failed")
            } finally {
                uploading = false
            }
        }
    }

    fun downloadAndOpenFile(entry: BotFileUi, saveOnly: Boolean) {
        val key = entry.relativePath
        if (busyFileKey != null) return
        busyFileKey = key
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    botsStore.downloadFile(api, botId, entry.folder, entry.name)
                }
                val mime = botFileMime(entry.name)
                if (saveOnly) {
                    val uri = withContext(Dispatchers.IO) {
                        saveToDownloads(context, entry.name, bytes, mime)
                    }
                    onToast(if (uri != null) "Saved ${entry.name} to Downloads" else "Could not save file")
                } else {
                    val cached = File(context.cacheDir, entry.name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
                    withContext(Dispatchers.IO) { cached.writeBytes(bytes) }
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", cached)
                    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, mime)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val opened = runCatching { context.startActivity(viewIntent) }.isSuccess
                    if (!opened) {
                        shareFile(context, cached, mime)
                    }
                }
            } catch (error: Exception) {
                onToast(error.message ?: "download failed")
            } finally {
                busyFileKey = null
            }
        }
    }

    fun confirmDeleteFile(entry: BotFileUi) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { botsStore.deleteFile(api, botId, entry.folder, entry.name) }
                onToast("Deleted ${entry.name}")
                loadFiles()
            } catch (error: Exception) {
                onToast(error.message ?: "delete failed")
            }
        }
    }

    fun confirmDeleteBot() {
        if (deletingBot) return
        deletingBot = true
        scope.launch {
            try {
                val botLabel = detail?.summary?.name ?: "bot"
                withContext(Dispatchers.IO) { botsStore.deleteBot(api, botId) }
                deleteBotOpen = false
                onToast("Deleted $botLabel permanently")
                onDeleted(botId)
            } catch (error: Exception) {
                onToast(error.message ?: "failed to delete bot")
            } finally {
                deletingBot = false
            }
        }
    }

    val summary = detail?.summary
    val isPrimary = summary?.isPrimary == true
    val filteredFiles = remember(files, folderFilter) {
        files.filter { it.folder == folderFilter }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        ShellTopBar(
            title = summary?.name?.ifBlank { "Bot settings" } ?: "Bot settings",
            linkLive = linkLive,
            pendingCount = pendingCount,
            onOpenDecisions = onOpenDecisions,
            onBack = onBack,
        )

        when {
            loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            loadError != null && detail == null -> {
                Spacer(Modifier.height(12.dp))
                Text(
                    "Couldn't load bot settings — $loadError",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { loadDetail() }) { Text("Retry") }
            }
            detail != null -> {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .imePadding()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Spacer(Modifier.height(4.dp))

                    // Identity & Model card
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                "Identity & model",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.semantics { heading() },
                            )
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it.take(60) },
                                label = { Text("Name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = tagline,
                                onValueChange = { tagline = it.take(120) },
                                label = { Text("Tagline") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Model", style = MaterialTheme.typography.labelMedium)
                                    Text(
                                        modelDisplayLabel(models, modelRef),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        if (models.isEmpty()) fetchModels()
                                        modelsOpen = true
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) { Text("Change") }
                            }
                            if (isPrimary) {
                                Text(
                                    "Bot Buddy is the primary all-purpose teammate and keeps fixed built-in instructions.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // Live disk-backed instructions (specialists only)
                    if (!isPrimary) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    "Personality & purpose (live on disk)",
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.semantics { heading() },
                                )
                                Text(
                                    "Stored as personality.md and purpose.md inside this bot's PC folder. Edits in VS Code or Notepad sync immediately.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedTextField(
                                    value = personalityMd,
                                    onValueChange = { personalityMd = it },
                                    label = { Text("personality.md") },
                                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    minLines = 5,
                                    maxLines = 12,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = purposeMd,
                                    onValueChange = { purposeMd = it },
                                    label = { Text("purpose.md") },
                                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    minLines = 5,
                                    maxLines = 12,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }

                    Button(
                        onClick = { saveBot() },
                        enabled = !saving && name.trim().isNotEmpty() && modelRef.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(if (saving) "Saving…" else "Save changes")
                    }

                    // Custom Mascot section (specialists only)
                    if (!isPrimary && summary != null) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    "Custom mascot (ArtCraft PhotoCraft)",
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.semantics { heading() },
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    BotAvatar(
                                        api = api,
                                        bot = summary,
                                        size = 80.dp,
                                        mood = Mood.IDLE,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            if (summary.hasAvatar) "Custom PhotoCraft mascot active"
                                            else "Using default Bot Buddy mascot",
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        Text(
                                            "Regenerate anytime or ask PhotoCraft for specific accessories/props.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                OutlinedTextField(
                                    value = tweakPrompt,
                                    onValueChange = { tweakPrompt = it },
                                    label = { Text("Optional tweak instruction") },
                                    placeholder = { Text("e.g. Wearing a chef hat and holding a wooden spoon") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (regenError != null) {
                                    Text(
                                        regenError!!,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = { regenerateMascot(tweak = null) },
                                        enabled = !regenBusy,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text(if (regenBusy) "Drawing…" else "Regenerate")
                                    }
                                    Button(
                                        onClick = { regenerateMascot(tweak = tweakPrompt) },
                                        enabled = !regenBusy && tweakPrompt.isNotBlank(),
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text(if (regenBusy) "Drawing…" else "Apply tweaks")
                                    }
                                }
                            }
                        }
                    }

                    // Workspace files (`files/` & `outputs/`)
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    "Workspace files",
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f).semantics { heading() },
                                )
                                OutlinedButton(
                                    onClick = { uploadPicker.launch(arrayOf("*/*")) },
                                    enabled = !uploading,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(if (uploading) "Uploading…" else "+ Upload to files/")
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = folderFilter == "files",
                                    onClick = { folderFilter = "files" },
                                    label = { Text("files/ (${files.count { it.folder == "files" }})") },
                                )
                                FilterChip(
                                    selected = folderFilter == "outputs",
                                    onClick = { folderFilter = "outputs" },
                                    label = { Text("outputs/ (${files.count { it.folder == "outputs" }})") },
                                )
                            }
                            when {
                                filesLoading -> Text(
                                    "Loading files…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                filesError != null -> {
                                    Text(filesError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                    TextButton(onClick = { loadFiles() }) { Text("Retry") }
                                }
                                filteredFiles.isEmpty() -> Text(
                                    if (folderFilter == "files") "No reference files uploaded yet."
                                    else "No deliverables saved in outputs/ yet.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                else -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        for (entry in filteredFiles) {
                                            val rowBusy = busyFileKey == entry.relativePath
                                            Card(
                                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Column(modifier = Modifier.padding(10.dp)) {
                                                    Text(
                                                        entry.name,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    val meta = listOf(
                                                        formatFileSize(entry.size),
                                                        activityRelativeTime(entry.mtime),
                                                    ).filter { it.isNotBlank() }.joinToString(" · ")
                                                    if (meta.isNotEmpty()) {
                                                        Text(
                                                            meta,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        )
                                                    }
                                                    Row(
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                        modifier = Modifier.padding(top = 4.dp),
                                                    ) {
                                                        TextButton(
                                                            onClick = { downloadAndOpenFile(entry, saveOnly = false) },
                                                            enabled = !rowBusy,
                                                            modifier = Modifier.heightIn(min = 48.dp),
                                                        ) { Text(if (rowBusy) "Loading…" else "Open") }
                                                        TextButton(
                                                            onClick = { downloadAndOpenFile(entry, saveOnly = true) },
                                                            enabled = !rowBusy,
                                                            modifier = Modifier.heightIn(min = 48.dp),
                                                        ) { Text("Download") }
                                                        Spacer(Modifier.weight(1f))
                                                        TextButton(
                                                            onClick = { deleteFileTarget = entry },
                                                            enabled = !rowBusy,
                                                            modifier = Modifier.heightIn(min = 48.dp),
                                                        ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Tool toggles link -> Hub ▸ Skills & plugins
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Tool permissions", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Manage MCP toolsets for this bot in Hub ▸ Skills & plugins.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = onOpenSkills,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("Open →") }
                        }
                    }

                    // Danger Zone — hidden for Bot Buddy (D-MB-3 / D-MB-9)
                    if (!isPrimary && summary != null) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    "Danger zone",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.semantics { heading() },
                                )
                                Text(
                                    "Permanently deletes ${summary.name}, all its chats, tasks, routines, memory, and wipes its entire PC workspace folder.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(
                                    onClick = { deleteBotOpen = true },
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text("Delete bot permanently")
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }

    if (modelsOpen) {
        ModelSheet(
            models = models,
            modelRef = modelRef,
            modelsError = modelsError,
            onPick = { modelRef = it },
            onRetry = { fetchModels() },
            onDismiss = { modelsOpen = false },
        )
    }

    deleteFileTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteFileTarget = null },
            title = { Text("Delete ${target.name}?") },
            text = { Text("Removes ${target.relativePath} from this bot's PC folder permanently.") },
            confirmButton = {
                TextButton(onClick = {
                    val toDelete = target
                    deleteFileTarget = null
                    confirmDeleteFile(toDelete)
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteFileTarget = null }) { Text("Cancel") }
            },
        )
    }

    if (deleteBotOpen && summary != null) {
        AlertDialog(
            onDismissRequest = { if (!deletingBot) deleteBotOpen = false },
            title = { Text("Delete ${summary.name} permanently?") },
            text = {
                Text(
                    "This cancels any active run for ${summary.name}, removes all its chats, messages, tasks, routines, and memory, AND permanently wipes its PC workspace folder (personality.md, purpose.md, files/, outputs/, avatar.png).\n\nThis cannot be undone.",
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !deletingBot,
                    onClick = { confirmDeleteBot() },
                ) {
                    Text(
                        if (deletingBot) "Deleting…" else "Delete permanently",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !deletingBot,
                    onClick = { deleteBotOpen = false },
                ) { Text("Cancel") }
            },
        )
    }
}

private fun botFileMime(name: String): String = when (name.substringAfterLast('.').lowercase()) {
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "pdf" -> "application/pdf"
    "txt", "md", "json", "log" -> "text/plain"
    "csv" -> "text/csv"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    "zip" -> "application/zip"
    "html", "htm" -> "text/html"
    else -> "application/octet-stream"
}
