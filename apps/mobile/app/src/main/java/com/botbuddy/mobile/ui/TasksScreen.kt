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
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.ui.theme.Coral
import com.botbuddy.mobile.ui.theme.Cyan
import com.botbuddy.mobile.ui.theme.Danger
import com.botbuddy.mobile.ui.theme.Ok
import com.botbuddy.mobile.ui.theme.Warn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val TASK_COLORS = mapOf(
    "running" to Coral,
    "waiting" to Warn,
    "done" to Ok,
    "failed" to Danger,
    "cancelled" to Danger,
    "interrupted" to Danger,
)

/** Tasks with timelines, Take control and Resume — same data the desktop Tasks tab shows. */
@Composable
fun TasksScreen(api: ApiClient, onToast: (String) -> Unit) {
    var tasks by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var openTask by remember { mutableStateOf<JSONObject?>(null) }
    var timeline by remember { mutableStateOf<JSONObject?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun refresh() = withContext(Dispatchers.IO) {
        runCatching {
            val array = JSONArray(api.request("/tasks"))
            tasks = (0 until array.length()).map { array.getJSONObject(it) }
            openTask?.let { task ->
                timeline = JSONObject(api.request("/tasks/${task.optText("id")}/timeline"))
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    fun call(path: String, done: () -> Unit = {}) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { api.request(path, "POST") } }
                .onSuccess { onToast("Done") }
                .onFailure { onToast(it.message ?: "failed") }
            done()
            refresh()
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("Tasks", style = MaterialTheme.typography.titleLarge)
        Text(
            if (tasks.isEmpty()) "No tasks yet." else "${tasks.size} tasks",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
            items(tasks, key = { it.optText("id") }) { task ->
                val id = task.optText("id")
                val expanded = openTask?.optText("id") == id
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, TASK_COLORS[task.optText("status")] ?: Cyan),
                    onClick = {
                        openTask = if (expanded) null else task
                        timeline = null
                        if (!expanded) scope.launch { refresh() }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row {
                            StatusChip(task.optText("status"))
                            Spacer(Modifier.width(8.dp))
                            Text(task.optText("title"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        }
                        if (expanded) {
                            Spacer(Modifier.height(8.dp))
                            Text(task.optText("goal"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            timeline?.let { data ->
                                Spacer(Modifier.height(10.dp))
                                TimelineBody(data, onHandoff = { call("/tasks/$id/handoff") }, onResume = { waitId ->
                                    call("/waits/$waitId/fire")
                                })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineBody(data: JSONObject, onHandoff: () -> Unit, onResume: (String) -> Unit) {
    val waits = data.optJSONArray("waits") ?: JSONArray()
    val runs = data.optJSONArray("runs") ?: JSONArray()
    Text("Runs: ${runs.length()} · Waits: ${waits.length()}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    for (index in 0 until waits.length()) {
        val wait = waits.optJSONObject(index) ?: continue
        if (wait.optString("status") == "pending" && wait.optText("kind") != "timer") {
            Spacer(Modifier.height(8.dp))
            Text("Waiting on you (${wait.optText("kind")})", style = MaterialTheme.typography.labelMedium, color = Warn)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                Button(onClick = onHandoff) { Text("Take control") }
                OutlinedButton(onClick = { onResume(wait.optText("id")) }) { Text("Resume") }
            }
        }
    }
}
