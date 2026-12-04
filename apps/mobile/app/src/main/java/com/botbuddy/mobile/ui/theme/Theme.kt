package com.botbuddy.mobile.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Role mapping (VIS-04 — screens reference roles, never raw palette imports):
 * coral → primary · cyan → secondary · amber/waiting → tertiary · danger → error ·
 * success has no Material role, so it hangs off the scheme as the named extension below.
 * Palette.kt keeps the mascot's literal spec colors and the two gradient-only tokens.
 */
private val DarkColors = darkColorScheme(
    primary = Coral,
    onPrimary = Color(0xFF16100D),
    primaryContainer = Color(0xFF3A2620),
    onPrimaryContainer = Color(0xFFFFB9A6),
    secondary = Cyan,
    onSecondary = Color(0xFF0E1514),
    secondaryContainer = Color(0xFF14303A),
    onSecondaryContainer = Color(0xFF9FE8E0),
    tertiary = Warn,
    onTertiary = Color(0xFF241A05),
    error = Danger,
    onError = Color(0xFF2B0709),
    background = Bg,
    onBackground = TextMain,
    surface = BgPanel,
    onSurface = TextMain,
    surfaceVariant = BgPanelHigh,
    onSurfaceVariant = TextMuted,
    outline = Outline,
    outlineVariant = Color(0xFF242B3A), // decorative dividers (plan §5.1 `border`)
)

/** "Done"/live — a success accent Material 3 has no role for (VIS-04 sweep). */
val ColorScheme.success: Color get() = Ok

/**
 * The plan's type scale (§5.2, VIS-06): chat body up to 16/24, captions pinned at 12,
 * labels medium. Material's defaults already match most rows; the overrides below are the
 * ones the plan names explicitly.
 */
private val AppTypography = Typography(
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp), // chat body (§5.2 "Body")
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp), // §5.2 "Secondary"
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp), // §5.2 "Caption"
)

/** Always dark — Bot Buddy is a dark-first product, same as the desktop app. */
@Composable
fun BotBuddyTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkColors, typography = AppTypography, content = content)
}
