package com.botbuddy.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.ConnectionStore
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.ui.theme.Coral
import com.botbuddy.mobile.ui.theme.Cyan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Pair with the laptop: scan (later) or paste the payload shown by Desktop ▸ Settings ▸
 * Paired phones, or type host / port / code by hand. The laptop issues a one-time code
 * (5 minutes) and this screen exchanges it for this device's long-lived token.
 */
@Composable
fun PairScreen(store: ConnectionStore, api: ApiClient, onPaired: () -> Unit) {
    var payload by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("8787") }
    var code by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(android.os.Build.MODEL ?: "Phone") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun applyPayload(text: String) {
        val trimmed = text.trim()
        if (trimmed.startsWith("{")) {
            runCatching {
                val json = JSONObject(trimmed)
                host = json.optText("host").ifBlank { host }
                port = json.optInt("port", port.toIntOrNull() ?: 8787).toString()
                code = json.optText("code").ifBlank { code }
                if (json.has("name")) name = json.optText("name").ifBlank { name }
            }
        } else if (trimmed.contains('-') && trimmed.length <= 9) {
            code = trimmed.uppercase()
        }
    }

    Box(modifier = Modifier.fillMaxSize().padding(24.dp)) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
            MascotHead(size = 64.dp)
            Spacer(Modifier.height(16.dp))
            Text("Pair with your laptop", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Desktop ▸ Settings ▸ Paired phones ▸ Pair a phone… shows the code.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            OutlinedTextField(
                value = payload,
                onValueChange = { payload = it; applyPayload(it) },
                label = { Text("Paste pairing payload or code") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("Laptop tailnet IP") },
                    modifier = Modifier.weight(1.4f),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Port") },
                    modifier = Modifier.weight(0.8f),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.uppercase() },
                    label = { Text("Pairing code") },
                    modifier = Modifier.weight(1.2f),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("This device's name") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
            }
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = {
                    busy = true
                    error = ""
                    scope.launch {
                        try {
                            val result = withContext(Dispatchers.IO) {
                                api.claim(host.trim(), port.toIntOrNull() ?: 8787, code, name.ifBlank { "Phone" })
                            }
                            store.baseUrl = "http://${host.trim()}:${port.toIntOrNull() ?: 8787}"
                            store.token = result.optText("token")
                            store.deviceId = result.optText("deviceId")
                            store.deviceName = result.optText("name").ifBlank { name }
                            busy = false
                            onPaired()
                        } catch (throwable: Exception) {
                            busy = false
                            error = throwable.message ?: "pairing failed"
                        }
                    }
                },
                enabled = !busy && host.isNotBlank() && code.isNotBlank(),
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.size(8.dp))
                }
                Text("Pair")
            }
            if (error.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Minimal nod to the desktop's CSS mascot: coral head, two cyan eyes, coral mouth. */
@Composable
fun MascotHead(size: androidx.compose.ui.unit.Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size / 3))
            .background(Coral),
        contentAlignment = Alignment.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(size / 5)) {
            Box(modifier = Modifier.size(size / 5).clip(RoundedCornerShape(50)).background(Cyan))
            Box(modifier = Modifier.size(size / 5).clip(RoundedCornerShape(50)).background(Cyan))
        }
    }
}
