package com.contour.eq.ui

import android.graphics.BlurMaskFilter
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Lighting model for the whole UI: one light source above and slightly in front.
 * Raised things are lighter on top, cast a shadow below, and catch a bright rim on
 * their top edge. Sunken things are darker on top (their own lip shades them) and
 * catch light on their bottom edge.
 */

val RaisedTop: Color get() = if (Look.light) Color(0xFFFAFBFC) else Color(0xFF282C38)
val RaisedBottom: Color get() = if (Look.light) Color(0xFFD3D8DF) else Color(0xFF14161C)
val SunkTop: Color get() = if (Look.light) Color(0xFFB9BFC9) else Color(0xFF07080B)
val SunkBottom: Color get() = if (Look.light) Color(0xFFE4E7EC) else Color(0xFF14161D)

/**
 * Where the light is, as the phone tilts: x/y in -1..1 (0,0 = light straight above).
 * Written by the tilt sensor; read only while drawing, so motion lighting costs
 * a redraw, never a recomposition.
 */
object Light {
    val tilt = mutableStateOf(Offset.Zero)
}

/**
 * A slab that sits above the page: soft shadow cast away from the light, a body lit
 * from the light's side, a specular sheen and a bright rim on the lit edge.
 * [press] 0..1 pushes it down into the page.
 */
fun Modifier.raised(radius: Dp = 22.dp, elevation: Dp = 14.dp, press: Float = 0f): Modifier = this.drawWithCache {
    val r = radius.toPx()
    val cr = CornerRadius(r)
    val elev = elevation.toPx() * (1f - 0.75f * press) * Look.shadowStrength.coerceIn(0f, 1.5f)
    val low = Look.lowQuality
    val shadowPaint = Paint().asFrameworkPaint().apply {
        isAntiAlias = true
        val a = (if (Look.light) 70 else 165) * (if (low) 0.6f else 1f)
        color = android.graphics.Color.argb(a.toInt().coerceIn(0, 255), 0, 0, 0)
        // blur is the costly part: skipped on slower phones
        if (elev > 0.5f && !low) maskFilter = BlurMaskFilter(elev * 0.9f, BlurMaskFilter.Blur.NORMAL)
    }
    onDrawBehind {
        val t = Light.tilt.value
        val w = size.width; val h = size.height
        // 1) shadow, falling away from the light
        if (elev > 0.5f) {
            val dx = -t.x * elev * 0.7f
            val dy = elev * 0.5f - t.y * elev * 0.45f
            drawIntoCanvas { c ->
                c.nativeCanvas.drawRoundRect(dx + elev * 0.15f, dy + elev * 0.25f, w + dx - elev * 0.15f, h + dy, r, r, shadowPaint)
            }
        }
        // 2) body: lit side lighter
        val lx = w * (0.5f + t.x * 0.5f)
        drawRoundRect(
            Brush.linearGradient(listOf(RaisedTop, RaisedBottom), start = Offset(lx, 0f), end = Offset(w - lx, h)),
            cornerRadius = cr,
        )
        // 3) specular sheen where the light hits
        drawRoundRect(
            Brush.radialGradient(
                listOf(Color.White.copy(alpha = if (Look.light) 0.55f else 0.075f), Color.Transparent),
                center = Offset(w * (0.5f + t.x * 0.42f), h * (0.08f + t.y * 0.25f).coerceIn(0f, 0.6f)),
                radius = maxOf(w, h) * 0.75f,
            ),
            cornerRadius = cr,
        )
        // 4) rim: bright on the lit edge, dark on the far edge
        drawRoundRect(
            Brush.linearGradient(
                if (Look.light) listOf(Color.White, Color.White.copy(alpha = 0.3f), Color.Black.copy(alpha = 0.22f))
                else listOf(Color.White.copy(alpha = if (Look.highContrast) 0.35f else 0.2f), Color.White.copy(alpha = 0.03f), Color.Black.copy(alpha = 0.55f)),
                start = Offset(w * (0.5f + t.x * 0.6f), 0f), end = Offset(w * (0.5f - t.x * 0.6f), h),
            ),
            cornerRadius = cr, style = Stroke(1.dp.toPx()),
        )
        if (press > 0f) drawRoundRect(Color.Black.copy(alpha = 0.28f * press), cornerRadius = cr)
    }
}

