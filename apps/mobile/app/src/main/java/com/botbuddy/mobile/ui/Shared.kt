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
import com.botbuddy.mobile.ui.theme.Coral
import com.botbuddy.mobile.ui.theme.Cyan
import com.botbuddy.mobile.ui.theme.Danger
import com.botbuddy.mobile.ui.theme.Ok
import com.botbuddy.mobile.ui.theme.Warn

fun statusColor(status: String): Color = when (status) {
    "running" -> Coral
    "waiting" -> Warn
    "done" -> Ok
    "failed", "cancelled", "interrupted" -> Danger
    else -> Cyan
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
