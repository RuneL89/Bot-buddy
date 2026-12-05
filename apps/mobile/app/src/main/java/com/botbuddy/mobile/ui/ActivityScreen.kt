package com.botbuddy.mobile.ui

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import com.botbuddy.mobile.data.ActivityStore
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.ConnectionStore
import com.botbuddy.mobile.ui.theme.success
import kotlinx.coroutines.Dispatchers

/** What Buddy is doing: tool calls, results, approvals, tasks, screenshots — all laptop-side. */
@Composable
fun ActivityScreen(
    store: ConnectionStore,
    api: ApiClient,
    activity: ActivityStore,
    linkLive: Boolean = true,
    pendingCount: Int = 0,
    onOpenDecisions: () -> Unit = {},
) {
    val items by activity.items.collectAsState()
    var expanded by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching { activity.load(api.request("/activity?limit=120")) }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        // Shared shell header (sprint 8) — Activity is a Hub sub-screen now, still full-screen.
        ShellTopBar(title = "Activity", linkLive = linkLive, pendingCount = pendingCount, onOpenDecisions = onOpenDecisions)
        Text(
            "Live from the laptop",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            itemsIndexed(items) { index, item ->
                val itemKey = item.ts + item.title + index
                ActivityRow(item, api, expanded == itemKey, onTap = {
                    expanded = if (expanded == itemKey) null else itemKey
                })
            }
        }
    }
}

@Composable
private fun ActivityRow(item: com.botbuddy.mobile.data.ActivityUi, api: ApiClient, expanded: Boolean, onTap: () -> Unit) {
    val color = when {
        item.kind == "error" -> MaterialTheme.colorScheme.error
        item.kind == "approval" -> MaterialTheme.colorScheme.secondary
        item.kind == "task" -> MaterialTheme.colorScheme.primary
        item.kind == "result" && !item.ok -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.success
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        onClick = onTap,
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier
                        .width(8.dp)
                        .height(8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(color),
                )
                Spacer(Modifier.width(8.dp))
                Text(item.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(formatTime(item.ts), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (item.file.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                ScreenshotImage(item.file, api)
            } else if (expanded && item.detail.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(item.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ScreenshotImage(file: String, api: ApiClient) {
    val context = LocalContext.current
    // Authenticated loader: screenshots are laptop files behind the device token.
    val loader = remember(api) {
        coil.ImageLoader.Builder(context).okHttpClient(api.imageClient).build()
    }
    AsyncImage(
        model = ImageRequest.Builder(context)
            .data(api.screenshotUrl(file))
            .crossfade(true)
            .build(),
        imageLoader = loader,
        contentDescription = "Screenshot",
        contentScale = ContentScale.FillWidth,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)),
    )
}

private fun formatTime(ts: String): String {
    val millis = runCatching { java.time.Instant.parse(ts).toEpochMilli() }.getOrNull() ?: return ts
    val local = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), java.time.ZoneId.systemDefault())
    return "%02d:%02d".format(local.hour, local.minute)
}
