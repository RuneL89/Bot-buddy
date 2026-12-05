package com.botbuddy.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.ApprovalsStore
import com.botbuddy.mobile.data.ConnState
import com.botbuddy.mobile.data.ConnectionStore
import com.botbuddy.mobile.data.Mood
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.ui.theme.success
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Connection details (sprint 8 decision): this is the Laptop screen's second section, not
 * a screen of its own — Hub ▸ Laptop draws the shell header and the HW-1 state card above.
 * Keeps the laptop link state, pending approvals, bots, the update check and Unpair
 * (STAT-03 diagnostics live in the state card; the address stays here, labelled).
 */
@Composable
fun StatusScreen(
    store: ConnectionStore,
    api: ApiClient,
    conn: ConnState,
    approvals: ApprovalsStore,
    onUnpair: () -> Unit = {},
) {
    var bots by remember { mutableStateOf(0) }
    var pending by remember { mutableStateOf(0) }
    var stateError by remember { mutableStateOf("") }
    var updateText by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    // F-33: unpair is irreversible from this phone — it asks first, in plain words.
    var unpairConfirmOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        while (true) {
            try {
                val text = withContext(Dispatchers.IO) { api.request("/state") }
                val json = JSONObject(text)
                bots = json.optJSONArray("bots")?.length() ?: 0
                pending = json.optInt("pendingApprovals", 0)
                stateError = ""
            } catch (throwable: Exception) {
                stateError = throwable.message ?: "laptop unreachable"
            }
            kotlinx.coroutines.delay(10_000)
        }
    }

    fun installedVersionCode(): Long = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") (info.versionCode.toLong())
    }.getOrDefault(0L)

    fun checkUpdate() {
        checking = true
        scope.launch {
            try {
                val latest = withContext(Dispatchers.IO) { JSONObject(api.request("/devices/apk/latest")) }
                val remoteCode = latest.optLong("versionCode", 0)
                val installed = installedVersionCode()
                when {
                    remoteCode <= installed -> updateText = "You're on the latest version ($installed)."
                    else -> {
                        updateText = "Downloading update to v${latest.optText("versionName")}…"
                        // Streams to disk (the APK never sits whole in memory); progress is a
                        // snapshot write, safe from a background thread.
                        val file = File(context.cacheDir, "botbuddy-update.apk")
                        withContext(Dispatchers.IO) {
                            api.downloadToFile("/devices/apk/latest?download=1", file) { pct ->
                                updateText = "Downloading update… $pct%"
                            }
                        }
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                        context.startActivity(
                            android.content.Intent(android.content.Intent.ACTION_VIEW)
                                .setDataAndType(uri, "application/vnd.android.package-archive")
                                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                        updateText = "Update downloaded — confirm the install prompt."
                    }
                }
            } catch (throwable: Exception) {
                updateText = throwable.message ?: "update check failed"
            } finally {
                checking = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BuddyMascot(mood = if (conn.live) com.botbuddy.mobile.data.Mood.IDLE else com.botbuddy.mobile.data.Mood.OFFLINE, size = 48.dp, animated = conn.live)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Connection",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    store.deviceName.ifBlank { "phone" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ConnectionChip(conn)
        }
        Spacer(Modifier.height(16.dp))

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                Label("Laptop address")
                Text(store.baseUrl, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Stat("Pending approvals", pending.toString())
                    Stat("Bots", bots.toString())
                }
                if (stateError.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(stateError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                Label("Mobile app")
                Text("Updates come straight from the laptop over Tailscale.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { checkUpdate() }, enabled = !checking) { Text(if (checking) "Checking…" else "Check for update") }
                }
                if (updateText.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(updateText, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        OutlinedButton(onClick = { unpairConfirmOpen = true }) { Text("Unpair this phone", color = MaterialTheme.colorScheme.error) }
        // STAT-05: plain words, no protocol nouns — what unpairing does, and the one thing
        // it does NOT do (the laptop keeps its Paired-phones entry until removed there).
        Text(
            "Unpairing makes this phone forget your laptop. Your phone stays on the laptop's Paired-phones list until you remove it there.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    // F-33: the confirm sits between the tap and the wipe. Cancel never unpairs; the
    // wording says the one thing the owner must know (they need the QR code again).
    if (unpairConfirmOpen) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { unpairConfirmOpen = false },
            title = { Text("Forget this laptop?") },
            text = { Text("You will need its QR code to pair again.") },
            confirmButton = {
                TextButton(onClick = {
                    unpairConfirmOpen = false
                    onUnpair()
                }) { Text("Forget", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { unpairConfirmOpen = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
fun ConnectionChip(conn: ConnState) {
    val color = when {
        conn.live -> MaterialTheme.colorScheme.success
        conn.detail.startsWith("connecting") -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.error
    }
    // A11Y-02: the chip's colour dot is invisible to TalkBack, so the state is spoken
    // in words on the chip itself ("Connection: live — detail"), not left to colour.
    val spokenState = when {
        conn.live -> "live"
        conn.detail.startsWith("connecting") -> "connecting"
        else -> "offline"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .semantics { contentDescription = "Connection: $spokenState — ${conn.detail}" },
    ) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(conn.detail, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Stat(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(value, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
