package com.example.audio.dj

import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.audio.CrossfadeAudioEngine
import com.example.audio.CrossfadeSessionPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class AutoDjPlaybackTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    // One mono WAV for each deck. No storage or microphone permission is required.
    private fun clickTrack(bpm: Int): Uri {
        val file = File(context.cacheDir, "test-$bpm.wav")
        val rate = 22050
        val frames = rate * 14
        val wav = ByteBuffer.allocate(44 + 2 * frames).order(ByteOrder.LITTLE_ENDIAN)
        wav.put("RIFF".toByteArray()).putInt(36 + 2 * frames).put("WAVEfmt ".toByteArray())
        wav.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(2 * rate).putShort(2).putShort(16)
        wav.put("data".toByteArray()).putInt(frames * 2)
        repeat(frames) { i ->
            val time = i.toDouble() / rate
            val beat = time * bpm / 60
            val phase = (beat % 1) * 60 / bpm
            val scale = if (beat.toInt() % 4 == 0) 8500 else 5200
            wav.putShort((scale * sin(2 * PI * 88 * phase) * exp(-phase * 23)).toInt().toShort())
        }
        file.writeBytes(wav.array())
        return Uri.fromFile(file)
    }

    private suspend fun until(condition: () -> Boolean) {
        withTimeout(20_000L) { while (!condition()) delay(30) }
    }

    @Test fun realDecksMatchTempoPauseBothAndAdvanceWithoutTheActivity() = runBlocking {
        val items = listOf(120, 125).map { bpm ->
            val uri = clickTrack(bpm)
            val result = LocalAudioAnalyzer(context).analyze(uri, 14_000)
            assertTrue("No pulse found in $uri: $result", result.hasGrid)
            assertEquals(bpm.toDouble(), result.bpm, 0.6)
            MediaItem.Builder().setMediaId(bpm.toString()).setUri(uri).build()
        }
        withContext(Dispatchers.Main) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            val engine = CrossfadeAudioEngine(context, scope, AudioAttributes.DEFAULT)
            val player = CrossfadeSessionPlayer(engine)
            try {
                engine.setCrossfadeEnabled(false)
                player.setMediaItems(items.toMutableList(), 0, 0L)
                player.prepare()
                assertTrue(engine.startDj())
                player.play()
                until { engine.standbyDeck.playbackState == Player.STATE_READY && player.isPlaying }
                player.seekToNextMediaItem()
                until { DjBus.blend.value in 0.12f..0.75f }
                assertTrue(engine.activeDeck.isPlaying && engine.standbyDeck.isPlaying)
                assertTrue(engine.activeDeck.volume > 0 && engine.standbyDeck.volume > 0)
                assertEquals(0.96f, engine.standbyDeck.playbackParameters.speed, 0.02f)
                assertEquals(1f, engine.standbyDeck.playbackParameters.pitch, 0f)
                player.pause()
                val held = DjBus.blend.value
                delay(550)
                assertFalse(engine.activeDeck.isPlaying || engine.standbyDeck.isPlaying)
                assertEquals(held, DjBus.blend.value, 0.02f)
                player.play()
                until { player.currentMediaItem?.mediaId == "125" && !engine.isCrossfading }
                assertTrue(player.currentPosition > 500)
                // No button press for the return transition.
                until { engine.isCrossfading }
                until { player.currentMediaItem?.mediaId == "120" && !engine.isCrossfading }
                engine.stopDj()
                assertFalse(player.isPlaying || engine.inDjMode || engine.standbyDeck.isPlaying)
                assertEquals(1f, player.playbackParameters.speed, 0f)
                assertFalse(engine.crossfadeEnabled)
            } finally {
                engine.release()
                scope.cancel()
            }
        }
    }
}
