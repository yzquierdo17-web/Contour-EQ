package com.contour.eq.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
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

val RaisedTop = Color(0xFF282C38)
val RaisedBottom = Color(0xFF14161C)
val SunkTop = Color(0xFF07080B)
val SunkBottom = Color(0xFF14161D)

/** A slab that sits above the page. */
fun Modifier.raised(radius: Dp = 22.dp, elevation: Dp = 14.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return this
        .shadow(elevation, shape, ambientColor = Color.Black, spotColor = Color.Black)
        .background(Brush.verticalGradient(listOf(RaisedTop, RaisedBottom)), shape)
        .border(
            1.dp,
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.02f), Color.Black.copy(alpha = 0.5f))),
            shape,
        )
}

/** A well pressed into the surface. */
fun Modifier.sunken(radius: Dp = 16.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return this
        .background(Brush.verticalGradient(listOf(SunkTop, SunkBottom)), shape)
        .border(
            1.dp,
            Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.White.copy(alpha = 0.09f))),
            shape,
        )
}

/** Page background: a soft spotlight from the top. */
val PageBrush = Brush.radialGradient(
    listOf(Color(0xFF1C2030), Color(0xFF0E0F13), Color(0xFF08090C)),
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
    drawCircle(Color.Black.copy(alpha = 0.45f), r * 1.05f, center + Offset(r * 0.25f, r * 0.45f))
    drawCircle(
        Brush.radialGradient(
            listOf(Color.White, color, color.copy(red = color.red * 0.35f, green = color.green * 0.35f, blue = color.blue * 0.35f)),
            center = center + Offset(-r * 0.35f, -r * 0.4f), radius = r * 1.6f,
        ),
        r, center,
    )
    drawCircle(Color.White.copy(alpha = 0.8f), r * 0.22f, center + Offset(-r * 0.35f, -r * 0.4f))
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
