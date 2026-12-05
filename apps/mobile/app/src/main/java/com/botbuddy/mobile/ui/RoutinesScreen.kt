package com.botbuddy.mobile.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.optText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Routines: list, enable/pause, run now, and the two 08:00 presets. */
@Composable
fun RoutinesScreen(
    api: ApiClient,
    onToast: (String) -> Unit,
    focusId: String? = null,
    linkLive: Boolean = true,
    pendingCount: Int = 0,
    onOpenDecisions: () -> Unit = {},
) {
    var routines by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    // TASK-06: same honest states as Tasks — a failed fetch shows its error with Retry,
    // never the empty-state line.
    var loadError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var retryTrigger by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    suspend fun refresh() = withContext(Dispatchers.IO) {
        loading = true
        try {
            val array = JSONArray(api.request("/routines"))
            routines = (0 until array.length()).map { array.getJSONObject(it) }
            loadError = null
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (throwable: Exception) {
            loadError = throwable.message ?: "couldn't reach the laptop"
        } finally {
            loading = false
        }
    }

    // Fetch on entry; Retry bumps the key so the same effect re-runs the fetch.
    LaunchedEffect(retryTrigger) { refresh() }

    // R0-03: a routine notification deep link lands here — scroll to it and mark it.
    LaunchedEffect(focusId, routines) {
        if (focusId == null) return@LaunchedEffect
        val index = routines.indexOfFirst { it.optText("id") == focusId }
        if (index >= 0) listState.animateScrollToItem(index)
    }

    fun call(method: String, path: String, body: JSONObject? = null, done: () -> Unit = {}) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { api.request(path, method, body) } }
                .onSuccess { onToast("Saved") }
                .onFailure { onToast(it.message ?: "failed") }
            done()
            refresh()
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        // Shared shell header (sprint 8) — Routines is a Hub sub-screen now.
        ShellTopBar(title = "Routines", linkLive = linkLive, pendingCount = pendingCount, onOpenDecisions = onOpenDecisions)
        Text("Scheduled work that runs on the laptop", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when {
            loadError != null -> {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Couldn't load routines — $loadError",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = { retryTrigger++ }) { Text("Retry") }
            }
            loading && routines.isEmpty() -> Text(
                "Loading routines…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            routines.isEmpty() -> Unit // genuinely none; the list below stays empty
            else -> Unit
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { call("POST", "/routines", JSONObject().put("preset", "morning_briefing")) }) { Text("+ 08:00 briefing") }
            TextButton(onClick = { call("POST", "/routines", JSONObject().put("preset", "inbox_triage")) }) { Text("+ 08:00 triage") }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
            items(routines, key = { it.optText("id") }) { routine ->
                val id = routine.optText("id")
                val enabled = routine.optBoolean("enabled")
                val focused = focusId != null && id == focusId
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = if (focused) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(routine.optText("name"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Switch(checked = enabled, onCheckedChange = {
                                call("PATCH", "/routines/$id", JSONObject().put("enabled", it))
                            })
                        }
                        val runs = routine.optJSONArray("runs")
                        Text(
                            buildString {
                                append(if (enabled) "enabled" else "paused")
                                val nextRun = specNext(routine)
                                if (nextRun.isNotBlank()) append(" · next $nextRun")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(modifier = Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { call("POST", "/routines/$id/run") }) { Text("Run now") }
                        }
                    }
                }
            }
        }
    }
}

private fun specNext(routine: JSONObject): String {
    // nextRunAt lives in the trigger spec joined by the API? The /routines rows expose
    // trigger fields flattened — read both shapes defensively.
    return routine.optText("nextRunAt").ifBlank { routine.optText("next_run_at") }
}
