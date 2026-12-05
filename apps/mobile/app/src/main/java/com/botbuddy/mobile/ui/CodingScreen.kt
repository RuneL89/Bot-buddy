package com.botbuddy.mobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Kick off a full-auto coding run on the laptop (yolo mode, project folder junction),
 * exactly like the desktop Coding tab. The run executes server-side; follow it in Chat.
 */
@Composable
fun CodingScreen(
    api: ApiClient,
    onToast: (String) -> Unit,
    onStarted: () -> Unit,
    linkLive: Boolean = true,
    pendingCount: Int = 0,
    onOpenDecisions: () -> Unit = {},
) {
    var projectPath by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        // Shared shell header (sprint 8) — Coding is a Hub sub-screen now.
        ShellTopBar(title = "Coding", linkLive = linkLive, pendingCount = pendingCount, onOpenDecisions = onOpenDecisions)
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
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("What should Buddy do?") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 6,
                )
                Row(modifier = Modifier.padding(top = 10.dp)) {
                    Button(
                        onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    val body = JSONObject()
                                        .put("projectPath", projectPath.trim())
                                        .put("prompt", prompt.trim())
                                    withContext(Dispatchers.IO) { api.request("/coding/start", "POST", body) }
                                    onToast("Coding run started — follow it in Chat")
                                    prompt = ""
                                    onStarted()
                                } catch (throwable: Exception) {
                                    onToast(throwable.message ?: "start failed")
                                } finally {
                                    busy = false
                                }
                            }
                        },
                        enabled = !busy && projectPath.isNotBlank() && prompt.isNotBlank(),
                    ) { Text(if (busy) "Starting…" else "Start coding run") }
                }
            }
        }
    }
}
