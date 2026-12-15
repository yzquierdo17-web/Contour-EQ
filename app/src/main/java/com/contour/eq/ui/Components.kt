package com.contour.eq.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.contour.eq.data.Correction
import com.contour.eq.data.EqProfile
import com.contour.eq.data.Repository
import com.contour.eq.data.OutputKind
import com.contour.eq.dsp.CurveBuilder
import java.util.Locale
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt

fun kindIcon(kind: OutputKind): ImageVector = when (kind) {
    OutputKind.BLUETOOTH -> Icons.Filled.Bluetooth
    OutputKind.USB -> Icons.Filled.Usb
    OutputKind.WIRED -> Icons.Filled.Headphones
    OutputKind.SPEAKER -> Icons.Filled.Speaker
    OutputKind.OTHER -> Icons.Filled.Cable
}

fun fmtDb(v: Double) = String.format(Locale.US, "%+.1f dB", v)
fun fmtHz(v: Double) = if (v >= 1000) String.format(Locale.US, "%.1f kHz", v / 1000).replace(".0 k", " k")
else String.format(Locale.US, "%.0f Hz", v)

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().raised().padding(16.dp)) { content() }
}

/**
 * Frequency-response graph of the EQ shape. Optionally draws a live spectrum behind it
 * and draggable handles for parametric bands (drag = move freq/gain, double-tap = add band).
 */
