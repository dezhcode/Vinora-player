package com.example.audio.dj

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

class MixPlannerTest {
    private fun pulse(bpm: Double, start: Long, volume: Double, sampleRate: Int = 8_000): MixProfile {
        val window = BeatWindow(start, sampleRate)
        repeat(sampleRate * 14) { frame ->
            val time = frame.toDouble() / sampleRate
            val beat = (time - 0.17) * bpm / 60
            val phase = (beat % 1) * 60 / bpm
            val kick = if (beat < 0) 0.0 else {
                val amp = if (beat.toInt() % 4 == 0) 1.0 else 0.65
                amp * sin(2 * PI * 88 * phase) * exp(-phase * 23)
            }
            window.sample(volume * (kick + 0.04 * sin(2 * PI * time * 400)))
        }
        return window.profile(180_000)
    }

    @Test fun detectsTempoAndPhaseFromPcm() {
        for (bpm in listOf(74.0, 92.0, 105.0, 120.0, 127.5, 145.0, 172.0)) {
            val p = pulse(bpm, 12_000, 0.7, 22_050)
            assertTrue("Missing grid at $bpm ($p)", p.hasGrid)
            assertEquals(bpm, p.bpm, 0.6)
            assertTrue("Incorrect phase $p", abs(p.anchorMs - 12_170) < 35)
        }
    }

    @Test fun choosesLouderSectionWithAlignedLeadIn() {
        val result = Highlights.select(listOf(pulse(120.0, 0, 0.1), pulse(120.0, 72_000, 0.8)))
        assertTrue(result.cueMs in 63_000..66_000)
        assertEquals(4.0, (result.anchorMs - result.cueMs) / (4 * result.beatMs), 0.01)
        assertTrue(Highlights.windows(7_200_000).sumOf { it.last - it.first + 1 } <= 56_000)
    }

    @Test fun silentOrNonRhythmicPcmDoesNotInventABeat() {
        val window = BeatWindow(0, 8_000)
        repeat(80_000) { window.sample(0.0) }
        assertFalse(window.profile(10_000).hasGrid)
        val noise = BeatWindow(0, 8_000)
        val random = kotlin.random.Random(82)
        repeat(80_000) { noise.sample(random.nextDouble(-0.2, 0.2)) }
        assertFalse(noise.profile(10_000).hasGrid)
    }

    private val base = MixProfile(180_000, 120.0, 0.85, 150, 150, 0.4)
    @Test fun matchesGridAndPreservesNaturalSpeedWhenUnsure() {
        val plan = MixPlanner.transition(base, base.copy(bpm = 125.0), 4_400, 180_000, 150, false)
        assertTrue(plan.matched)
        assertEquals(120.0, plan.rate * 125.0, 0.001)
        assertEquals(0L, (plan.startMs - base.anchorMs) % 2_000)
        assertEquals(8_000L, plan.overlapMs)
        assertEquals(1f, MixPlanner.relaxedRate(plan.rate, 12_000), 0f)
        assertEquals(plan.rate, MixPlanner.relaxedRate(plan.rate, 0), 0f)
        for (p in listOf(base.copy(bpm = 91.0), base.copy(confidence = 0.01), MixProfile(120_000))) {
            val fallback = MixPlanner.transition(base, p, 1_500, 180_000, 0, true)
            assertFalse(fallback.matched)
            assertEquals(1f, fallback.rate, 0f)
            assertTrue(fallback.startMs in 1500..2000)
        }
    }

    @Test fun smallPhaseErrorsAreCorrectedWithoutRunawaySpeedChanges() {
        assertEquals(1f, MixPlanner.correctedRate(1f, 6f), 0f)
        assertTrue(MixPlanner.correctedRate(1f, -45f) < 1f)
        assertTrue(MixPlanner.correctedRate(1f, 45f) > 1f)
        assertEquals(1.07f, MixPlanner.correctedRate(1.068f, 95f), 0f)
        assertEquals(1f, MixPlanner.correctedRate(1f, 300f), 0f)
    }

    @Test fun bassCutIsStereoAndBypassedOutsideMixes() {
        val bass = BassTransfer()
        val samples = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
        repeat(1024) { samples.putShort(12000).putShort(-10000) }
        samples.flip()
        val original = samples.array().copyOf()
        bass.process(samples, 44_100, 2)
        assertArrayEquals(original, samples.array())
        bass.cut = 0.78f
        bass.process(samples, 44_100, 2)
        assertEquals(0, samples.position())
        assertTrue(samples.getShort(4092).toInt() in 2600..2700)
        assertTrue(samples.getShort(4094).toInt() in -2300..-2150)
    }

    @Test fun boundedQuickBlendAndRanking() {
        val plan = MixPlanner.transition(base, base.copy(durationMs = 4_000), 8_210, 10_000, 0, true)
        assertTrue(plan.startMs >= 8_210 && plan.startMs + plan.overlapMs <= 10_000)
        assertTrue(plan.overlapMs in 500..1_600)
        assertTrue(MixPlanner.score(base, base.copy(bpm = 123.0), false) >
            MixPlanner.score(base, base.copy(bpm = 95.0), false))
        val half = MixPlanner.transition(base.copy(bpm = 148.0), base.copy(bpm = 75.0), 0, 90_000, 0, false)
        assertEquals(148.0, half.rate * 150.0, 0.01)
    }
}
