package com.botbuddy.mobile.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import com.botbuddy.mobile.ui.theme.BgPanelHigh
import com.botbuddy.mobile.ui.theme.Cyan
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography

/**
 * GFM markdown for chat bubbles — bold, lists, tables, code — matching the desktop's
 * rendering (MemoMarkdown). The library API lives here so it stays a one-file concern.
 */
@Composable
fun MarkdownText(content: String, modifier: Modifier = Modifier) {
    Markdown(
        content,
        colors = markdownColor(
            text = MaterialTheme.colorScheme.onSurface,
            codeText = Cyan,
            inlineCodeText = Cyan,
            linkText = Cyan,
            codeBackground = BgPanelHigh,
            inlineCodeBackground = BgPanelHigh,
            dividerColor = MaterialTheme.colorScheme.outline,
            tableText = MaterialTheme.colorScheme.onSurface,
            tableBackground = MaterialTheme.colorScheme.surfaceVariant,
        ),
        typography = markdownTypography(
            h1 = MaterialTheme.typography.titleLarge,
            h2 = MaterialTheme.typography.titleMedium,
            h3 = MaterialTheme.typography.titleSmall,
            h4 = MaterialTheme.typography.titleSmall,
            h5 = MaterialTheme.typography.bodyLarge,
            h6 = MaterialTheme.typography.bodyLarge,
            text = MaterialTheme.typography.bodyMedium,
            code = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            inlineCode = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = FontFamily.Monospace,
                color = Cyan,
            ),
            quote = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
            paragraph = MaterialTheme.typography.bodyMedium,
            ordered = MaterialTheme.typography.bodyMedium,
            bullet = MaterialTheme.typography.bodyMedium,
            list = MaterialTheme.typography.bodyMedium,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}
