package com.contour.eq.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.contour.eq.data.EqProfile
import com.contour.eq.data.OutputKind
import com.contour.eq.dsp.CurveBuilder
import java.util.Locale
import kotlin.math.ln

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
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Surface1),
    ) { Column(Modifier.padding(16.dp)) { content() } }
}

/** Frequency-response graph of what you actually hear (curve + preamp). */
@Composable
fun CurveGraph(profile: EqProfile, volume: Double, modifier: Modifier = Modifier) {
    val pts = CurveBuilder.displayCurve(profile, 160, volume)
    val range = 15.0
    Canvas(modifier.fillMaxWidth().height(170.dp)) {
        val w = size.width; val h = size.height
        fun x(f: Double) = (ln(f / CurveBuilder.MIN_FREQ) / ln(CurveBuilder.MAX_FREQ / CurveBuilder.MIN_FREQ) * w).toFloat()
        fun y(db: Double) = (h / 2 - db.coerceIn(-range, range) / range * (h / 2)).toFloat()

        drawRoundRect(Surface2, cornerRadius = CornerRadius(24f, 24f))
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
        drawPath(fill, Brush.verticalGradient(listOf(Accent.copy(alpha = 0.28f), Accent.copy(alpha = 0.02f))))
        drawPath(line, Accent, style = Stroke(width = 5f))
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("20", "100", "1k", "10k", "20k").forEach {
            Text(it, color = TextDim, fontSize = 11.sp)
        }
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
    val latestOnChange by rememberUpdatedState(onChange)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(String.format(Locale.US, "%+.1f", value), fontSize = 10.sp, color = if (value == 0.0) TextDim else Accent)
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .width(28.dp)
                .height(190.dp)
                .pointerInput(range) {
                    fun toValue(yPx: Float): Double {
                        val t = 1.0 - (yPx / size.height).coerceIn(0f, 1f)
                        val v = range.start + t * span
                        return (Math.round(v * 2) / 2.0).coerceIn(range.start, range.endInclusive)
                    }
                    detectVerticalDragGestures(
                        onDragStart = { latestOnChange(toValue(it.y)) },
                    ) { change, _ -> change.consume(); latestOnChange(toValue(change.position.y)) }
                }
                .pointerInput(range) {
                    detectTapGestures(onDoubleTap = { latestOnChange(0.0) })
                }
        ) {
            Canvas(Modifier.matchParentSize()) {
                val cx = size.width / 2
                val track = 6f
                drawRoundRect(Surface2, Offset(cx - track / 2, 0f), Size(track, size.height), CornerRadius(track))
                val zeroY = size.height * (1 - ((0.0 - range.start) / span)).toFloat()
                val vy = size.height * (1 - ((value - range.start) / span)).toFloat()
                val top = minOf(zeroY, vy); val bottom = maxOf(zeroY, vy)
                drawRoundRect(Accent, Offset(cx - track / 2, top), Size(track, bottom - top), CornerRadius(track))
                drawLine(Color.White.copy(alpha = 0.25f), Offset(cx - 10, zeroY), Offset(cx + 10, zeroY), 2f)
                drawCircle(Color.White, radius = 18f, center = Offset(cx, vy))
                drawCircle(Accent, radius = 11f, center = Offset(cx, vy))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(label, fontSize = 10.sp, color = TextDim, textAlign = TextAlign.Center)
    }
}

@Composable
fun LabeledSlider(
    title: String,
    value: Double,
    valueText: String,
    range: ClosedFloatingPointRange<Double>,
    onChange: (Double) -> Unit,
    enabled: Boolean = true,
    steps: Int = 0,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(valueText, color = if (enabled) Accent else TextDim, style = MaterialTheme.typography.bodyMedium)
        }
        Slider(
            value = value.toFloat().coerceIn(range.start.toFloat(), range.endInclusive.toFloat()),
            onValueChange = { onChange(it.toDouble()) },
            valueRange = range.start.toFloat()..range.endInclusive.toFloat(),
            enabled = enabled,
            steps = steps,
        )
    }
}

@Composable
fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextDim)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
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
