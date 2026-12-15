package com.contour.eq.ui

import android.media.audiofx.Visualizer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.contour.eq.dsp.ProProcessor
import com.contour.eq.pro.ProEngineService
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.log10
import kotlin.math.max

/** One meter reading in dBFS. [limitingDb] > 0 when the limiter is working (Pro engine only). */
data class Levels(val peakDb: Float, val rmsDb: Float, val limitingDb: Float)

private fun lin2db(v: Float) = if (v <= 1e-6f) -96f else 20 * log10(v)

/**
 * Live output levels, about 20 times a second: from the Pro engine when it's running
 * (exact, before its limiter), otherwise from Android's visualizer on the output mix.
 */
@Composable
fun rememberOutputLevels(active: Boolean): State<Levels?> {
    val state = remember { mutableStateOf<Levels?>(null) }
    LaunchedEffect(active) {
        if (!active) { state.value = null; return@LaunchedEffect }
        var vis: Visualizer? = null
        try {
            while (isActive) {
                if (ProEngineService.running) {
                    vis?.let { runCatching { it.setEnabled(false); it.release() } }; vis = null
                    val p = ProProcessor.meterPeak; val r = ProProcessor.meterRms; val g = ProProcessor.meterReductionDb
                    ProProcessor.meterPeak = 0f; ProProcessor.meterRms = 0f; ProProcessor.meterReductionDb = 0f
                    state.value = Levels(lin2db(p), lin2db(r), g)
                } else {
                    if (vis == null) {
                        vis = try {
                            Visualizer(0).apply {
                                setMeasurementMode(Visualizer.MEASUREMENT_MODE_PEAK_RMS)
                                setEnabled(true)
                            }
                        } catch (_: Throwable) { null }
                    }
                    val m = Visualizer.MeasurementPeakRms()
                    val ok = try { vis?.getMeasurementPeakRms(m) == Visualizer.SUCCESS } catch (_: Throwable) { false }
                    state.value = if (ok) Levels(m.mPeak / 100f, m.mRms / 100f, 0f) else null
                }
                delay(50)
            }
        } finally {
            vis?.let { runCatching { it.setEnabled(false); it.release() } }
        }
    }
    return state
}

/**
 * Studio-style output meter: RMS body, peak needle with hold, and a clip light that
 * glows when the signal reaches full scale (or amber while the Pro limiter is catching peaks).
 */
@Composable
fun OutputMeter(levels: Levels?, modifier: Modifier = Modifier) {
    // peak-hold memory lives outside Compose state: updating it never triggers extra recompositions
    val mem = remember { MeterMemory() }
    val now = System.currentTimeMillis()
    val peak = levels?.peakDb ?: -96f
    if (peak > mem.hold || now - mem.holdAt > 1500) { mem.hold = peak; mem.holdAt = now }
    if (peak > -0.3f) mem.clipAt = now
    val hold = mem.hold
    val clipping = now - mem.clipAt < 1500
    val limiting = (levels?.limitingDb ?: 0f) > 0.5f

    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.weight(1f).height(16.dp)) {
                val w = size.width; val h = size.height
                fun x(db: Float) = ((db.coerceIn(-48f, 0f) + 48f) / 48f) * w
                drawRoundRect(Brush.verticalGradient(listOf(Color.Black, Color(0xFF1A1D26))), cornerRadius = CornerRadius(h / 2))
                val grad = Brush.horizontalGradient(
                    0f to Color(0xFF2B6F69), 0.6f to ScreenAccent, 0.82f to Color(0xFFF6AD55), 1f to Color(0xFFE53E3E),
                    startX = 0f, endX = w,
                )
                val rms = levels?.rmsDb ?: -96f
                drawRoundRect(grad, Offset.Zero, Size(x(peak), h), CornerRadius(h / 2), alpha = 0.35f)
                drawRoundRect(grad, Offset(0f, h * 0.2f), Size(x(rms), h * 0.6f), CornerRadius(h / 2))
                // scale marks at -24, -12, -6, -3
                for (db in listOf(-24f, -12f, -6f, -3f)) drawLine(Color.White.copy(alpha = 0.15f), Offset(x(db), 0f), Offset(x(db), h), 1f)
                drawLine(Color.White, Offset(x(hold), 1f), Offset(x(hold), h - 1f), 3f)
            }
            Spacer(Modifier.width(10.dp))
            Canvas(Modifier.size(16.dp)) {
                val c = when { clipping -> Color(0xFFE53E3E); limiting -> Color(0xFFF6AD55); else -> Color(0xFF3A3F4C) }
                if (clipping || limiting) drawCircle(c.copy(alpha = 0.35f), radius = size.minDimension * 0.9f)
                drawCircle(c, radius = size.minDimension * 0.42f)
                drawCircle(Color.White.copy(alpha = 0.5f), radius = size.minDimension * 0.12f, center = center + Offset(-3f, -3f))
            }
        }
        Text(
            when {
                levels == null -> "Meter: play something"
                clipping -> "Clipping: lower a boost or the preamp"
                limiting -> String.format(Locale.US, "Limiter catching peaks (−%.1f dB)", levels.limitingDb)
                else -> String.format(Locale.US, "Peak %.1f dB · level %.1f dB", max(-96f, peak), levels.rmsDb)
            },
            color = if (clipping) Color(0xFFE53E3E) else TextDim,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private class MeterMemory {
    var hold = -96f
    var holdAt = 0L
    var clipAt = 0L
}
