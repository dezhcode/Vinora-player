package com.example.audio.dj

import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Hand the low end from one deck to the other so the two kicks don't fight for headroom.
 * The playback thread owns filter state. Only the requested cut crosses threads.
 */
internal class BassTransfer {
    @Volatile var cut = 0f
    private var smooth = 0f
    private var low = FloatArray(0)
    private var coefficient = 0f
    private var slew = 0f

    fun reset() {
        coefficient = 0f
        low.fill(0f)
        smooth = cut
    }

    fun process(pcm: ByteBuffer, rate: Int, channels: Int) {
        val target = cut.coerceIn(0f, 0.78f)
        if (target == 0f && smooth == 0f) return
        if (low.size != channels || coefficient == 0f) {
            low = FloatArray(channels)
            coefficient = (1 - exp(-2 * Math.PI * 150 / rate)).toFloat()
            slew = 1f / (rate * 0.015f)
        }
        var offset = pcm.position()
        val end = pcm.limit() - channels * 2
        while (offset <= end) {
            smooth += (target - smooth).coerceIn(-slew, slew)
            for (channel in 0 until channels) {
                val sample = pcm.getShort(offset).toFloat()
                low[channel] += (sample - low[channel]) * coefficient
                val output = (sample - low[channel] * smooth).roundToInt().coerceIn(-32768, 32767)
                pcm.putShort(offset, output.toShort())
                offset += 2
            }
        }
    }
}
