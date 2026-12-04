package com.botbuddy.mobile.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography

/**
 * GFM markdown for chat bubbles — bold, lists, tables, code — matching the desktop's
 * rendering (MemoMarkdown). The library API lives here so it stays a one-file concern.
 * Colours come from theme roles (VIS-04): cyan accents are `secondary`, code backgrounds
 * `surfaceVariant`.
 */
@Composable
fun MarkdownText(content: String, modifier: Modifier = Modifier) {
    val body = MaterialTheme.typography.bodyLarge // plan §5.2: chat body 16/24 (VIS-06)
    Markdown(
        content,
        colors = markdownColor(
            text = MaterialTheme.colorScheme.onSurface,
            codeText = MaterialTheme.colorScheme.secondary,
            inlineCodeText = MaterialTheme.colorScheme.secondary,
            linkText = MaterialTheme.colorScheme.secondary,
            codeBackground = MaterialTheme.colorScheme.surfaceVariant,
            inlineCodeBackground = MaterialTheme.colorScheme.surfaceVariant,
            dividerColor = MaterialTheme.colorScheme.outlineVariant,
            tableText = MaterialTheme.colorScheme.onSurface,
            tableBackground = MaterialTheme.colorScheme.surfaceVariant,
        ),
        typography = markdownTypography(
            h1 = MaterialTheme.typography.titleLarge,
            h2 = MaterialTheme.typography.titleMedium,
            h3 = MaterialTheme.typography.titleSmall,
            h4 = MaterialTheme.typography.titleSmall,
            h5 = body,
            h6 = body,
            text = body,
            code = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            inlineCode = body.copy(fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.secondary),
            quote = body.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
            paragraph = body,
            ordered = body,
            bullet = body,
            list = body,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}