/** A well pressed into the surface: shaded on the light's side by its own lip. */
fun Modifier.sunken(radius: Dp = 16.dp): Modifier = this.drawBehind {
    val t = Light.tilt.value
    val r = radius.toPx()
    val w = size.width; val h = size.height
    val lx = w * (0.5f + t.x * 0.5f)
    drawRoundRect(
        Brush.linearGradient(listOf(SunkTop, SunkBottom), start = Offset(lx, 0f), end = Offset(w - lx, h)),
        cornerRadius = CornerRadius(r),
    )
    drawRoundRect(
        Brush.linearGradient(
            if (Look.light) listOf(Color.Black.copy(alpha = 0.3f), Color.White) else listOf(Color.Black.copy(alpha = 0.75f), Color.White.copy(alpha = 0.1f)),
            start = Offset(lx, 0f), end = Offset(w - lx, h),
        ),
        cornerRadius = CornerRadius(r), style = Stroke(1.dp.toPx()),
    )
}

/** Page background: a soft spotlight from the top. */
val PageBrush: Brush
    get() = Brush.radialGradient(
        if (Look.light) listOf(Color(0xFFFFFFFF), Color(0xFFE3E6EB), Color(0xFFC9CED6))
        else listOf(Color(0xFF1C2030), Color(0xFF0E0F13), Color(0xFF08090C)),
        center = Offset(500f, -200f),
        radius = 2400f,
    )

/** Recessed display glass with inner shadow on the top/left edges. */
fun DrawScope.drawScreen(corner: Float = 28f) {
    val rr = RoundRect(0f, 0f, size.width, size.height, CornerRadius(corner))
    val clip = Path().apply { addRoundRect(rr) }
    drawRoundRect(
        Brush.verticalGradient(listOf(Color(0xFF06070A), Color(0xFF111420), Color(0xFF0B0D13))),
        cornerRadius = CornerRadius(corner),
    )
    clipPath(clip) {
        val s = 26f
        drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent), 0f, s), size = Size(size.width, s))
        drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent), 0f, s), size = Size(s, size.height))
        drawRect(
            Brush.horizontalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.35f)), size.width - s, size.width),
            topLeft = Offset(size.width - s, 0f), size = Size(s, size.height),
        )
    }
    // light catching the bottom lip
    drawRoundRect(
        Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, Color.White.copy(alpha = 0.10f))),
        cornerRadius = CornerRadius(corner), style = Stroke(2f),
    )
}

/** A glowing line: wide faint strokes under a bright core. */
fun DrawScope.drawGlow(path: Path, color: Color, core: Float = 5f) {
    drawPath(path, color.copy(alpha = 0.07f), style = Stroke(core * 6))
    drawPath(path, color.copy(alpha = 0.14f), style = Stroke(core * 3.2f))
    drawPath(path, color.copy(alpha = 0.35f), style = Stroke(core * 1.8f))
    drawPath(path, color, style = Stroke(core))
    drawPath(path, Color.White.copy(alpha = 0.55f), style = Stroke(core * 0.35f))
}

/** A shiny ball, e.g. parametric band handles. */
fun DrawScope.drawSphere(center: Offset, r: Float, color: Color) {
    drawCircle(Color.Black.copy(alpha = 0.45f), r * 1.05f, center + Offset(r * (0.25f - Light.tilt.value.x * 0.3f), r * 0.45f))
    drawCircle(
        Brush.radialGradient(
            listOf(Color.White, color, color.copy(red = color.red * 0.35f, green = color.green * 0.35f, blue = color.blue * 0.35f)),
            center = center + Offset(r * (Light.tilt.value.x * 0.5f - 0.35f), r * (Light.tilt.value.y * 0.4f - 0.4f)), radius = r * 1.6f,
        ),
        r, center,
    )
    drawCircle(Color.White.copy(alpha = 0.8f), r * 0.22f, center + Offset(r * (Light.tilt.value.x * 0.5f - 0.35f), r * (Light.tilt.value.y * 0.4f - 0.4f)))
}

