package com.botbuddy.mobile.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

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
