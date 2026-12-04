package com.botbuddy.mobile.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Bot Buddy palette (mirrors apps/desktop/src/renderer/src/styles.css)
val Bg = Color(0xFF0A0C11)
val BgPanel = Color(0xFF121620)
val BgPanelHigh = Color(0xFF1D2331)
val Outline = Color(0xFF242B3A)
val TextMain = Color(0xFFE9EDF7)
val TextMuted = Color(0xFF8D96AB)
val Coral = Color(0xFFFF7A59)
val Cyan = Color(0xFF4FD1C5)
val Warn = Color(0xFFF0B35B)
val Danger = Color(0xFFFF5F6D)
val Ok = Color(0xFF5FD48A)

private val DarkColors = darkColorScheme(
    primary = Coral,
    onPrimary = Color(0xFF16100D),
    secondary = Cyan,
    onSecondary = Color(0xFF0E1514),
    background = Bg,
    onBackground = TextMain,
    surface = BgPanel,
    onSurface = TextMain,
    surfaceVariant = BgPanelHigh,
    onSurfaceVariant = TextMuted,
    outline = Outline,
    error = Danger,
)

/** Always dark — Bot Buddy is a dark-first product, same as the desktop app. */
@Composable
fun BotBuddyTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkColors, content = content)
}
