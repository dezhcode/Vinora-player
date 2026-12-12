package com.example.audio.dj

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToLong

internal data class Transition(
    val startMs: Long,
    val overlapMs: Long,
    val rate: Float,
    val matched: Boolean,
)

/** All timing is expressed in outgoing media milliseconds, independent of polling or pauses. */
internal object MixPlanner {
    private fun ratio(from: MixProfile, to: MixProfile, speed: Float): Double {
        val r = from.bpm * speed / to.bpm
        return listOf(r, r / 2, r * 2).minBy { abs(ln(it)) }
    }

    fun score(from: MixProfile, to: MixProfile, sameArtist: Boolean): Double {
        val tempo = if (from.hasGrid && to.hasGrid) {
            val gap = abs(ln(ratio(from, to, 1f)))
            (if (gap < 0.065) 1.0 else 0.62) - gap * 2.5
        } else 0.18
        return tempo + 0.23 * to.confidence - 1.1 * abs(from.energy - to.energy) -
            (if (sameArtist) 0.13 else 0.0) - (if (to.durationMs in 1..11_999) 0.55 else 0.0)
    }

    fun transition(
        from: MixProfile,
        to: MixProfile,
        position: Long,
        duration: Long,
        entry: Long,
        skip: Boolean,
        speed: Float = 1f,
    ): Transition {
        val r = if (from.hasGrid && to.hasGrid) ratio(from, to, speed) else 0.0
        val sync = r in 0.93..1.07
        val rate = if (sync) r.toFloat() else 1f
        val remaining = (duration - position).coerceAtLeast(0)
        val incoming = if (to.durationMs > 0) ((to.durationMs - to.cueMs) / rate).toLong() else 30_000
        val budget = minOf((incoming * 0.40).toLong(), (duration * 0.35).toLong(), remaining - 120)
        val fade = if (sync) {
            val beats = if (skip) listOf(4, 2) else listOf(16, 8, 4, 2)
            beats.map { (from.beatMs * it).roundToLong() }.firstOrNull { it <= budget }
                ?: budget
        } else {
            minOf(budget, if (skip) 1_800L else 4_500L)
        }.coerceAtLeast(1)
        val last = (duration - fade - 140).coerceAtLeast(position)
        // Play a highlight, then mix out on a phrase boundary. Avoid very long intros/outros.
        val length = if (from.hasGrid) (from.beatMs * 112).roundToLong() else 58_000L
        val desired = if (skip) position else (entry + length).coerceIn(position, last)
        val start = if (from.hasGrid) {
            val step = from.beatMs * (if (skip) 1 else 4)
            val next = from.anchorMs + ceil((desired - from.anchorMs) / step) * step
            val prev = from.anchorMs + floor((last - from.anchorMs) / step) * step
            minOf(next, prev).roundToLong().coerceIn(position, last)
        } else desired
        return Transition(start, fade, rate, sync)
    }

    /** Small, bounded phase correction for unequal audio sink start latency. Never seek mid-blend. */
    fun correctedRate(rate: Float, driftMs: Float): Float {
        if (abs(driftMs) < 15f || abs(driftMs) > 160f) return rate
        return (rate + (driftMs / 2_500).coerceIn(-0.014f, 0.014f)).coerceIn(0.93f, 1.07f)
    }

    /** Ease pitch-preserving tempo changes back to the original recording after handover. */
    fun relaxedRate(rate: Float, elapsedMediaMs: Long): Float {
        val t = (elapsedMediaMs / 12_000f).coerceIn(0f, 1f)
        return rate + (1f - rate) * (t * t * (3 - 2 * t))
    }
}
