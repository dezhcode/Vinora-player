package com.example.ui.components

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import com.example.ui.theme.PlinthPalette
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot

/** The composited vinyl, hardware and pointer input share these normalized coordinates. */
internal object TurntableGeometrySpec {
    const val PLATTER_CX = 0.5000f
    const val PLATTER_CY = 0.4942f
    const val VINYL_RADIUS_RATIO = 0.3375f
    const val VINYL_ASSET_BOX_RATIO = VINYL_RADIUS_RATIO * 2f * 512f / 496f
    const val LABEL_TO_DECK_RATIO = 0.228f
    const val PIVOT_CX = 0.827f
    const val PIVOT_CY = 0.192f
    const val EFFECTIVE_LENGTH_RATIO = 0.390f
    // The vector arm is drawn directly on the pivot-to-stylus axis.
    const val STYLUS_OFFSET_COMPENSATION_DEG = 0f
    const val LEFT_KNOB_CX = 0.169f
    const val LEFT_KNOB_CY = 0.820f
    const val LEFT_KNOB_R = 0.054f
    const val RIGHT_KNOB_CX = 0.831f
    const val RIGHT_KNOB_CY = 0.820f
    const val RIGHT_KNOB_R = 0.054f

    fun computeGrooveAngleDeg(progressFraction: Float): Float {
        val p = progressFraction.coerceIn(0f, 1f)
        val dx = PLATTER_CX - PIVOT_CX
        val dy = PLATTER_CY - PIVOT_CY
        val dist = hypot(dx, dy)
        val thetaCenterRad = atan2(-dx.toDouble(), dy.toDouble())
        val outerR = VINYL_RADIUS_RATIO * 0.75f
        val innerR = VINYL_RADIUS_RATIO * 0.41f
        val grooveR = outerR - (outerR - innerR) * p
        val cosAlpha = ((dist * dist + EFFECTIVE_LENGTH_RATIO * EFFECTIVE_LENGTH_RATIO - grooveR * grooveR) /
            (2.0 * dist * EFFECTIVE_LENGTH_RATIO)).coerceIn(-1.0, 1.0)
        val desiredStylusRayDeg = ((thetaCenterRad - acos(cosAlpha)) * 180.0 / PI).toFloat()
        return desiredStylusRayDeg + STYLUS_OFFSET_COMPENSATION_DEG
    }
}

private val gunmetal = Color(0xFF181B22)
private val silver = Color(0xFFDCE3E9)
private val pivot = Offset(TurntableGeometrySpec.PIVOT_CX, TurntableGeometrySpec.PIVOT_CY) * 1000f
private const val tipY = 1000f * TurntableGeometrySpec.EFFECTIVE_LENGTH_RATIO

private fun chrome(left: Float, right: Float, tint: Color) = Brush.horizontalGradient(
    0f to gunmetal, .07f to silver, .16f to Color(0xFF646B75),
    .31f to Color.White, .43f to silver, .67f to Color(0xFF545961),
    .82f to lerp(silver, tint, .31f), 1f to gunmetal,
    startX = left, endX = right,
)

private fun armTube() = Path().apply {
    moveTo(0f, 28f)
    lineTo(0f, 212f)
    cubicTo(0f, 255f, 43f, 282f, 25f, 322f)
    lineTo(18f, 341f)
}

/** Soft contact under the curved tube, cartridge, dial and counterweight; lifted separately for cueing. */
internal fun DrawScope.drawArmShadow() = onDeck {
    translate(pivot.x, pivot.y) {
        val path = armTube()
        repeat(5) { index ->
            val feather = index * 5f
            val shade = Color.Black.copy(alpha = .18f - index * .03f)
            drawPath(path, shade, style = Stroke(24f + feather, cap = StrokeCap.Round))
            drawLine(shade, Offset(0f, -86f), Offset.Zero, 42f + feather, StrokeCap.Round)
            drawCircle(shade, 53f + feather * .5f, Offset.Zero)
            drawLine(shade, Offset(17f, 346f), Offset(2f, tipY - 5f), 49f + feather, StrokeCap.Round)
        }
    }
}

