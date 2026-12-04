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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.ChatMessageUi
import com.botbuddy.mobile.data.ChatStore
import com.botbuddy.mobile.data.ConnState
import com.botbuddy.mobile.data.ConnectionStore
import com.botbuddy.mobile.data.SendState
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.data.textAt
import com.botbuddy.mobile.ui.theme.Coral
import com.botbuddy.mobile.ui.theme.Cyan
import com.botbuddy.mobile.ui.theme.Danger
import com.botbuddy.mobile.ui.theme.Warn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private val WIDGET_RE = Regex("```bb-widget\\s*\\n([\\s\\S]*?)```")

/** Laptop paths the bot mentions become tappable download chips on the phone. */
private val WIN_PATH_RE = Regex("[A-Za-z]:\\\\[A-Za-z0-9 ._()\\\\-]{3,160}")
private val REL_PATH_RE = Regex("(?<![A-Za-z0-9:])(?:files|downloads|office|artifacts)[\\\\/][A-Za-z0-9 ._()\\\\/-]{3,160}")

private fun mentionedPaths(content: String): List<String> {
    val found = LinkedHashMap<String, String>()
    for (match in WIN_PATH_RE.findAll(content)) found[match.value] = match.value
    for (match in REL_PATH_RE.findAll(content)) found.putIfAbsent(match.value, match.value)
    return found.values.toList()
}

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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    api: ApiClient,
    chat: ChatStore,
    store: ConnectionStore,
    conn: ConnState,
    onToast: (String) -> Unit,
) {
    val messages by chat.messages.collectAsState()
    val sessions by chat.sessions.collectAsState()
    val running by chat.running.collectAsState()
    val sessionId by chat.sessionId.collectAsState()
    val thinking by chat.thinking.collectAsState()
    val sendState by chat.sendState.collectAsState()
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
    var elevated by remember { mutableStateOf(false) }
    var modelsError by remember { mutableStateOf("") }
    var modelsOpen by remember { mutableStateOf(false) }
    var sessionsOpen by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }
    var attachMenu by remember { mutableStateOf(false) }
    var previewPath by remember { mutableStateOf<String?>(null) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val density = LocalDensity.current

    // Follow the end of the transcript only while the owner is at the end. Stop following when
    // they scroll up to read; resume when they return. Evaluated when a scroll settles, so a
    // delta that arrives mid-drag never flips it. The initial value is skipped: before the first
    // scroll it only reflects wherever the list happened to start.
    var follow by remember { mutableStateOf(true) }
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
                val options = withContext(Dispatchers.IO) {
                    val inventory = JSONObject(api.request("/models"))
                    val options = mutableListOf<Pair<String, String>>()
                    val providers = inventory.optJSONArray("providers") ?: JSONArray()
                    for (p in 0 until providers.length()) {
                        val provider = providers.getJSONObject(p)
                        if (!provider.optBoolean("enabled", true)) continue
                        val providerId = provider.optText("id")
                        val providerLabel = provider.optText("label").ifBlank { providerId }
                        val modelArray = provider.optJSONArray("models") ?: JSONArray()
                        for (m in 0 until modelArray.length()) {
                            val model = modelArray.getJSONObject(m)
                            val modelId = model.optText("id")
                            // Hosts vary: some rows carry "label", some leave it empty, and
                            // vendor-prefixed ids (openrouter: "vendor/model") duplicate the
                            // provider name — show the distinguishing part.
                            val label = model.optText("label").ifBlank { modelId }
                            val display = if (modelId.contains('/')) modelId.substringAfterLast('/') else label
                            val levels = model.optJSONArray("reasoningLevels")
                            if (levels != null && levels.length() > 0) {
                                for (l in 0 until levels.length()) {
                                    val level = levels.textAt(l)
                                    options.add("$providerId/$modelId\$$level" to "$providerLabel · $display ($level)")
                                }
                            } else {
                                options.add("$providerId/$modelId" to "$providerLabel · $display")
                            }
                        }
                    }
                    options
                }
                chat.models.value = options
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

    fun displayName(uri: Uri): String =
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && index >= 0) cursor.getString(index) else null
            }
        }.getOrNull() ?: "file-${System.currentTimeMillis()}.bin"

    fun uploadAttachment(uri: Uri, fallbackName: String) {
        uploading = true
        scope.launch {
            try {
                // The content resolver is disk I/O — keep it off the main thread.
                val name = withContext(Dispatchers.IO) { displayName(uri) }.ifBlank { fallbackName }
                val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
                if (bytes == null) throw IllegalStateException("could not read the picked file")
                val result = withContext(Dispatchers.IO) { api.upload(name, bytes) }
                chat.attachments.value = attachments + listOf(result.optText("uploadId") to name)
                onToast("Attached ${name}")
            } catch (throwable: Exception) {
                onToast(throwable.message ?: "upload failed")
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

    // The laptop owns message truth; refresh whenever a run ends (and on entry).
    LaunchedEffect(running) {
        if (!running) {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val sid = chat.sessionId.value
                    if (sid.isNotEmpty()) chat.loadMessages(sid, api.request("/messages?sessionId=$sid"))
                    // /sessions filters by bot — resolve the primary bot first.
                    val state = JSONObject(api.request("/state"))
                    val botId = state.optJSONArray("bots")?.optJSONObject(0)?.optText("id") ?: ""
                    if (botId.isNotEmpty()) chat.loadSessions(api.request("/sessions?botId=$botId"))
                }
            }
        }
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

    // Keep the true end of the list in view: while a run is active that is the working row
    // (the item after the last message), otherwise the last message. The second scroll pins
    // the end of that item to the bottom of the viewport, so a streaming reply shows its
    // newest line instead of freezing on its first screen.
    LaunchedEffect(messages.size, messages.lastOrNull()?.content?.length, sendState, running, follow) {
        if (!follow || listState.isScrollInProgress) return@LaunchedEffect
        val pendingVisible = sendState !is SendState.Idle
        val trailing = (if (pendingVisible) 1 else 0) + (if (running) 1 else 0)
        if (messages.isEmpty() && trailing == 0) return@LaunchedEffect
        // The hint row occupies index 0 of an empty transcript; pending bubble and working
        // row sit after the last message.
        val lastIndex = if (messages.isEmpty()) trailing else messages.size - 1 + trailing
        listState.scrollToItem(lastIndex)
        // On a freshly composed list the scroll request is queued until the first layout.
        if (listState.layoutInfo.visibleItemsInfo.isEmpty()) withFrameNanos { }
        val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()
        if (last != null && last.index == lastIndex) listState.scrollBy(last.size.toFloat())
    }

    // One POST for send and retry alike; the send machine holds the state either way.
    fun postMessage(text: String, interrupt: Boolean) {
        scope.launch {
            try {
                val body = JSONObject().put("text", text)
                if (sessionId.isNotEmpty()) body.put("sessionId", sessionId)
                if (modelRef.isNotEmpty()) body.put("model", modelRef)
                if (interrupt) body.put("interrupt", true)
                if (attachments.isNotEmpty()) {
                    val array = JSONArray()
                    attachments.forEach { (uploadId, name) ->
                        array.put(JSONObject().put("uploadId", uploadId).put("name", name))
                    }
                    body.put("attachments", array)
                }
                val result = withContext(Dispatchers.IO) { JSONObject(api.request("/chat", "POST", body)) }
                val queued = result.optBoolean("queued")
                chat.onPosted(queued)
                if (queued) {
                    onToast("Queued — Buddy answers after the current step")
                } else {
                    chat.selectSession(result.optText("sessionId").ifEmpty { sessionId })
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
                chat.onSendFailed(throwable.message ?: "send failed")
            }
        }
    }

    fun doSend(interrupt: Boolean) {
        val text = composer.trim()
        if (text.isEmpty() || chat.sendState.value is SendState.InFlight) return
        // Instant acknowledgment (WORK-03): the composer text becomes the pending bubble
        // before any I/O, so a slow or broken link still shows the send (COMP-06).
        chat.onSendRequested(text)
        setComposer("")
        follow = true
        postMessage(text, interrupt)
    }

    fun retryFailedSend() {
        val text = chat.retrySend() ?: return
        follow = true
        postMessage(text, interrupt = false)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Session bar
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                TextButton(onClick = { sessionsOpen = true }) {
                    Text(
                        sessions.firstOrNull { it.id == sessionId }?.title?.ifBlank { "This chat" } ?: "New chat",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DropdownMenu(expanded = sessionsOpen, onDismissRequest = { sessionsOpen = false }) {
                    DropdownMenuItem(text = { Text("New chat") }, onClick = { chat.newChat(); follow = true; sessionsOpen = false })
                    sessions.take(12).forEach { session ->
                        DropdownMenuItem(
                            text = { Text(session.title.ifBlank { session.id }, maxLines = 1) },
                            onClick = {
                                sessionsOpen = false
                                follow = true
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            chat.loadMessages(session.id, api.request("/messages?sessionId=${session.id}"))
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (running) {
                OutlinedButton(onClick = {
                    scope.launch { runCatching { withContext(Dispatchers.IO) { api.request("/runs/cancel-all", "POST") } }; chat.stopLocalRun() }
                }) { Text("Stop", color = MaterialTheme.colorScheme.error) }
            }
        }

        LazyColumn(modifier = Modifier.weight(1f).padding(horizontal = 12.dp), state = listState) {
            if (messages.isEmpty()) {
                items(listOf("Ask Buddy anything — it all runs on your laptop.")) { hint ->
                    Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
            items(messages, key = { it.id }) { message ->
                MessageBubble(message, onWidgetSend = { text -> setComposer(text); doSend(interrupt = true) }, onOpenFile = { previewPath = it })
            }
            // The optimistic send bubble lives below the transcript (never inside `messages`,
            // so the server copy cannot duplicate it); it leaves once /messages confirms.
            if (sendState !is SendState.Idle) {
                item(key = "pending-send") { PendingSendBubble(sendState, onRetry = ::retryFailedSend) }
            }
            if (running) {
                item(key = "thinking") { ThinkingRow(thinking, connLive = conn.live) }
            }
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

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.padding(8.dp)) {
            Column(modifier = Modifier.padding(8.dp)) {
                if (attachments.isNotEmpty()) {
                    // Wraps instead of overflowing: several attachments must stay visible (R0-12).
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        attachments.forEach { (uploadId, name) ->
                            Text(
                                "📎 ${name.take(18)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Cyan,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    OutlinedTextField(
                        value = composer,
                        onValueChange = { setComposer(it) },
                        modifier = Modifier.weight(1f),
                        // While Buddy works, typing turns the trailing button into Queue — the host
                        // answers after the current step. With the field empty that button is Stop.
                        placeholder = { Text(if (running) "Queue a message for Buddy…" else "Message Buddy…") },
                        minLines = 1,
                        maxLines = 5,
                    )
                    Spacer(Modifier.width(8.dp))
                    if (running && composer.isBlank()) {
                        OutlinedButton(
                            onClick = {
                                scope.launch { runCatching { withContext(Dispatchers.IO) { api.request("/runs/cancel-all", "POST") } }; chat.stopLocalRun() }
                            },
                            modifier = Modifier.size(52.dp).semantics { contentDescription = "Stop the run" },
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            Box(modifier = Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.error))
                        }
                    } else {
                        Button(
                            onClick = { doSend(interrupt = false) },
                            enabled = composer.isNotBlank() && !sending,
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
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp).horizontalScroll(rememberScrollState()),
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
                    // Model picker
                    Box {
                        TextButton(onClick = { modelsOpen = true }) {
                            Text(
                                models.firstOrNull { it.first == modelRef }?.second ?: "Model: automatic",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        DropdownMenu(expanded = modelsOpen, onDismissRequest = { modelsOpen = false }) {
                            DropdownMenuItem(text = { Text("Model: automatic") }, onClick = { chat.modelRef.value = ""; modelsOpen = false })
                            if (models.isEmpty()) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (modelsError.isEmpty()) "Loading models…" else "$modelsError — reopen to retry",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    onClick = { fetchModels() },
                                )
                            }
                            models.forEach { (ref, label) ->
                                DropdownMenuItem(text = { Text(label, maxLines = 1) }, onClick = { chat.modelRef.value = ref; modelsOpen = false })
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = elevated, onCheckedChange = { elevated = it })
                        Text(
                            "Do anything",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (elevated) Warn else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    if (running) {
                        TextButton(onClick = { doSend(interrupt = true) }, enabled = composer.isNotBlank() && !sending) {
                            Text("Stop & redirect", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }

        previewPath?.let { path ->
            FilePreviewDialog(path = path, api = api, onDismiss = { previewPath = null })
        }
    }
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
        is SendState.Queued -> "Queued — Buddy answers after the current step" to Cyan
        is SendState.Failed -> "Not sent · Tap to retry" to Danger
        else -> "" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.End) {
        Box(
            modifier = Modifier
                .widthIn(max = 340.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .then(if (state is SendState.Failed) Modifier.clickable(onClick = onRetry) else Modifier)
                .padding(10.dp),
        ) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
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

@Composable
private fun MessageBubble(message: ChatMessageUi, onWidgetSend: (String) -> Unit, onOpenFile: (String) -> Unit) {
    val isUser = message.role == "user"
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = if (isUser) Alignment.End else Alignment.Start) {
        for (segment in splitContent(message.content)) {
            if (segment.text.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 340.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isUser) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface)
                        .padding(10.dp),
                ) {
                    val placeholder = message.pending && segment.text.trim() == "Working on it…"
                    if (isUser || placeholder) {
                        Text(
                            segment.text.trim(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (placeholder) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        )
                    } else {
                        // Assistant text is real markdown on the desktop — render it the same way.
                        // While streaming, new text is announced politely (A11Y-02 basic).
                        val streaming = message.pending && !placeholder
                        MarkdownText(
                            segment.text.trim(),
                            modifier = if (streaming) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
                        )
                    }
                }
            }
            segment.widget?.let { json -> WidgetCard(json, onWidgetSend) }
        }
        if (!isUser) {
            val paths = mentionedPaths(message.content)
            if (paths.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    paths.take(3).forEach { path -> FileChip(path, onOpen = onOpenFile) }
                }
            }
        }
        if (message.queued) {
            Text("queued", style = MaterialTheme.typography.labelSmall, color = Cyan)
        }
    }
}

/**
 * The "Buddy is working" row: animated dots + the live tool action, mirroring the desktop
 * activity peek. A dead link reads honestly instead of a tool name ticking forever (WORK-08).
 */
@Composable
private fun ThinkingRow(thinking: com.botbuddy.mobile.data.ToolActivity?, connLive: Boolean) {
    var nowMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(1000)
            nowMs = System.currentTimeMillis()
        }
    }
    val transition = rememberInfiniteTransition(label = "thinking-dots")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(vertical = 6.dp)
            // Status line: TalkBack hears changes without stealing focus (A11Y-02 basic).
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(3) { index ->
                val alpha by transition.animateFloat(
                    initialValue = 0.2f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        tween(600, delayMillis = index * 180, easing = LinearEasing),
                        RepeatMode.Reverse,
                    ),
                    label = "dot$index",
                )
                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = alpha)))
            }
        }
        Spacer(Modifier.width(8.dp))
        val detail = if (!connLive) {
            "connection lost — waiting for the laptop…"
        } else {
            thinking?.let { activity ->
                val seconds = ((nowMs - activity.since) / 1000).coerceAtLeast(0)
                "${activity.name} · ${seconds}s"
            } ?: "thinking…"
        }
        Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Same shape sniffing as the desktop (widgets.tsx `inferWidget`): models often omit "type". */
private fun widgetType(json: JSONObject): String {
    json.optText("type").takeIf { it.isNotBlank() }?.let { return it }
    val items = json.optJSONArray("items")
    return when {
        json.has("steps") -> "order-status"
        json.has("options") -> "choice"
        items != null && items.length() > 0 && items.opt(0) is String -> "chips"
        json.has("products") || items != null -> "products"
        json.has("chips") -> "chips"
        else -> "card"
    }
}

/** Interactive chat cards from the laptop. Field names follow the desktop contract in widgets.tsx. */
@Composable
private fun WidgetCard(json: JSONObject, onWidgetSend: (String) -> Unit) {
    val type = widgetType(json)
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.padding(vertical = 4.dp).widthIn(max = 300.dp),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            val title = json.optText("title").ifBlank { json.optText("name") }
            if (title.isNotBlank()) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
            }
            // chips carry their labels in `items`; choice carries them in `options`.
            val options = when {
                type == "chips" -> json.optJSONArray("items") ?: json.optJSONArray("chips")
                type == "choice" -> json.optJSONArray("options")
                json.has("chips") -> json.optJSONArray("chips")
                json.has("options") -> json.optJSONArray("options")
                else -> null
            }
            if (options != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (index in 0 until options.length()) {
                        val label = options.textAt(index)
                        if (label.isEmpty()) continue
                        OutlinedButton(onClick = { onWidgetSend(label) }, modifier = Modifier.fillMaxWidth()) {
                            Text(label, maxLines = 2)
                        }
                    }
                }
            } else {
                val subtitle = json.optText("subtitle").ifBlank { json.optText("description").ifBlank { json.optText("text") } }
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (type == "products") {
                    val items = json.optJSONArray("products") ?: json.optJSONArray("items")
                    if (items != null) {
                        for (index in 0 until items.length()) {
                            val product = items.optJSONObject(index) ?: continue
                            val name = product.optText("title").ifBlank { product.optText("name") }
                            val price = product.optText("price")
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(name, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 2)
                                Text(price, style = MaterialTheme.typography.bodySmall, color = Coral)
                            }
                        }
                    }
                }
                if (json.has("url")) {
                    val url = json.optText("url")
                    val browser = LocalUriHandler.current
                    Text(
                        url,
                        style = MaterialTheme.typography.bodySmall,
                        color = Cyan,
                        maxLines = 2,
                        modifier = Modifier.clickable { runCatching { browser.openUri(url) } },
                    )
                }
            }
        }
    }
}
