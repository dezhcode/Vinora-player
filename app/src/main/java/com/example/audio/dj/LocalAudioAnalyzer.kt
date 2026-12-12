package com.example.audio.dj

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import android.system.Os
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Reads a bounded set of local PCM excerpts, never recording audio or contacting a server. */
internal class LocalAudioAnalyzer(private val context: Context) {

    suspend fun analyze(uri: Uri, fallbackMs: Long): MixProfile = withContext(Dispatchers.IO) {
        val fallback = MixProfile(fallbackMs)
        if (uri.scheme != "file" && uri.scheme != "content") return@withContext fallback
        try {
            val cache = cacheFile(uri)
            cache?.let { read(it) }?.let { return@withContext it }
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, uri, null)
                val index = (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: return@withContext fallback
                extractor.selectTrack(index)
                val format = extractor.getTrackFormat(index)
                val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    format.getLong(MediaFormat.KEY_DURATION) / 1_000
                } else fallbackMs
                if (duration < 1_000) return@withContext fallback
                val mime = format.getString(MediaFormat.KEY_MIME) ?: return@withContext fallback
                val codec = if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) null else MediaCodec.createDecoderByType(mime)
                try {
                    codec?.configure(format, null, null, 0)
                    codec?.start()
                    val deadline = SystemClock.elapsedRealtime() + 6_000
                    val parts = mutableListOf<MixProfile>()
                    for (range in Highlights.windows(duration)) {
                        currentCoroutineContext().ensureActive()
                        if (SystemClock.elapsedRealtime() >= deadline) break
                        if (range.first > 0) {
                            extractor.seekTo(range.first * 1_000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                            if (parts.isNotEmpty()) codec?.flush()
                        }
                        val pcm = PcmReader(range, format)
                        if (codec == null) readRaw(extractor, pcm, deadline)
                        else decode(extractor, codec, pcm, deadline)
                        pcm.window?.profile(duration)?.let(parts::add)
                    }
                    if (parts.isEmpty()) return@withContext MixProfile(duration)
                    val result = Highlights.select(parts)
                    if (result.energy > 0 && cache != null) runCatching { write(cache, result) }
                    result
                } finally {
                    codec?.release()
                }
            } finally {
                extractor.release()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A platform decoder may not support a format that Media3 can still play.
            fallback
        }
    }

    private suspend fun readRaw(extractor: MediaExtractor, pcm: PcmReader, deadline: Long) {
        val buffer = ByteBuffer.allocateDirect(128 * 1024)
        while (SystemClock.elapsedRealtime() < deadline) {
            currentCoroutineContext().ensureActive()
            val time = extractor.sampleTime
            if (time < 0 || time >= pcm.endUs) break
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size <= 0) break
            pcm.read(buffer, 0, size, time)
            if (!extractor.advance()) break
        }
    }

    private suspend fun decode(extractor: MediaExtractor, codec: MediaCodec, pcm: PcmReader, deadline: Long) {
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        while (SystemClock.elapsedRealtime() < deadline) {
            currentCoroutineContext().ensureActive()
            if (!inputDone) {
                val input = codec.dequeueInputBuffer(1_000)
                if (input >= 0) {
                    val time = extractor.sampleTime
                    val buffer = checkNotNull(codec.getInputBuffer(input))
                    val size = if (time < 0 || time >= pcm.endUs) -1 else extractor.readSampleData(buffer, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(input, 0, size, time, 0)
                        extractor.advance()
                    }
                }
            }
            val output = codec.dequeueOutputBuffer(info, if (inputDone) 3_000 else 0)
            if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) pcm.format = codec.outputFormat
            if (output >= 0) {
                try {
                    if (info.size > 0) {
                        pcm.read(checkNotNull(codec.getOutputBuffer(output)), info.offset, info.size, info.presentationTimeUs)
                    }
                } finally {
                    codec.releaseOutputBuffer(output, false)
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
    }

    private class PcmReader(private val range: LongRange, var format: MediaFormat) {
        val endUs = (range.last + 1) * 1_000
        var window: BeatWindow? = null

        fun read(buffer: ByteBuffer, offset: Int, bytes: Int, timeUs: Long) {
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                format.getInteger(MediaFormat.KEY_PCM_ENCODING)
            } else AudioFormat.ENCODING_PCM_16BIT
            val width = when (encoding) {
                AudioFormat.ENCODING_PCM_16BIT -> 2
                AudioFormat.ENCODING_PCM_FLOAT -> 4
                AudioFormat.ENCODING_PCM_8BIT -> 1
                else -> return
            }
            val frameBytes = width * channels
            val first = ((range.first * 1000 - timeUs).coerceAtLeast(0) * rate / 1_000_000).toInt()
            val last = minOf(bytes / frameBytes, ((endUs - timeUs) * rate / 1_000_000).toInt())
            if (first >= last) return
            val sink = window ?: BeatWindow(timeUs / 1_000 + first * 1_000L / rate, rate).also { window = it }
            buffer.order(ByteOrder.LITTLE_ENDIAN)
            var pos = offset + first * frameBytes
            val limit = offset + last * frameBytes
            while (pos < limit) {
                var sum = 0.0
                repeat(channels) {
                    sum += when (width) {
                        2 -> buffer.getShort(pos) / 32768.0
                        4 -> buffer.getFloat(pos).toDouble().coerceIn(-1.0, 1.0)
                        else -> ((buffer.get(pos).toInt() and 255) - 128) / 128.0
                    }
                    pos += width
                }
                sink.sample(sum / channels)
            }
        }
    }

    // Derived features only. A replaced file gets a different key; Android can evict this cache.
    private fun cacheFile(uri: Uri): File? = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
            val stat = Os.fstat(fd.fileDescriptor)
            if (stat.st_size <= 0) return@use null
            val key = "$uri/${stat.st_size}/${stat.st_mtime}"
            val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
            val name = android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE)
            File(context.cacheDir, "dj-v1/$name")
        }
    }.getOrNull()

    private fun read(file: File): MixProfile? = runCatching {
        val v = file.readText().split(',')
        MixProfile(v[0].toLong(), v[1].toDouble(), v[2].toDouble(), v[3].toLong(), v[4].toLong(), v[5].toDouble())
    }.getOrNull()

    private fun write(file: File, p: MixProfile) {
        file.parentFile?.mkdirs()
        file.writeText(listOf(p.durationMs, p.bpm, p.confidence, p.anchorMs, p.cueMs, p.energy).joinToString(","))
    }
}
