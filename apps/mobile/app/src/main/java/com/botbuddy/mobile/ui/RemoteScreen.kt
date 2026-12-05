package com.botbuddy.mobile.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.TasksStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Full remote GUI: live screen stream from the laptop with tap = left click,
 * long-press = right click, ▲▼ buttons = scroll, plus a keyboard sheet.
 * Runs only while the Windows session is unlocked — the banner says so.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun RemoteScreen(
    api: ApiClient,
    tasks: TasksStore,
    onToast: (String) -> Unit,
    linkLive: Boolean = true,
    pendingCount: Int = 0,
    onOpenDecisions: () -> Unit = {},
) {
    var frame by remember { mutableStateOf<Pair<Int, android.graphics.Bitmap>?>(null) }
    var error by remember { mutableStateOf("") }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var keyboardOpen by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    // TASK-03, the round trip's far side: a task card sent the owner here. The banner
    // says WHICH task while control lasts; leaving this screen (Back → Hub → Tasks) is
    // the hand-back — the store records "You took control" on that task's timeline.
    val handoff by tasks.handoff.collectAsState()
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { tasks.handbackFromRemote() }
    }

    LaunchedEffect(Unit) {
        while (isActive) {
            val started = System.currentTimeMillis()
            runCatching {
                withContext(Dispatchers.IO) {
                    JSONObject(api.request("/remote/screen"))
                }
            }.onSuccess { payload ->
                error = ""
                val jpeg = Base64.decode(payload.optString("jpeg"), Base64.DEFAULT)
                val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                if (bitmap != null) frame = payload.optInt("w") to bitmap
            }.onFailure { error = it.message ?: "stream unavailable" }
            val elapsed = System.currentTimeMillis() - started
            kotlinx.coroutines.delay(maxOf(150, 700 - elapsed))
        }
    }

    fun post(path: String, body: JSONObject, done: ((JSONObject) -> Unit)? = null) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { JSONObject(api.request(path, "POST", body)) } }
                .onSuccess { done?.invoke(it) }
                .onFailure { onToast(it.message ?: "failed") }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(8.dp)) {
        // Shared shell header (sprint 8): mascot + title + pill; the stream state rides along.
        ShellTopBar(
            title = "Remote",
            linkLive = linkLive,
            pendingCount = pendingCount,
            onOpenDecisions = onOpenDecisions,
        ) {
            Text(
                if (error.isEmpty()) "live" else error.take(40),
                style = MaterialTheme.typography.labelSmall,
                color = if (error.isEmpty()) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary,
            )
        }
        Text(
            "Tap = left click · long-press = right click · ▲▼ = scroll. Works while the Windows session is unlocked.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        handoff?.let { active ->
            Spacer(Modifier.height(6.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = "Taking control of ${active.title}" },
            ) {
                Text(
                    "Taking control of: ${active.title}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))

        val bitmap = frame?.second
        if (bitmap != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { boxSize = it }
                        .pointerInput(bitmap) {
                            detectTapGestures(
                                onTap = { offset: Offset ->
                                    // The frame is letter-boxed inside the box (ContentScale.Fit), so a tap
                                    // must be mapped through the drawn picture — not the box — and taps on
                                    // the empty bars are ignored. Mapping against the box used to land
                                    // every click higher or lower than intended.
                                    val point = framePoint(offset, bitmap, boxSize) ?: return@detectTapGestures
                                    post("/remote/click", JSONObject().put("xPct", point.first.toDouble()).put("yPct", point.second.toDouble()).put("button", "left"))
                                },
                                onLongPress = { offset: Offset ->
                                    val point = framePoint(offset, bitmap, boxSize) ?: return@detectTapGestures
                                    post("/remote/click", JSONObject().put("xPct", point.first.toDouble()).put("yPct", point.second.toDouble()).put("button", "right"))
                                },
                            )
                        },
                ) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "Laptop screen",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        } else {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        if (error.isEmpty()) "Connecting to the laptop's screen…" else error,
                        color = if (error.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { post("/remote/scroll", JSONObject().put("delta", -360)) }) { Text("▲") }
            OutlinedButton(onClick = { post("/remote/scroll", JSONObject().put("delta", 360)) }) { Text("▼") }
            OutlinedButton(onClick = { post("/remote/key", JSONObject().put("key", "esc")) }) { Text("Esc") }
            OutlinedButton(onClick = { post("/remote/key", JSONObject().put("key", "backspace")) }) { Text("⌫") }
            Button(onClick = { keyboardOpen = true }, modifier = Modifier.weight(1f)) { Text("Keyboard") }
        }
    }

    if (keyboardOpen) {
        AlertDialog(
            onDismissRequest = { keyboardOpen = false },
            title = { Text("Type on the laptop") },
            text = {
                Column {
                    OutlinedTextField(value = typed, onValueChange = { typed = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("Text to type…") })
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { post("/remote/key", JSONObject().put("key", "enter")) }) { Text("Enter") }
                        OutlinedButton(onClick = { post("/remote/key", JSONObject().put("key", "tab")) }) { Text("Tab") }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (typed.isNotEmpty()) post("/remote/type", JSONObject().put("text", typed))
                    typed = ""
                    keyboardOpen = false
                }) { Text("Type") }
            },
            dismissButton = { OutlinedButton(onClick = { keyboardOpen = false }) { Text("Cancel") } },
        )
    }
}

/** Maps a tap in the container box to a 0..1 point on the letter-boxed frame; null outside the picture. */
private fun framePoint(offset: Offset, bitmap: android.graphics.Bitmap, box: IntSize): Pair<Float, Float>? {
    val boxWidth = box.width.toFloat()
    val boxHeight = box.height.toFloat()
    if (boxWidth <= 0f || boxHeight <= 0f || bitmap.width <= 0 || bitmap.height <= 0) return null
    val scale = minOf(boxWidth / bitmap.width, boxHeight / bitmap.height)
    val drawnWidth = bitmap.width * scale
    val drawnHeight = bitmap.height * scale
    val x = offset.x - (boxWidth - drawnWidth) / 2f
    val y = offset.y - (boxHeight - drawnHeight) / 2f
    if (x < 0f || y < 0f || x > drawnWidth || y > drawnHeight) return null
    return (x / drawnWidth).coerceIn(0f, 1f) to (y / drawnHeight).coerceIn(0f, 1f)
}
