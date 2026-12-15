package com.contour.eq.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.contour.eq.data.EqProfile
import com.contour.eq.dsp.CurveBuilder
import kotlin.math.ln

private const val KNOB_PAD = 26f

private fun sliderValueAt(x: Float, width: Int, range: ClosedFloatingPointRange<Float>): Float {
    val t = ((x - KNOB_PAD) / (width - 2 * KNOB_PAD)).coerceIn(0f, 1f)
    return range.start + t * (range.endInclusive - range.start)
}

/**
 * Horizontal slider with a sunken track, a glowing fill (from 0 when the range spans
 * zero, otherwise from the start) and a metal knob. A light haptic tick marks zero.
 */
@Composable
fun DepthSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: String? = null,
    stateText: String? = null,
) {
    val haptic = LocalHapticFeedback.current
    val latestValue by rememberUpdatedState(value)
    val latest by rememberUpdatedState<(Float) -> Unit>({ v ->
        val spansZero = range.start < 0f && range.endInclusive > 0f
        val anchor = if (spansZero) 0f else range.start
        val crossed = (latestValue - anchor) * (v - anchor) <= 0f && latestValue != v
        if (crossed) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onChange(v)
    })
    val v = value.coerceIn(range.start, range.endInclusive)

    Canvas(
        modifier
            .fillMaxWidth()
            .height(38.dp)
            .semantics {
                if (label != null) contentDescription = label
                if (stateText != null) stateDescription = stateText
                progressBarRangeInfo = ProgressBarRangeInfo(v, range)
                if (!enabled) disabled()
                setProgress { target -> latest(target.coerceIn(range.start, range.endInclusive)); true }
            }
            .pointerInput(enabled, range) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { latest(sliderValueAt(it.x, size.width, range)) },
                ) { change, _ ->
                    change.consume()
                    latest(sliderValueAt(change.position.x, size.width, range))
                }
            }
            .pointerInput(enabled, range) {
                if (!enabled) return@pointerInput
                detectTapGestures { latest(sliderValueAt(it.x, size.width, range)) }
            }
    ) {
        val cy = size.height / 2
        val left = KNOB_PAD; val right = size.width - KNOB_PAD
        fun xOf(f: Float) = left + (f - range.start) / (range.endInclusive - range.start) * (right - left)
        val trackH = 10f
        // sunken track
        drawRoundRect(
            Brush.verticalGradient(listOf(Color.Black, Color(0xFF1A1D26)), cy - trackH / 2, cy + trackH / 2),
            Offset(left - 6f, cy - trackH / 2), Size(right - left + 12f, trackH), CornerRadius(trackH),
        )
        drawRoundRect(
            Color.White.copy(alpha = 0.07f), Offset(left - 6f, cy - trackH / 2), Size(right - left + 12f, trackH),
            CornerRadius(trackH), style = Stroke(1f),
        )
        // fill
        val spansZero = range.start < 0f && range.endInclusive > 0f
        val from = xOf(if (spansZero) 0f else range.start)
        val to = xOf(v)
        val lit = if (enabled) Accent else TextDim
        if (spansZero) drawLine(Color.White.copy(alpha = 0.3f), Offset(from, cy - 12f), Offset(from, cy + 12f), 2f)
        if (kotlin.math.abs(to - from) > 1f) {
            val l = minOf(from, to); val w = kotlin.math.abs(to - from)
            drawRoundRect(lit.copy(alpha = 0.22f), Offset(l, cy - 8f), Size(w, 16f), CornerRadius(8f))
            drawRoundRect(lit, Offset(l, cy - 2.5f), Size(w, 5f), CornerRadius(2.5f))
        }
        // knob
        val c = Offset(to, cy)
        drawCircle(Color.Black.copy(alpha = 0.5f), 19f, c + Offset(2f, 6f))
        drawCircle(
            Brush.radialGradient(
                listOf(Color(0xFFF4F6FA), Color(0xFFB4BAC6), Color(0xFF5E6470)),
                center = c + Offset(-6f, -7f), radius = 30f,
            ),
            18f, c,
        )
        drawCircle(Color.White.copy(alpha = 0.6f), 17f, c, style = Stroke(1.2f))
        drawCircle(lit, 5f, c)
        drawCircle(lit.copy(alpha = 0.3f), 9f, c)
    }
}

