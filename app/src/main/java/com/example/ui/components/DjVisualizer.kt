package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.audio.SpectrumSnapshot
import com.example.data.Track
import com.example.ui.theme.LocalPlinthColors
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val inkPairs = listOf(
    Color(0xFF5156F7) to Color(0xFF02C8BC),
    Color(0xFF933EE4) to Color(0xFFFF7657),
    Color(0xFF006AC4) to Color(0xFF00C089),
    Color(0xFF604BDF) to Color(0xFFFF528B),
)

private fun inks(track: Track?) = inkPairs[(track?.id?.hashCode() ?: 0) and 3]

/** A set of closed ribbon contours. Draw phase only reads the clock and the PCM spectrum. */
@Composable
internal fun DjVisualizer(
    track: Track?,
    incoming: Track?,
    playing: Boolean,
    reducedMotion: Boolean,
    lowPower: Boolean,
    spectrum: StateFlow<SpectrumSnapshot>,
    blend: StateFlow<Float>,
    modifier: Modifier = Modifier,
) {
    val dark = LocalPlinthColors.current.isDark
    var phase by remember { mutableFloatStateOf(0f) }
    val bands = spectrum.collectAsStateWithLifecycle()
    val fade = blend.collectAsStateWithLifecycle()
    val moving = playing && !reducedMotion
    LaunchedEffect(moving, lowPower) {
        if (!moving) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val delta = now - last
                if (delta >= (if (lowPower) 44_000_000L else 15_000_000L)) {
                    phase = (phase + delta.coerceAtMost(100_000_000L) * 0.00000000035f) % (2 * PI.toFloat())
                    last = now
                }
            }
        }
    }

    val count = if (lowPower) 84 else 144
    val lines = if (lowPower) 12 else 25
    val path = remember { Path() }
    val x = remember(count) { FloatArray(count) { cos(it * 2 * PI / count).toFloat() } }
    val y = remember(count) { FloatArray(count) { sin(it * 2 * PI / count).toFloat() } }
    val crest = remember(count) { FloatArray(count) }
    val twist = remember(count) { FloatArray(count) }
    val from = inks(track)
    val to = inks(incoming ?: track)
    val grooves = remember {
        Brush.sweepGradient(listOf(Color(0xFF11111E), Color(0xFF565768), Color(0xFF11111A),
            Color(0xFF27293C), Color(0xFF060713), Color(0xFF575964), Color(0xFF11111E)))
    }

    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val t = if (incoming == null) 0f else fade.value
            val a = lerp(from.first, to.first, t)
            val b = lerp(from.second, to.second, t)
            val p = phase
            val signal = if (moving) bands.value else null
            val bass = signal?.bass ?: 0f
            val high = signal?.treble ?: 0f
            val radius = size.minDimension * 0.49f
            val halo = Brush.radialGradient(
                listOf(a.copy(alpha = 0.28f), b.copy(alpha = 0.11f), b.copy(alpha = 0f)),
                center, radius,
            )
            drawCircle(halo, radius)
            val ribbon = Brush.sweepGradient(
                listOf(a, lerp(a, b, 0.35f), b, lerp(b, Color.White, 0.35f), a), center,
            )
            // Calculate harmonics once per angular sample, reusing them for every strand.
            for (i in x.indices) {
                val theta = i * 2 * PI / count
                val level = signal?.bars?.getOrNull(i * 13 / count) ?: 0f
                crest[i] = (sin(3 * theta + 2 * p) * 0.082 + sin(5 * theta - 3 * p) * 0.039 +
                    sin(7 * theta + p) * 0.016 + level * 0.085).toFloat()
                twist[i] = (cos(2 * theta - p) * 0.105 + sin(4 * theta + p) * 0.06 +
                    high * sin(13 * theta + 5 * p) * 0.038).toFloat()
            }
            rotate(p * 57.296f) {
                for (line in 0..lines) {
                    val f = line.toFloat() / lines
                    val curve = sin(f * PI).toFloat()
                    path.rewind()
                    for (i in x.indices) {
                        val dist = radius * (0.57f + f * 0.208f + crest[i] * (0.6f + f * 0.4f) +
                            twist[i] * curve + bass * 0.042f)
                        val px = center.x + x[i] * dist
                        val py = center.y + y[i] * dist
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    path.close()
                    val edge = line == 0 || line == lines
                    drawPath(path, ribbon, alpha = if (edge) 0.94f else 0.38f + curve * 0.36f,
                        style = Stroke((if (edge) 1.35.dp else 0.85.dp).toPx()))
                }
            }
            // Precision ticks, prismatic rim and a stationary spindle frame the record.
            val tick = if (dark) Color.White else Color(0xFF15172E)
            for (i in x.indices step 2) {
                val unit = Offset(x[i], y[i]) * radius
                val major = i % 12 == 0
                drawLine(tick.copy(alpha = if (major) 0.30f else 0.13f), center + unit * 0.966f,
                    center + unit * (if (major) 0.994f else 0.979f), 1.dp.toPx(), StrokeCap.Round)
            }
            rotate(-p * 114.592f) {
                drawCircle(a, 2.8.dp.toPx(), center + Offset(radius * 0.98f, 0f))
                drawCircle(b, 2.dp.toPx(), center - Offset(radius * 0.98f, 0f))
                drawCircle(Color(0xFF11111E), radius * 0.51f)
                drawCircle(grooves, radius * 0.51f)
                repeat(12) { index ->
                    drawCircle(Color.White.copy(alpha = if (index % 3 == 0) 0.19f else 0.07f),
                        radius * (0.36f + index * 0.012f), style = Stroke(0.55.dp.toPx()))
                }
            }
            drawCircle(ribbon, radius * 0.513f, style = Stroke(1.5.dp.toPx()))
            drawCircle(ribbon, radius * 0.359f)
            drawCircle(Color(0xFF141423), radius * 0.346f)
            // Also serves as a cover for files whose MediaStore artwork URI cannot resolve.
            val bars = listOf(0.11f, 0.22f, 0.34f, 0.16f, 0.27f, 0.12f)
            bars.forEachIndexed { i, h ->
                val axis = center.x + (i - 2.5f) * radius * 0.067f
                drawLine(lerp(a, b, i / 5f), Offset(axis, center.y - radius * h / 2),
                    Offset(axis, center.y + radius * h / 2), radius * 0.035f, StrokeCap.Round)
            }
        }
        val context = LocalContext.current
        for (item in listOfNotNull(track, incoming)) {
            val artwork = item.artworkUri ?: continue
            val request = remember(artwork, context) {
                ImageRequest.Builder(context).data(artwork).size(420).crossfade(false).build()
            }
            AsyncImage(
                model = request, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth(0.338f).aspectRatio(1f)
                    .graphicsLayer {
                        val weight = if (incoming != null) fade.value else 0f
                        alpha = if (item === incoming) weight else 1f - weight
                    }.clip(CircleShape),
            )
        }
    }
}
