package com.example.ui.components

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import com.example.ui.theme.PlinthPalette
import kotlin.math.cos
import kotlin.math.sin

// Normalized coordinates keep machining, the moving parts and the touch targets registered at every dpi.
internal inline fun DrawScope.onDeck(crossinline render: DrawScope.() -> Unit) {
    val unit = size.minDimension / 1000f
    scale(unit, unit, Offset.Zero) { render() }
}

private val steel = Color(0xFFBAC5D0)
private val graphite = Color(0xFF131720)
private val white = Color.White
private val black = Color.Black

/** Anisotropic highlight on the circular lathed surfaces. */
internal fun turnedMetal(center: Offset, reflection: Color): Brush {
    val glint = lerp(steel, reflection, .35f)
    return Brush.sweepGradient(
        0f to steel, .06f to white, .15f to glint, .24f to Color(0xFF58616F),
        .31f to Color(0xFFDFE6ED), .38f to white, .45f to glint, .52f to Color(0xFF525865),
        .61f to steel, .65f to white, .73f to glint, .84f to Color(0xFF626774),
        .94f to white, 1f to steel, center = center + Offset(0f, .37f),
    )
}

internal fun DrawScope.drawRecordBase(p: PlinthPalette, detailed: Boolean) = onDeck {
    val face = Offset(57f, 52f)
    val bounds = Size(886f, 882f)
    val corner = CornerRadius(72f)
    val axis = Offset(TurntableGeometrySpec.PLATTER_CX, TurntableGeometrySpec.PLATTER_CY) * 1000f
    val accent = p.accent
    val highlight = p.warmBrass
    val alloy = turnedMetal(axis, highlight)
    // Feathered contact shadow. Layered contours also work on devices without GPU mask filters.
    val steps = if (detailed) 14 else 4
    repeat(steps) {
        val t = it.toFloat() / steps
        val d = t * t * 46f - 35f
        drawRoundRect(
            black.copy(alpha = (.72f - .59f * t) / steps), Offset(61f - d, 79f - d),
            Size(880f + 2f * d, 872f + 2f * d), CornerRadius(72f + d), style = Stroke(70f),
        )
    }
    drawRoundRect(
        Brush.horizontalGradient(
            0f to graphite, .07f to steel, .13f to p.plinthEdgeShadow,
            .70f to p.plinthBottom, .91f to p.plinthEdgeShadow, .96f to steel, 1f to graphite,
            startX = 57f, endX = 943f,
        ),
        topLeft = Offset(57f, 69f), size = bounds, cornerRadius = corner,
    )
    drawRoundRect(alloy, face, bounds, corner)
    drawRoundRect(
        Brush.linearGradient(
            0f to lerp(p.plinthTop, white, .22f), .31f to p.plinthTop,
            .68f to lerp(p.plinthBottom, p.plinthTop, .38f), 1f to p.plinthBottom,
            start = face, end = Offset(943f, 934f),
        ),
        Offset(62f, 57f), Size(876f, 872f), CornerRadius(67f),
    )
    // A translucent anodized finish with a second reflection from the sleeve.
    drawRoundRect(
        Brush.radialGradient(
            listOf(highlight.copy(alpha = .50f), highlight.copy(alpha = 0f)),
            center = Offset(88f, 846f), radius = 670f,
        ),
        Offset(62f, 57f), Size(876f, 872f), CornerRadius(67f),
    )
    drawRoundRect(
        Brush.linearGradient(
            0f to white.copy(alpha = .33f), .33f to white.copy(alpha = .04f),
            .335f to white.copy(alpha = 0f), 1f to black.copy(alpha = .14f),
            start = Offset(0f, 80f), end = Offset(820f, 1000f),
        ),
        Offset(62f, 57f), Size(876f, 872f), CornerRadius(67f),
    )
    drawRoundRect(white.copy(alpha = .39f), Offset(67f, 62f), Size(866f, 862f), CornerRadius(62f), style = Stroke(1.7f))
    drawRoundRect(black.copy(alpha = .18f), Offset(76f, 71f), Size(848f, 844f), CornerRadius(55f), style = Stroke(1.5f))

    // Inlaid frequency mark and a small, diamond-cut status lamp.
    val engraving = if (p.isDark) white else graphite
    listOf(17f, 31f, 49f, 27f, 39f, 21f).forEachIndexed { i, height ->
        val x = 128f + 13f * i
        val a = Offset(x, 146f - height * .5f)
        val b = Offset(x, 146f + height * .5f)
        drawLine(white.copy(alpha = .45f), a, b + Offset(0f, 2f), 7f, StrokeCap.Round)
        drawLine(engraving.copy(alpha = .78f), a, b, 7f, StrokeCap.Round)
    }
    // Recess, bright platter lip, strobe notches, rubber mat.
    val r = TurntableGeometrySpec.VINYL_RADIUS_RATIO * 1000f
    val shadowCenter = axis + Offset(4f, 9f)
    // Overlapping narrow penumbras avoid gradient banding at the edge of a dark platter.
    repeat(steps) { index ->
        val t = index.toFloat() / steps
        drawCircle(
            black.copy(alpha = (.20f + t) / steps),
            r + 37f - t * 29f, shadowCenter, style = Stroke(34f),
        )
    }
    drawCircle(white.copy(alpha = .62f), r + 31f, axis + Offset(0f, 3f))
    drawCircle(Brush.verticalGradient(listOf(graphite, steel), 100f, 865f), r + 31f, axis)
    drawCircle(graphite, r + 26f, axis)
    drawCircle(alloy, r + 21f, axis)
    drawCircle(black.copy(alpha = .72f), r + 18f, axis)
    if (detailed) {
        repeat(180) { index ->
            val angle = Math.toRadians(2.0 * index)
            val pos = axis + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (r + 13.5f)
            drawCircle(alloy, if (index % 5 == 0) 3.2f else 1.86f, pos)
        }
    }
    drawCircle(alloy, r + 9f, axis)
    drawCircle(accent, r + 6f, axis)
    drawCircle(black, r + 3f, axis)
    // The arm bearing is fixed to the chassis. Only the gimbal above it rotates.
    val pivot = Offset(TurntableGeometrySpec.PIVOT_CX, TurntableGeometrySpec.PIVOT_CY) * 1000f
    drawCircle(black.copy(alpha = .25f), 72f, pivot + Offset(3f, 7f))
    drawCircle(turnedMetal(pivot, highlight), 71f, pivot)
    drawCircle(graphite, 65f, pivot)
    drawCircle(white.copy(alpha = .34f), 61f, pivot, style = Stroke(1.5f))
    // Three polished grooves echo the tonearm counterweight.
    for (i in -1..1) {
        val offset = Offset(0f, i * 8f)
        drawLine(black.copy(alpha = .48f), Offset(451f, 887f) + offset, Offset(549f, 887f) + offset, 3.5f, StrokeCap.Round)
        drawLine(white.copy(alpha = .36f), Offset(451f, 889f) + offset, Offset(549f, 889f) + offset, 1.6f, StrokeCap.Round)
    }
}

