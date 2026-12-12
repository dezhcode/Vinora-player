package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Two inks sampled from the sleeve. Each can be toned independently for light and dark surfaces. */
@Immutable
internal data class RecordColors(val body: Color, val highlight: Color) {
    companion object {
        fun fallback(seed: String): RecordColors {
            val hue = ((seed.hashCode().ushr(1) % 360) + 180) % 360
            return RecordColors(Color.hsl(hue.toFloat(), .54f, .48f), Color.hsl((hue + 48f) % 360f, .66f, .57f))
        }
    }
}

/** Count hue families rather than averaging the whole image, which turns complementary colors gray. */
internal fun sampleRecordColors(pixels: IntArray): RecordColors {
    val weights = FloatArray(24)
    val hues = FloatArray(24)
    val chromas = FloatArray(24)
    var count = 0
    var brightness = 0f
    for (pixel in pixels) {
        if (pixel ushr 24 < 128) continue
        val r = (pixel shr 16 and 255) / 255f
        val g = (pixel shr 8 and 255) / 255f
        val b = (pixel and 255) / 255f
        val hi = max(r, max(g, b))
        val lo = min(r, min(g, b))
        val chroma = hi - lo
        val lightness = (hi + lo) * .5f
        brightness += lightness
        count++
        if (chroma < .065f) continue
        val hue = (when (hi) {
            r -> (g - b) / chroma
            g -> (b - r) / chroma + 2f
            else -> (r - g) / chroma + 4f
        } * 60f + 360f) % 360f
        val bin = (hue / 15f).toInt()
        val weight = chroma * chroma * (.45f + min(lightness, 1f - lightness))
        weights[bin] += weight
        hues[bin] += weight * hue
        chromas[bin] += weight * chroma
    }
    val main = weights.indices.maxBy { weights[it] }
    if (weights[main] <= count * .001f) {
        val tone = brightness / count.coerceAtLeast(1)
        return RecordColors(Color.hsl(218f, .09f, .30f + .25f * tone), Color.hsl(211f, .14f, .63f))
    }
    val other = weights.indices.filter {
        val distance = abs(main - it)
        min(distance, weights.size - distance) >= 3 && weights[it] > .09f * weights[main]
    }.maxByOrNull { weights[it] } ?: main

    fun ink(bin: Int, lightness: Float): Color {
        val saturation = (.22f + chromas[bin] / weights[bin] * .78f).coerceAtMost(.90f)
        return Color.hsl((hues[bin] / weights[bin]).coerceIn(0f, 360f), saturation, lightness)
    }
    return RecordColors(ink(main, .45f), ink(other, .56f))
}

/** Scope these tints to the player. Preserve the app's contrast polarity, including the system bars. */
internal fun PlinthPalette.forRecord(inks: RecordColors): PlinthPalette {
    val body = inks.body
    val light = inks.highlight
    val paper = if (isDark) Color(0xFF070A10) else Color(0xFFFFFEFB)
    val ink = if (isDark) Color.White else Color(0xFF090B10)
    fun surface(color: Color, amount: Float) = lerp(paper, color, amount)
    fun text(color: Color, amount: Float) = lerp(ink, color, amount)
    return copy(
        canvasTop = surface(body, .24f),
        canvasBottom = surface(light, .24f),
        capsuleBg = surface(body, .08f),
        plinthTop = surface(body, if (isDark) .39f else .30f),
        plinthBottom = lerp(Color(0xFF090B12), body, if (isDark) .23f else .76f),
        plinthEdgeLight = lerp(Color.White, light, if (isDark) .56f else .17f),
        plinthEdgeShadow = lerp(Color(0xFF0C1016), body, if (isDark) .16f else .46f),
        buttonTop = surface(body, if (isDark) .32f else .09f).copy(alpha = .90f),
        buttonBottom = surface(body, if (isDark) .12f else .28f).copy(alpha = .84f),
        buttonPressedTop = surface(body, .36f),
        buttonPressedBottom = surface(body, .24f),
        shadowDark = lerp(Color.Black, body, .16f),
        shadowLight = surface(light, .30f),
        hairline = surface(body, .56f),
        inkPrimary = text(body, .065f),
        inkSecondary = text(body, .26f),
        inkMuted = text(body, .42f),
        visualizerBar = text(body, .59f),
        visualizerActive = text(body, .85f),
        accent = body,
        warmBrass = light,
        favoriteRed = text(light, .88f),
    )
}