@Composable
fun CurveGraph(
    profile: EqProfile,
    volume: Double,
    modifier: Modifier = Modifier,
    spectrum: () -> FloatArray? = { null },
    editable: Boolean = false,
    onBandDrag: (index: Int, freq: Double, gainDb: Double) -> Unit = { _, _, _ -> },
    onAddBand: (freq: Double, gainDb: Double) -> Unit = { _, _ -> },
    correction: Correction? = null,
) {
    // the curve maths only reruns when what you hear changes, not on every redraw
    val target = remember(profile, correction, volume) {
        CurveBuilder.displayCurve(Repository.withCorrection(profile, correction), 160, volume, withPreamp = false)
    }
    var shownPts by remember { mutableStateOf(target) }
    // Big jumps (switching preset/device) glide like the audio does; slider drags stay instant.
    LaunchedEffect(target) {
        val from = shownPts
        val jump = if (from.size == target.size) from.indices.maxOfOrNull { kotlin.math.abs(from[it].second - target[it].second) } ?: 0.0 else 0.0
        if (jump < 1.5) {
            shownPts = target
        } else {
            animate(0f, 1f, animationSpec = tween(280, easing = FastOutSlowInEasing)) { v, _ ->
                shownPts = from.mapIndexed { i, p -> p.first to p.second + (target[i].second - p.second) * v }
            }
        }
    }
    val pts = shownPts
    val corrPts = remember(correction) {
        correction?.takeIf { it.enabled }?.let {
            CurveBuilder.displayCurve(
                EqProfile(
                    "c", "c", paramBands = it.bands + com.contour.eq.data.Targets.bands(it.target, it.targetBass, it.targetTilt),
                    customCurve = it.curve, autoPreamp = false,
                ), 120, withPreamp = false,
            )
        }
    }
    val range = 15.0
    val span = ln(CurveBuilder.MAX_FREQ / CurveBuilder.MIN_FREQ)
    val bands = profile.paramBands
    val latestDrag by rememberUpdatedState(onBandDrag)
    val latestAdd by rememberUpdatedState(onAddBand)
    val latestBands by rememberUpdatedState(bands)
    var dragging by remember { mutableIntStateOf(-1) }

    fun freqAt(x: Float, w: Float) = (CurveBuilder.MIN_FREQ * exp(x / w * span)).coerceIn(20.0, 20000.0)
    fun gainAt(y: Float, h: Float) = ((h / 2 - y) / (h / 2) * range).coerceIn(-range, range)

    var gesture = Modifier.fillMaxWidth().height(185.dp) // same in both modes: no layout jump
    if (editable) {
        gesture = gesture
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { pos ->
                        val w = size.width.toFloat(); val h = size.height.toFloat()
                        dragging = latestBands.indices.minByOrNull { i ->
                            val b = latestBands[i]
                            val bx = (ln(b.freq / CurveBuilder.MIN_FREQ) / span * w).toFloat()
                            val by = (h / 2 - b.gainDb.coerceIn(-range, range) / range * (h / 2)).toFloat()
                            (bx - pos.x) * (bx - pos.x) + (by - pos.y) * (by - pos.y)
                        }?.takeIf { i ->
                            val b = latestBands[i]
                            val bx = (ln(b.freq / CurveBuilder.MIN_FREQ) / span * w).toFloat()
                            val by = (h / 2 - b.gainDb.coerceIn(-range, range) / range * (h / 2)).toFloat()
                            hypot(bx - pos.x, by - pos.y) < 70f
                        } ?: -1
                    },
                    onDragEnd = { dragging = -1 },
                    onDragCancel = { dragging = -1 },
                ) { change, _ ->
                    if (dragging >= 0) {
                        change.consume()
                        val w = size.width.toFloat(); val h = size.height.toFloat()
                        val f = freqAt(change.position.x, w)
                        val g = (gainAt(change.position.y, h) * 10).roundToInt() / 10.0
                        latestDrag(dragging, if (f < 100) (f * 10).roundToInt() / 10.0 else f.roundToInt().toDouble(), g)
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { pos ->
                    val w = size.width.toFloat(); val h = size.height.toFloat()
                    latestAdd(freqAt(pos.x, w).roundToInt().toDouble(), (gainAt(pos.y, h) * 10).roundToInt() / 10.0)
                })
            }
    }

    // Waterfall history: newest spectrum frame in front, older ones recede into the screen
    val history = remember { ArrayDeque<FloatArray>() }
    var historyTick by remember { mutableIntStateOf(0) }
    // spectrum frames are read here, outside composition: 20 updates a second only redraw the canvas
    val latestSpectrum by rememberUpdatedState(spectrum)
    LaunchedEffect(Unit) {
        snapshotFlow { latestSpectrum() }.collect { frame ->
            if (frame == null) { history.clear() } else {
                history.addFirst(frame.copyOf())
                while (history.size > Look.effectiveWaterfall) history.removeLast()
            }
            historyTick++
        }
    }

    Canvas(
        modifier
            .graphicsLayer {
                // the display panel leans with the phone, like glass set into the body
                val t = Light.tilt.value
                if (!Look.lowQuality) {
                    rotationX = 4f + t.y * 5f
                    rotationY = -t.x * 6f
                }
                cameraDistance = 18f * density
            }
            .then(gesture)
            .semantics {
                contentDescription = "EQ curve. " + describeCurve(pts) +
                    if (editable) " Drag the dots to move bands, double-tap to add one." else ""
            }
    ) {
        if (historyTick < 0) return@Canvas // read so new spectrum frames redraw
        val w = size.width; val h = size.height
        fun x(f: Double) = (ln(f / CurveBuilder.MIN_FREQ) / span * w).toFloat()
        fun y(db: Double) = (h / 2 - db.coerceIn(-range, range) / range * (h / 2)).toFloat()

        drawScreen()

        // Live spectrum as a 3D waterfall: ridges drawn back to front with perspective
        if (history.isNotEmpty()) drawWaterfall(history)

        listOf(-12.0, -6.0, 6.0, 12.0).forEach {
            drawLine(Color.White.copy(alpha = 0.05f), Offset(0f, y(it)), Offset(w, y(it)), 1f)
        }
        drawLine(Color.White.copy(alpha = 0.18f), Offset(0f, y(0.0)), Offset(w, y(0.0)), 1.5f)
        listOf(50.0, 100.0, 200.0, 500.0, 1000.0, 2000.0, 5000.0, 10000.0).forEach {
            drawLine(Color.White.copy(alpha = 0.05f), Offset(x(it), 0f), Offset(x(it), h), 1f)
        }

        val line = Path()
        pts.forEachIndexed { i, (f, db) -> if (i == 0) line.moveTo(x(f), y(db)) else line.lineTo(x(f), y(db)) }
        val fill = Path().apply {
            addPath(line); lineTo(w, y(0.0)); lineTo(0f, y(0.0)); close()
        }
        drawPath(fill, Brush.verticalGradient(listOf(ScreenAccent.copy(alpha = 0.34f), ScreenAccent.copy(alpha = 0.03f)), 0f, h))
        if (corrPts != null) {
            val cp = Path()
            corrPts.forEachIndexed { i, (f, db) -> if (i == 0) cp.moveTo(x(f), y(db)) else cp.lineTo(x(f), y(db)) }
            drawPath(cp, Color.White.copy(alpha = 0.45f), style = Stroke(2.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
        }
        // extrude the curve: stacked darker copies give it thickness, lit side on top
        val depthDx = 1.1f - Light.tilt.value.x * 0.8f
        val depthDy = 1.5f - Light.tilt.value.y * 0.6f
        for (d in 7 downTo 1) {
            translate(depthDx * d, depthDy * d) {
                drawPath(line, Color(0xFF0F3E3A).copy(alpha = 0.9f - d * 0.08f), style = Stroke(5f))
            }
        }
        drawGlow(line, ScreenAccent)

        if (editable) {
            bands.forEachIndexed { i, b ->
                val c = Offset(x(b.freq), y(if (b.type.usesGain) b.gainDb else 0.0))
                val active = i == dragging
                drawSphere(c, if (active) 22f else 16f, if (b.enabled) ScreenAccent else TextDim)
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("20", "100", "1k", "10k", "20k").forEach {
            Text(it, color = TextDim, fontSize = 11.sp)
        }
    }
}

/** Spoken summary of a curve for screen readers, e.g. "Bass +5 dB, mids 0, treble +2 dB". */
private fun describeCurve(pts: List<Pair<Double, Double>>): String {
    fun avg(lo: Double, hi: Double) = pts.filter { it.first in lo..hi }.map { it.second }.average().takeIf { !it.isNaN() } ?: 0.0
    fun fmt(v: Double) = if (kotlin.math.abs(v) < 0.5) "flat" else String.format(Locale.US, "%+.0f dB", v)
    return "Bass ${fmt(avg(20.0, 250.0))}, mids ${fmt(avg(250.0, 4000.0))}, treble ${fmt(avg(4000.0, 20000.0))}."
}

private fun DrawScope.drawWaterfall(history: ArrayDeque<FloatArray>) {
    val w = size.width; val h = size.height
    val total = Look.effectiveWaterfall.coerceAtLeast(1)
    for (k in history.indices.reversed()) {
        if (k >= total) continue
        val frame = history[k]
        val depth = k.toFloat() / total
        val scale = 1f - depth * 0.42f            // narrower further back
        val base = h - 4f - depth * h * 0.46f      // and higher up the screen
        val amp = h * 0.5f * (1f - depth * 0.45f)
        val left = w * (1f - scale) / 2
        val n = frame.size
        val ridge = Path()
        ridge.moveTo(left, base)
        for (i in 0 until n) ridge.lineTo(left + i.toFloat() / (n - 1) * w * scale, base - frame[i].coerceIn(0f, 1f) * amp)
        ridge.lineTo(left + w * scale, base)
        ridge.close()
        val fade = (1f - depth).coerceIn(0f, 1f)
        drawPath(ridge, Brush.verticalGradient(listOf(Violet.copy(alpha = 0.32f * fade), Color(0xFF0B0D13).copy(alpha = 0.9f * fade)), base - amp, base))
        drawPath(ridge, Color(0xFFB794F4).copy(alpha = 0.55f * fade * fade), style = Stroke(if (k == 0) 2.5f else 1.4f))
    }
}

/** A classic vertical EQ fader. */
@Composable
fun VerticalFader(
    value: Double,
    onChange: (Double) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Double> = -12.0..12.0,
) {
    val span = range.endInclusive - range.start
    val haptic = LocalHapticFeedback.current
    val latestValue by rememberUpdatedState(value)
    val hapticChange by rememberUpdatedState<(Double) -> Unit>({ v ->
        // a detent at 0 dB you can feel
        if (v != latestValue && (latestValue * v <= 0.0)) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onChange(v)
    })
    var typing by remember { mutableStateOf(false) }
    if (typing) ExactDialog("$label Hz", Exact(value, range.start, range.endInclusive, "dB") { onChange((it * 10).roundToInt() / 10.0) }) { typing = false }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            String.format(Locale.US, "%+.1f", value), fontSize = 10.sp, color = if (value == 0.0) TextDim else Accent,
            modifier = Modifier.clickable { typing = true }.padding(2.dp),
        )
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .width(30.dp)
                .height(200.dp)
                .semantics {
                    contentDescription = "$label hertz"
                    stateDescription = String.format(Locale.US, "%+.1f decibels", value)
                    progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.start.toFloat()..range.endInclusive.toFloat(), 47)
                    setProgress { t -> hapticChange((Math.round(t * 2) / 2.0).coerceIn(range.start, range.endInclusive)); true }
                }
                .pointerInput(range) {
                    fun toValue(yPx: Float): Double {
                        val t = 1.0 - ((yPx - 15f) / (size.height - 30f)).coerceIn(0f, 1f)
                        val v = range.start + t * span
                        return (Math.round(v * 2) / 2.0).coerceIn(range.start, range.endInclusive)
                    }
                    detectVerticalDragGestures(
                        onDragStart = { hapticChange(toValue(it.y)) },
                    ) { change, _ -> change.consume(); hapticChange(toValue(change.position.y)) }
                }
                .pointerInput(range) {
                    detectTapGestures(onDoubleTap = { hapticChange(0.0) })
                }
        ) {
            Canvas(Modifier.matchParentSize()) {
                val cx = size.width / 2
                val track = 10f
                val knobH = 30f
                val usable = size.height - knobH
                fun yOf(v: Double) = knobH / 2 + usable * (1 - ((v - range.start) / span)).toFloat()
                // sunken slot
                drawRoundRect(
                    Brush.horizontalGradient(listOf(Color.Black, Color(0xFF1A1D26), Color.Black), cx - track / 2, cx + track / 2),
                    Offset(cx - track / 2, 0f), Size(track, size.height), CornerRadius(track),
                )
                drawRoundRect(
                    Color.White.copy(alpha = 0.08f), Offset(cx - track / 2, 0f), Size(track, size.height), CornerRadius(track),
                    style = Stroke(1f),
                )
                // scale ticks
                for (db in listOf(-12.0, -6.0, 0.0, 6.0, 12.0)) {
                    val ty = yOf(db)
                    drawLine(Color.White.copy(alpha = if (db == 0.0) 0.35f else 0.12f), Offset(cx - 16f, ty), Offset(cx - 9f, ty), 1.5f)
                    drawLine(Color.White.copy(alpha = if (db == 0.0) 0.35f else 0.12f), Offset(cx + 9f, ty), Offset(cx + 16f, ty), 1.5f)
                }
                // glowing level inside the slot
                val zeroY = yOf(0.0)
                val vy = yOf(value)
                val top = minOf(zeroY, vy); val bottom = maxOf(zeroY, vy)
                if (bottom - top > 1f) {
                    drawRoundRect(Accent.copy(alpha = 0.25f), Offset(cx - 7f, top), Size(14f, bottom - top), CornerRadius(7f))
                    drawRoundRect(Accent, Offset(cx - 2.5f, top), Size(5f, bottom - top), CornerRadius(2.5f))
                }
                drawFaderKnob(Offset(cx, vy), size.width * 0.92f, knobH, if (value == 0.0) TextDim else Accent)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(label, fontSize = 10.sp, color = TextDim, textAlign = TextAlign.Center)
    }
}

/** Lets a value be typed exactly. [set] receives the typed number in [unit]s, already clamped. */
data class Exact(val current: Double, val min: Double, val max: Double, val unit: String, val set: (Double) -> Unit)

/** Small dialog to type a number. */
@Composable
fun ExactDialog(title: String, exact: Exact, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(String.format(Locale.US, "%.2f", exact.current).trimEnd('0').trimEnd('.')) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    text, { text = it; error = null }, singleLine = true,
                    suffix = { Text(exact.unit) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Text(
                    error ?: "From ${fmtPlain(exact.min)} to ${fmtPlain(exact.max)} ${exact.unit}",
                    color = if (error != null) MaterialTheme.colorScheme.error else TextDim,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val v = text.replace(',', '.').toDoubleOrNull()
                if (v == null) error = "Enter a number" else { exact.set(v.coerceIn(exact.min, exact.max)); onDismiss() }
            }) { Text("Set") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun fmtPlain(v: Double) = String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

@Composable
fun LabeledSlider(
    title: String,
    value: Double,
    valueText: String,
    range: ClosedFloatingPointRange<Double>,
    onChange: (Double) -> Unit,
    enabled: Boolean = true,
    steps: Int = 0,
    exact: Exact? = null,
    info: String? = null,
) {
    var typing by remember { mutableStateOf(false) }
    if (typing && exact != null) ExactDialog(title, exact) { typing = false }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (info != null) InfoTip(title, info)
            Spacer(Modifier.weight(1f))
            Text(
                valueText,
                color = if (enabled) Accent else TextDim,
                style = MaterialTheme.typography.bodyMedium,
                textDecoration = if (exact != null && enabled) TextDecoration.Underline else null,
                modifier = if (exact != null && enabled) Modifier.clickable { typing = true }.padding(4.dp) else Modifier,
            )
        }
        DepthSlider(
            value = value.toFloat(),
            range = range.start.toFloat()..range.endInclusive.toFloat(),
            onChange = { onChange(it.toDouble()) },
            enabled = enabled,
            label = title,
            stateText = valueText,
        )
    }
}

@Composable
fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, enabled: Boolean = true, info: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                if (info != null) InfoTip(title, info)
            }
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextDim)
        }
        DepthSwitch(checked, onChange, enabled, label = title)
    }
}