internal fun DrawScope.drawRecordDials(
    p: PlinthPalette, volume: Float, playing: Boolean, leftScale: Float, rightScale: Float,
) = onDeck {
    fun dial(center: Offset, scale: Float) {
        val metal = turnedMetal(center, p.warmBrass)
        drawCircle(black.copy(alpha = .24f), 54f, center + Offset(4f, 8f))
        drawCircle(white.copy(alpha = .5f), 54f, center + Offset(0f, 2f))
        drawCircle(graphite, 54f, center)
        drawCircle(metal, 50f * scale, center)
        drawCircle(graphite, 43f * scale, center)
        drawCircle(metal, 41f * scale, center)
        drawCircle(p.plinthEdgeShadow.copy(alpha = .21f), 41f * scale, center)
        drawCircle(white.copy(alpha = .46f), 39f * scale, center, style = Stroke(1.6f))
    }
    val left = Offset(TurntableGeometrySpec.LEFT_KNOB_CX, TurntableGeometrySpec.LEFT_KNOB_CY) * 1000f
    val right = Offset(TurntableGeometrySpec.RIGHT_KNOB_CX, TurntableGeometrySpec.RIGHT_KNOB_CY) * 1000f
    dial(left, leftScale)
    repeat(21) { i ->
        rotate(225f + 13.5f * i, left) {
            drawLine(
                if (i <= volume * 20) white else black.copy(alpha = .44f),
                left - Offset(0f, 61f), left - Offset(0f, if (i % 5 == 0) 72f else 67f),
                if (i % 5 == 0) 3.5f else 2f, StrokeCap.Round,
            )
        }
    }
    rotate(225f + 270f * volume, left) {
        drawLine(graphite, left - Offset(0f, 21f), left - Offset(0f, 36f), 5f, StrokeCap.Round)
    }
    dial(right, rightScale)
    drawArc(graphite, -57f, 294f, false, right - Offset(17f, 17f), Size(34f, 34f), style = Stroke(5.5f, cap = StrokeCap.Round))
    drawLine(graphite, right - Offset(0f, 22f), right, 5.5f, StrokeCap.Round)
    val led = right - Offset(0f, 72f)
    drawCircle(graphite, 8f, led)
    drawCircle(if (playing) lerp(p.warmBrass, white, .6f) else Color(0xFF555963), 5f, led)
}