/** Brushed-metal fader cap with a lit accent line, centred at [c]. */
fun DrawScope.drawFaderKnob(c: Offset, w: Float, h: Float, lit: Color) {
    val tl = Offset(c.x - w / 2, c.y - h / 2)
    // cast shadow
    drawRoundRect(Color.Black.copy(alpha = 0.55f), tl + Offset(2f, h * 0.35f), Size(w, h), CornerRadius(h * 0.28f))
    // body
    drawRoundRect(
        Brush.verticalGradient(
            listOf(Color(0xFFF2F4F8), Color(0xFFB9BEC9), Color(0xFF7D8391), Color(0xFF5A606C)),
            tl.y, tl.y + h,
        ),
        tl, Size(w, h), CornerRadius(h * 0.28f),
    )
    // bevel highlight
    drawRoundRect(
        Color.White.copy(alpha = 0.7f), tl + Offset(1.5f, 1.5f), Size(w - 3f, h * 0.4f), CornerRadius(h * 0.25f),
        style = Stroke(1.2f),
    )
    // grip grooves
    for (k in -1..1) {
        val y = c.y + k * h * 0.2f
        drawLine(Color.Black.copy(alpha = 0.35f), Offset(tl.x + w * 0.18f, y), Offset(tl.x + w * 0.82f, y), 1.6f)
        drawLine(Color.White.copy(alpha = 0.35f), Offset(tl.x + w * 0.18f, y + 1.4f), Offset(tl.x + w * 0.82f, y + 1.4f), 1f)
    }
    // indicator
    drawLine(lit.copy(alpha = 0.35f), Offset(tl.x + 3f, c.y), Offset(tl.x + w - 3f, c.y), 6f)
    drawLine(lit, Offset(tl.x + 3f, c.y), Offset(tl.x + w - 3f, c.y), 2.2f)
}

/** One spectrum column drawn as a 3D bar (front, top and side faces). */
fun DrawScope.drawBar3d(x: Float, w: Float, bottom: Float, height: Float, color: Color) {
    if (height < 1f) return
    val d = w * 0.45f
    val top = bottom - height
    // side face
    val side = Path().apply {
        moveTo(x + w, top); lineTo(x + w + d, top - d * 0.6f); lineTo(x + w + d, bottom - d * 0.6f); lineTo(x + w, bottom); close()
    }
    drawPath(side, color.copy(alpha = 0.18f))
    // front face
    drawRect(Brush.verticalGradient(listOf(color.copy(alpha = 0.55f), color.copy(alpha = 0.12f)), top, bottom), Offset(x, top), Size(w, height))
    // top face
    val cap = Path().apply {
        moveTo(x, top); lineTo(x + d, top - d * 0.6f); lineTo(x + w + d, top - d * 0.6f); lineTo(x + w, top); close()
    }
    drawPath(cap, color.copy(alpha = 0.8f))
}


/** Horizontal scroll for chip rows, with soft fades at the edges that still have more to show. */
fun Modifier.chipScroll(): Modifier = composed {
    val state = androidx.compose.foundation.rememberScrollState()
    this.horizontalScrollFaded(state)
}

fun Modifier.horizontalScrollFaded(state: androidx.compose.foundation.ScrollState): Modifier = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val fade = 28.dp.toPx()
        if (state.value > 0) drawRect(
            androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, fade),
            size = androidx.compose.ui.geometry.Size(fade, size.height), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
        if (state.value < state.maxValue) drawRect(
            androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - fade, size.width),
            topLeft = androidx.compose.ui.geometry.Offset(size.width - fade, 0f),
            size = androidx.compose.ui.geometry.Size(fade, size.height), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
    }
    .horizontalScroll(state)
