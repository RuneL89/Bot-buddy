package com.botbuddy.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Secondary surfaces: Tasks, Routines, Coding, Status — indexes match MainTabs. */
@Composable
fun MoreScreen(onOpen: (Int) -> Unit) {
    val entries = listOf(
        Triple("Tasks", "Timelines, Take control, Resume", 10),
        Triple("Routines", "08:00 briefing · triage · run now", 11),
        Triple("Coding", "Start full-auto runs on the laptop", 12),
        Triple("Remote", "See and control the laptop's screen", 14),
        Triple("Status", "Laptop link, device, approvals", 13),
    )
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("More", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(10.dp))
        entries.forEach { (title, subtitle, index) ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onOpen(index) }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleSmall)
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