/** Toggle with a sunken track and a sliding metal ball that lights the track when on. */
@Composable
fun DepthSwitch(checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true, label: String? = null) {
    val t by animateFloatAsState(if (checked) 1f else 0f, spring(dampingRatio = 0.7f, stiffness = 500f), label = "switch")
    val haptic = LocalHapticFeedback.current
    Canvas(
        Modifier
            .size(width = 54.dp, height = 32.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onChange(it)
            }
            .semantics { if (label != null) contentDescription = label }
    ) {
        val h = size.height; val w = size.width
        val r = h / 2
        drawRoundRect(Brush.verticalGradient(listOf(Color.Black, Color(0xFF1A1D26))), cornerRadius = CornerRadius(r))
        if (t > 0.01f) {
            drawRoundRect(Accent.copy(alpha = 0.55f * t * (if (enabled) 1f else 0.4f)), cornerRadius = CornerRadius(r))
            drawRoundRect(Accent.copy(alpha = 0.3f * t), cornerRadius = CornerRadius(r), style = Stroke(4f))
        }
        drawRoundRect(Color.White.copy(alpha = 0.08f), cornerRadius = CornerRadius(r), style = Stroke(1f))
        val knobR = r - 4f
        val cx = r + (w - 2 * r) * t
        drawSphere(Offset(cx, r), knobR, if (checked) Color(0xFFE8FFFB) else Color(0xFFB4BAC6))
    }
}

/** Big round hardware power button for the master switch. */
@Composable
fun PowerButton(on: Boolean, onToggle: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val breathe by rememberInfiniteTransition(label = "power").animateFloat(
        0.35f, 1f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "glow",
    )
    Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
    if (on) {
        // glow spills past the button on purpose
        Canvas(Modifier.matchParentSize()) {
            val r = size.width * 0.8f
            drawCircle(Brush.radialGradient(listOf(Accent.copy(alpha = 0.3f * breathe), Color.Transparent), radius = r), radius = r)
        }
    }
    Box(
        Modifier
            .size(46.dp)
            .shadow(if (on) 14.dp else 6.dp, CircleShape, ambientColor = if (on) Accent else Color.Black, spotColor = if (on) Accent else Color.Black)
            .then(if (on) Modifier.sunken(23.dp) else Modifier.raised(23.dp, 6.dp))
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onToggle()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.PowerSettingsNew, if (on) "Turn EQ off" else "Turn EQ on", tint = if (on) Accent else TextDim)
    }
    }
}

/** Card heading with its icon set into a small sunken socket. */
@Composable
fun IconTitle(icon: ImageVector, text: String, info: String? = null, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).sunken(17.dp), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Accent, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (info != null) InfoTip(text, info)
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

/** Tiny curve preview for profile lists. */
@Composable
fun Sparkline(profile: EqProfile, modifier: Modifier = Modifier) {
    val pts = remember(profile) { CurveBuilder.displayCurve(profile, 48, withPreamp = false) }
    Canvas(modifier.size(width = 64.dp, height = 30.dp)) {
        val span = ln(CurveBuilder.MAX_FREQ / CurveBuilder.MIN_FREQ)
        fun x(f: Double) = (ln(f / CurveBuilder.MIN_FREQ) / span * size.width).toFloat()
        fun y(db: Double) = (size.height / 2 - db.coerceIn(-12.0, 12.0) / 12.0 * (size.height / 2)).toFloat()
        drawLine(Color.White.copy(alpha = 0.12f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1f)
        val p = Path()
        pts.forEachIndexed { i, (f, db) -> if (i == 0) p.moveTo(x(f), y(db)) else p.lineTo(x(f), y(db)) }
        drawPath(p, Accent.copy(alpha = 0.3f), style = Stroke(6f))
        drawPath(p, Accent, style = Stroke(2.5f))
    }
}


/** Floating 3D navigation bar: the selected tab sits in a lit socket and pops up. */
@Composable
fun DepthNavBar(items: List<Pair<String, ImageVector>>, selected: Int, onSelect: (Int) -> Unit) {
    val haptic = LocalHapticFeedback.current
    Row(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .raised(30.dp, 20.dp)
            .padding(horizontal = 6.dp, vertical = 8.dp),
    ) {
        items.forEachIndexed { i, (label, icon) ->
            val on = i == selected
            val pop by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 380f), label = "pop")
            Column(
                Modifier
                    .weight(1f)
                    .selectable(
                        selected = on, role = Role.Tab,
                        interactionSource = remember { MutableInteractionSource() }, indication = null,
                    ) {
                        if (!on) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(i)
                    }
                    .testTag("nav_$label"),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(width = 56.dp, height = 34.dp)
                        .graphicsLayer {
                            translationY = -4.dp.toPx() * pop
                            scaleX = 1f + 0.08f * pop; scaleY = 1f + 0.08f * pop
                        }
                        .then(if (on) Modifier.sunken(17.dp) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    if (pop > 0.01f) {
                        Canvas(Modifier.matchParentSize()) {
                            drawCircle(
                                Brush.radialGradient(listOf(Accent.copy(alpha = 0.35f * pop), Color.Transparent)),
                                radius = size.width * 0.55f,
                            )
                        }
                    }
                    Icon(icon, null, tint = if (on) Accent else TextDim, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    label, style = MaterialTheme.typography.labelSmall,
                    color = if (on) Accent else TextDim,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}
