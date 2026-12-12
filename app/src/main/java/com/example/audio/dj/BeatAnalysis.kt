package com.example.audio.dj

import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** Times are on the original media clock, even when the deck is time-stretched. */
internal data class MixProfile(
    val durationMs: Long,
    val bpm: Double = 0.0,
    val confidence: Double = 0.0,
    val anchorMs: Long = 0,
    val cueMs: Long = 0,
    val energy: Double = 0.0,
) {
    val hasGrid get() = bpm in 66.0..184.0 && confidence >= 0.30
    val beatMs get() = 60_000.0 / bpm
}

/**
 * Streaming analysis. Only a pair of envelopes at 100 Hz survive decoding.
 * The sample clock (rather than a fixed number of frames) also works at 22.05 kHz.
 */
internal class BeatWindow(private val startMs: Long, private val sampleRate: Int) {
    private val levels = DoubleArray(3600)
    private val flux = DoubleArray(levels.size)
    private var bins = 0
    private var frames = 0
    private var clock = 0
    private var power = 0.0
    private var lowPower = 0.0
    private var highPower = 0.0
    private var low = 0.0
    private var prev = 0.0
    private val lowPass = 1.0 - kotlin.math.exp(-2.0 * Math.PI * 160 / sampleRate)
    private var slowBass = 0.0
    private var slowHigh = 0.0
    private var slowLevel = 0.0

    fun sample(value: Double) {
        if (bins == levels.size) return
        low += lowPass * (value - low)
        lowPower += low * low
        highPower += (value - prev) * (value - prev)
        prev = value
        power += value * value
        frames++
        clock += 100
        if (clock < sampleRate) return
        clock -= sampleRate
        val level = sqrt(power / frames)
        val bass = sqrt(lowPower / frames)
        val high = sqrt(highPower / frames)
        levels[bins] = level
        // Positive, compressed changes emphasize attacks rather than sustained notes.
        flux[bins] = rise(bass, slowBass) + 0.55 * rise(high, slowHigh) + 0.65 * rise(level, slowLevel)
        slowLevel += (level - slowLevel) * 0.36
        slowBass += (bass - slowBass) * 0.36
        slowHigh += (high - slowHigh) * 0.36
        bins++
        frames = 0
        power = 0.0
        lowPower = 0.0
        highPower = 0.0
    }

    private fun rise(value: Double, base: Double) = max(0.0, ln((0.008 + value) / (0.008 + base)))

