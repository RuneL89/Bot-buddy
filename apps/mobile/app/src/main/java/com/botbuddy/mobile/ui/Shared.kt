package com.botbuddy.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.ui.theme.success

/** Status accents come from theme roles (VIS-04): running coral, waiting amber, done green. */
@Composable
fun statusColor(status: String): Color = when (status) {
    "running" -> MaterialTheme.colorScheme.primary
    "waiting" -> MaterialTheme.colorScheme.tertiary
    "done" -> MaterialTheme.colorScheme.success
    "failed", "cancelled", "interrupted" -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.secondary
}

@Composable
fun StatusChip(status: String) {
    Text(
        status,
        style = MaterialTheme.typography.labelSmall,
        color = statusColor(status),
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