internal fun DrawScope.drawPolishedArm(palette: PlinthPalette) = onDeck {
    val accent = palette.warmBrass
    val metal = turnedMetal(Offset.Zero, accent)
    translate(pivot.x, pivot.y) {
        // The long tube has offset highlights following its bend, like a curved mirror.
        val tube = armTube()
        fun tubeStroke(x: Float, width: Float, color: Color) {
            translate(x, 0f) { drawPath(tube, color, style = Stroke(width, cap = StrokeCap.Round)) }
        }
        tubeStroke(0f, 26f, gunmetal)
        tubeStroke(0f, 22f, Color(0xFF777F8D))
        tubeStroke(-3f, 13f, silver)
        tubeStroke(-4f, 5.5f, Color.White)
        tubeStroke(5f, 6f, Color(0xFF30333B))
        tubeStroke(9f, 2.3f, lerp(silver, accent, .46f))
        // Counterweight and a graduated balance ring.
        fun barrel(y: Float, width: Float, length: Float) {
            val half = width / 2f
            drawRoundRect(chrome(-half, half, accent), Offset(-half, y), Size(width, length), CornerRadius(4f))
            drawLine(Color.White.copy(alpha = .8f), Offset(-half + 3f, y), Offset(half - 3f, y), 1.8f)
            drawLine(Color.Black.copy(alpha = .7f), Offset(-half + 3f, y + length), Offset(half - 3f, y + length), 2.4f)
        }
        barrel(-123f, 28f, 206f)
        barrel(-108f, 71f, 46f)
        repeat(4) { i ->
            val y = -101f + i * 4f
            drawLine(gunmetal.copy(alpha = .62f), Offset(-34f, y), Offset(34f, y), 1.6f)
        }
        barrel(-68f, 57f, 10f)
        barrel(54f, 33f, 20f)
        drawLine(accent, Offset(-14f, 68f), Offset(14f, 68f), 4f)
        // Gimbal bearing, locking screw, and the jewel in the center.
        drawLine(gunmetal, Offset.Zero, Offset(76f, 0f), 16f)
        drawLine(silver, Offset.Zero, Offset(76f, 0f), 8f)
        rotate(90f, Offset.Zero) { barrel(-83f, 24f, 13f) }
        drawCircle(metal, 54f, Offset.Zero)
        drawCircle(gunmetal, 48f, Offset.Zero)
        drawCircle(metal, 40f, Offset.Zero)
        drawCircle(Color(0xFF232732), 34f, Offset.Zero)
        drawCircle(metal, 22f, Offset.Zero)
        drawCircle(accent, 14f, Offset.Zero)
        drawCircle(Color(0xFF1B1D23), 9f, Offset.Zero)
        drawLine(silver, Offset(-6f, 0f), Offset(6f, 0f), 2.7f)
        // Headshell and finger lift are offset from the tube. The stylus itself stays exactly at tipY.
        translate(0f, tipY) {
            rotate(20f, Offset.Zero) {
                barrel(-77f, 35f, 23f)
                drawRoundRect(gunmetal, Offset(-22f, -25f), Size(44f, 36f), CornerRadius(4f))
                drawRoundRect(accent, Offset(-19f, -9f), Size(38f, 20f), CornerRadius(4f))
                val fingerLift = Path().apply {
                    moveTo(9f, -38f)
                    cubicTo(43f, -41f, 43f, -25f, 71f, -31f)
                }
                drawPath(fingerLift, gunmetal, style = Stroke(12f, cap = StrokeCap.Round))
                drawPath(fingerLift, silver, style = Stroke(6f, cap = StrokeCap.Round))
                val shell = Path().apply {
                    moveTo(-14f, -60f)
                    lineTo(14f, -60f)
                    lineTo(27f, -32f)
                    lineTo(27f, 2f)
                    lineTo(-27f, 2f)
                    lineTo(-27f, -32f)
                    close()
                }
                drawPath(shell, Brush.horizontalGradient(listOf(Color(0xFF696E78), gunmetal, Color.Black), -27f, 27f))
                drawPath(shell, silver, style = Stroke(2.5f))
                repeat(3) { i ->
                    val y = -45f + i * 9f
                    drawLine(Color.Black, Offset(-9f, y), Offset(9f, y), 5f, StrokeCap.Round)
                }
                for (x in listOf(-15f, 15f)) {
                    val pos = Offset(x, -11f)
                    drawCircle(turnedMetal(pos, accent), 6f, pos)
                    drawLine(gunmetal, pos - Offset(2.6f, 2.6f), pos + Offset(2.6f, 2.6f), 2.2f)
                }
            }
        }
    }
}
