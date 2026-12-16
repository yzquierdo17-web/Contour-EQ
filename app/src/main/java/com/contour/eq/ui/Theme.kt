package com.contour.eq.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * Live appearance settings. Colours below read these, so flipping the theme or contrast
 * re-colours everything; drawing code reads the effect knobs at draw time.
 */
object Look {
    /** Brushed-aluminium light theme instead of the dark one. */
    var light by mutableStateOf(false)
    var highContrast by mutableStateOf(false)
    /** 0..1.5 multiplier for cast shadows. */
    var shadowStrength by mutableFloatStateOf(1f)
    /** 0..2 multiplier for how far the light moves when tilting. */
    var tiltSensitivity by mutableFloatStateOf(1f)
    /** How many past spectrum frames the waterfall shows. */
    var waterfallDepth by mutableIntStateOf(22)
    /** Simpler rendering for slower phones (no blur, shallower waterfall, no panel tilt). */
    var lowQuality by mutableStateOf(false)

    val effectiveWaterfall: Int get() = if (lowQuality) minOf(10, waterfallDepth) else waterfallDepth
}

/** Teal used on dark display glass (graph, waterfall); stays bright in every theme. */
val ScreenAccent = Color(0xFF4FD1C5)

val Accent: Color get() = if (Look.light) Color(0xFF0A8F84) else Color(0xFF4FD1C5)
val AccentDim: Color get() = if (Look.light) Color(0xFF9ADCD5) else Color(0xFF2B6F69)
val Bg: Color get() = if (Look.light) Color(0xFFE3E6EB) else Color(0xFF0E0F13)
val Surface1: Color get() = if (Look.light) Color(0xFFEEF0F3) else Color(0xFF171920)
val Surface2: Color get() = if (Look.light) Color(0xFFDDE1E7) else Color(0xFF20232C)
val TextDim: Color
    get() = when {
        Look.light && Look.highContrast -> Color(0xFF2E323B)
        Look.light -> Color(0xFF596070)
        Look.highContrast -> Color(0xFFC9CDD6)
        else -> Color(0xFF8A90A0)
    }
val Warn: Color get() = if (Look.light) Color(0xFFB45309) else Color(0xFFF6AD55)
val Violet = Color(0xFF9F7AEA)

@Composable
fun ContourTheme(content: @Composable () -> Unit) {
    val scheme = if (Look.light) {
        lightColorScheme(
            primary = Accent,
            onPrimary = Color.White,
            primaryContainer = AccentDim,
            secondary = Violet,
            background = Bg,
            surface = Surface1,
            surfaceVariant = Surface2,
            surfaceContainer = Surface1,
            surfaceContainerHigh = Color(0xFFF4F5F8),
            surfaceContainerHighest = Color(0xFFFFFFFF),
            onSurface = if (Look.highContrast) Color.Black else Color(0xFF1A1D24),
            onSurfaceVariant = TextDim,
            outline = Color(0xFFA9B0BC),
        )
    } else {
        darkColorScheme(
            primary = Accent,
            onPrimary = Color(0xFF00201D),
            primaryContainer = AccentDim,
            secondary = Violet,
            background = Bg,
            surface = Surface1,
            surfaceVariant = Surface2,
            surfaceContainer = Surface1,
            surfaceContainerHigh = Color(0xFF22252F),
            surfaceContainerHighest = Color(0xFF2A2E3A),
            onSurface = if (Look.highContrast) Color.White else Color(0xFFE6E8EE),
            onSurfaceVariant = TextDim,
            outline = Color(0xFF3A3F4C),
        )
    }
    MaterialTheme(colorScheme = scheme) {
        // Text outside a Surface would otherwise default to black, unreadable on the dark theme
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides scheme.onSurface,
            content = content,
        )
    }
}
