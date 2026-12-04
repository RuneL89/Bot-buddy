package com.botbuddy.mobile.ui.theme

import androidx.compose.ui.graphics.Color

// Bot Buddy palette (mirrors apps/desktop/src/renderer/src/styles.css).
// Lives apart from the Material scheme so tests can pin the values on the plain JVM.
val Bg = Color(0xFF0A0C11)
val BgPanel = Color(0xFF121620)
val BgPanelHigh = Color(0xFF1D2331)

// Input borders and dividers (VIS-03): the old #242B3A was 1.28:1 on the panel — invisible.
// #606B80 is the plan's outlineStrong token (≈3.4:1 on panel), past the 3:1 non-text floor.
val Outline = Color(0xFF606B80)
val TextMain = Color(0xFFE9EDF7)
val TextMuted = Color(0xFF8D96AB)
val Coral = Color(0xFFFF7A59)
val Cyan = Color(0xFF4FD1C5)
val Warn = Color(0xFFF0B35B)
val Danger = Color(0xFFFF5F6D)
val Ok = Color(0xFF5FD48A)