    fun profile(durationMs: Long): MixProfile {
        if (bins < 100) return MixProfile(durationMs)
        var average = 0.0
        var meanFlux = 0.0
        for (i in 0 until bins) {
            average += levels[i]
            meanFlux += flux[i]
        }
        average /= bins
        meanFlux /= bins
        if (average < 0.001) return MixProfile(durationMs)
        val energy = ln(1 + average * 40) / ln(41.0)
        val firstMusic = (0 until bins).firstOrNull { levels[it] > average * 0.42 } ?: 0
        val begin = startMs + firstMusic * 10L
        val fallback = MixProfile(durationMs, cueMs = begin, energy = energy)
        if (bins < 450 || meanFlux < 0.0001) return fallback

        val impulses = DoubleArray(bins) { i ->
            if (i < 4) 0.0 else (flux[i] - meanFlux * 1.35).coerceIn(0.0, 2.5)
        }
        // A little smoothing makes the lag peak resolvable between successive 10 ms bins.
        val envelope = DoubleArray(bins) { i ->
            (impulses[maxOf(i - 1, 0)] + 2 * impulses[i] + impulses[minOf(i + 1, bins - 1)]) * 0.25
        }
        val mean = envelope.average()
        for (i in envelope.indices) envelope[i] -= mean
        val corr = DoubleArray(minOf(370, bins / 2)) { lag ->
            var dot = 0.0
            var left = 0.0
            var right = 0.0
            for (i in lag until bins) {
                val a = envelope[i]
                val b = envelope[i - lag]
                dot += a * b
                left += a * a
                right += b * b
            }
            dot / sqrt(left * right + 1e-12)
        }
        // Refine the period using longer lags. This avoids a whole beat of drift over a minute.
        fun strength(period: Double): Double {
            var sum = 0.0
            var total = 0.0
            for (multiple in 1..4) {
                val lag = period * multiple
                val i = lag.toInt()
                if (i + 1 >= corr.size) break
                val weight = 1.0 / multiple
                sum += (corr[i] + (corr[i + 1] - corr[i]) * (lag - i)) * weight
                total += weight
            }
            return sum / total
        }
        var period = 50.0
        var best = 0.0
        for (step in 660..1800) {
            val lag = step / 20.0
            val score = strength(lag)
            if (score > best) {
                period = lag
                best = score
            }
        }
        if (best < 0.16) return fallback
        // A strong downbeat every two beats can win by a small margin. Prefer the
        // faster pulse only if the intermediate beats really recur in the signal.
        if (period >= 66.0 && strength(period / 2) >= best * 0.84) {
            period /= 2
            best = strength(period)
        }
        // Fit sub-bin peak locations at successive harmonics.
        var weightedPeriod = 0.0
        var weights = 0.0
        for (m in 1..4) {
            val i = (period * m).roundToInt()
            if (i + 2 >= corr.size) break
            val peak = (i - 1..i + 1).maxBy { corr[it] }
            val curvature = 2 * corr[peak] - corr[peak - 1] - corr[peak + 1]
            if (curvature <= 0 || corr[peak] < 0.1) continue
            val shift = ((corr[peak + 1] - corr[peak - 1]) / (2 * curvature)).coerceIn(-0.5, 0.5)
            val weight = corr[peak] * m
            weightedPeriod += (peak + shift) / m * weight
            weights += weight
        }
        if (weights > 0) period = weightedPeriod / weights

        // Vote for beat phase and the strongest of the four recurring bar accents.
        var phase = 0
        var bestPulse = 0.0
        for (offset in 0 until ceil(period).toInt()) {
            var pulse = 0.0
            var t = offset.toDouble()
            while (t < bins - 1) {
                pulse += max(0.0, envelope[t.roundToInt()])
                t += period
            }
            if (pulse > bestPulse) {
                bestPulse = pulse
                phase = offset
            }
        }
        val accents = DoubleArray(4)
        val counts = IntArray(4)
        var beat = 0
        var hits = 0
        var t = phase.toDouble()
        while (t < bins - 1) {
            val pulse = envelope[t.roundToInt()]
            // Compression makes a soft and a loud transient look alike. Use the actual
            // level just after each attack to tell the bar accent from the other beats.
            var peak = 0.0
            for (i in t.roundToInt()..minOf(t.roundToInt() + 4, bins - 1)) peak = max(peak, levels[i])
            accents[beat % 4] += peak * max(0.0, pulse)
            counts[beat % 4]++
            if (pulse > mean) hits++
            t += period
            beat++
        }
        if (hits < 4) return fallback
        val confidence = (best * 0.8 + 0.35 * hits / beat).coerceIn(0.0, 1.0)
        val bar = accents.indices.maxBy { accents[it] / maxOf(counts[it], 1) }
        val anchor = startMs + ((phase + bar * period) * 10).roundToLong()
        val candidate = MixProfile(durationMs, 6000 / period, confidence, anchor, begin, energy)
        return if (candidate.hasGrid) candidate else fallback
    }
}

internal object Highlights {
    /** Bound decode work even for a multi-hour set. No full songs are held in memory. */
    fun windows(durationMs: Long): List<LongRange> {
        if (durationMs <= 34_000) return listOf(0L until durationMs)
        val width = 14_000L
        val room = durationMs - width
        return listOf(0.05, 0.35, 0.61, 0.84).map { fraction ->
            val start = (room * fraction).toLong()
            start until start + width
        }
    }

    fun select(parts: List<MixProfile>): MixProfile {
        val peak = parts.maxBy {
            it.energy * (1.0 + it.confidence * 0.30)
        }
        if (peak.energy == 0.0) return peak
        // Allow the incoming deck a few bars to build to the chosen highlight.
        val target = if (peak.durationMs < 35_000) peak.cueMs else {
            (peak.cueMs - 8_000).coerceIn(0, (peak.durationMs - 24_000).coerceAtLeast(0))
        }
        val cue = if (peak.hasGrid) {
            val bar = peak.beatMs * 4
            val bars = ((target - peak.anchorMs) / bar).roundToInt()
            val aligned = peak.anchorMs + bars * bar
            (if (aligned < -15) aligned + bar else aligned).roundToLong().coerceAtLeast(0)
        } else target
        return peak.copy(cueMs = cue.coerceAtMost((peak.durationMs - 3_000).coerceAtLeast(0)))
    }
}
