package com.contour.eq.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Accent = Color(0xFF4FD1C5)
val AccentDim = Color(0xFF2B6F69)
val Bg = Color(0xFF0E0F13)
val Surface1 = Color(0xFF171920)
val Surface2 = Color(0xFF20232C)
val TextDim = Color(0xFF8A90A0)
val Warn = Color(0xFFF6AD55)
val Violet = Color(0xFF9F7AEA)

private val scheme = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF00201D),
    primaryContainer = AccentDim,
    secondary = Color(0xFF9F7AEA),
    background = Bg,
    surface = Surface1,
    surfaceVariant = Surface2,
    surfaceContainer = Surface1,
    surfaceContainerHigh = Color(0xFF22252F),
    surfaceContainerHighest = Color(0xFF2A2E3A),
    outline = Color(0xFF3A3F4C),
    onSurfaceVariant = TextDim,
)

@Composable
fun ContourTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