/** Pick a profile from the list. [allowNone] adds an "Inherit" option. */
@Composable
fun ProfilePickerDialog(
    title: String,
    profiles: List<EqProfile>,
    selectedId: String?,
    allowNone: String? = null,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                if (allowNone != null) item { PickRow(allowNone, selectedId == null) { onPick(null) } }
                items(profiles, key = { it.id }) { p ->
                    PickRow(p.name + if (p.builtIn) "" else "  ★", p.id == selectedId) { onPick(p.id) }
                }
            }
        },
    )
}

@Composable
private fun PickRow(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .background(if (selected) AccentDim.copy(alpha = 0.35f) else Color.Transparent, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
        if (selected) Icon(Icons.Filled.Check, null, tint = Accent, modifier = Modifier.size(18.dp))
    }
}

/** Hardware-style toggle button: raised when off, sinks when pressed, pressed in and lit when on. */
@Composable
fun DepthChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val p by animateFloatAsState(if (pressed) 1f else 0f, tween(if (pressed) 60 else 160), label = "press")
    val haptic = LocalHapticFeedback.current
    Box(
        modifier
            .graphicsLayer { translationY = 1.5.dp.toPx() * p; scaleX = 1f - 0.03f * p; scaleY = 1f - 0.03f * p }
            .then(if (selected) Modifier.sunken(14.dp) else Modifier.raised(14.dp, 7.dp, press = p))
            .clickable(interactionSource = source, indication = null, role = Role.Button) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .semantics { this.selected = selected }
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text(
            text,
            color = if (selected) Accent else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