/** Lighting is fixed in the room while the groove glints and printed sleeve turn underneath. */
internal fun DrawScope.drawDiscFinish(p: PlinthPalette) {
    val c = center
    val r = size.minDimension * TurntableGeometrySpec.VINYL_RADIUS_RATIO / TurntableGeometrySpec.VINYL_ASSET_BOX_RATIO
    val label = size.minDimension * TurntableGeometrySpec.LABEL_TO_DECK_RATIO / (2f * TurntableGeometrySpec.VINYL_ASSET_BOX_RATIO)
    val a = p.accent
    val b = p.warmBrass
    // Some GPU drivers draw the wrap point of a full sweep as a bright radial line.
    // Fade out both ends and leave the transparent sector outside the painted arc.
    val mid = (r + label) / 2f
    drawArc(
        brush = Brush.sweepGradient(
            0f to Color.Transparent, .016f to Color.Transparent, .05f to a.copy(alpha = .14f),
            .084f to b.copy(alpha = .34f), .109f to white.copy(alpha = .23f),
            .15f to b.copy(alpha = .14f), .22f to Color.Transparent, .32f to a.copy(alpha = .19f),
            .46f to Color.Transparent, .552f to a.copy(alpha = .21f),
            .589f to a.copy(alpha = .47f), .61f to white.copy(alpha = .33f),
            .648f to b.copy(alpha = .13f), .72f to Color.Transparent,
            .844f to b.copy(alpha = .21f), .92f to Color.Transparent, 1f to Color.Transparent,
            center = c,
        ),
        startAngle = 4f, sweepAngle = 352f, useCenter = false,
        topLeft = c - Offset(mid, mid), size = Size(mid * 2f, mid * 2f),
        style = Stroke(r - label),
    )
    drawCircle(white.copy(alpha = .32f), r * .987f, c, style = Stroke(r * .003f))
    drawCircle(black, label * 1.045f, c, style = Stroke(label * .08f))
    drawCircle(turnedMetal(c, b), label * 1.015f, c, style = Stroke(label * .034f))
    val pin = r * .035f
    drawCircle(black.copy(alpha = .46f), pin * 1.35f, c + Offset(.14f, .38f) * pin)
    drawCircle(turnedMetal(c, b), pin * 1.13f, c)
    drawCircle(
        Brush.radialGradient(
            listOf(white, steel, graphite), center = c - Offset(.4f, .35f) * pin, radius = pin * 1.38f,
        ), pin, c,
    )
}
