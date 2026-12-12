package com.example.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Scale
import com.example.data.Track
import com.example.ui.theme.RecordColors
import com.example.ui.theme.sampleRecordColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class PlayerArtwork(
    val label: ImageBitmap?,
    val backdrop: ImageBitmap?,
    val colors: RecordColors,
)

private const val COVER_SIZE = 640

// Only the currently playing song is inspected. The view never retains a Context or encoded audio.
private val covers = object : LruCache<Track, PlayerArtwork>(8 * 1024) {
    override fun sizeOf(key: Track, value: PlayerArtwork): Int =
        listOfNotNull(value.label, value.backdrop).sumOf { it.width * it.height * 4 / 1024 } + 1
}

@Composable
internal fun rememberPlayerArtwork(track: Track): PlayerArtwork {
    val context = LocalContext.current.applicationContext
    val placeholder = remember(track) {
        PlayerArtwork(null, null, RecordColors.fallback(track.artist + track.title))
    }
    // Keep the previous frame until decoding finishes. Changing the key cancels out-of-order loads.
    val artwork by produceState(covers.get(track) ?: placeholder, track, context) {
        value = covers.get(track) ?: withContext(Dispatchers.IO) {
            val decoded = readCover(context, track) ?: return@withContext placeholder
            val bitmap = if (Build.VERSION.SDK_INT >= 26 && decoded.config == Bitmap.Config.HARDWARE) {
                decoded.copy(Bitmap.Config.ARGB_8888, false) ?: return@withContext placeholder
            } else decoded
            ensureActive()
            val swatch = Bitmap.createScaledBitmap(bitmap, 48, 48, true)
            val pixels = IntArray(48 * 48)
            swatch.getPixels(pixels, 0, 48, 0, 0, 48, 48)
            PlayerArtwork(bitmap.asImageBitmap(), softFocus(bitmap).asImageBitmap(), sampleRecordColors(pixels))
                .also { covers.put(track, it) }
        }
    }
    return artwork
}

private suspend fun readCover(context: Context, track: Track): Bitmap? {
    suspend fun decode(data: Any): Bitmap? = try {
        val request = ImageRequest.Builder(context).data(data)
            .size(COVER_SIZE).scale(Scale.FIT).allowHardware(false).bitmapConfig(Bitmap.Config.ARGB_8888).build()
        context.imageLoader.execute(request).drawable?.toBitmap()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }

    val art = track.artworkUri?.let(Uri::parse)
    // Imported and studio tracks already have their own extracted sleeve on disk.
    if (art?.scheme == "file") decode(art)?.let { return it }
    val source = Uri.parse(track.contentUri)
    if (!track.isBuiltIn && source.scheme in setOf("content", "file")) {
        // MediaStore album IDs can be shared by unrelated singles. Prefer the file's own APIC.
        val embedded = runCatching {
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(context, source)
                reader.embeddedPicture
            } finally {
                reader.release()
            }
        }.getOrNull()
        if (embedded != null && embedded.isNotEmpty()) decode(embedded)?.let { return it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && source.scheme == "content") {
            runCatching {
                context.contentResolver.loadThumbnail(source, Size(COVER_SIZE, COVER_SIZE), null)
            }.getOrNull()?.let { return it }
        }
    }
    return if (art?.scheme == "content") decode(art) else null
}

/** Filter the small background copy off the UI thread. Keep the original sleeve sharp.
 * Each horizontal pass writes transposed pixels so the same code handles both axes.
 */
private fun softFocus(bitmap: Bitmap): Bitmap {
    val scale = 216f / maxOf(bitmap.width, bitmap.height)
    val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
    val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
    val pixels = IntArray(width * height)
    val buffer = IntArray(pixels.size)
    Bitmap.createScaledBitmap(bitmap, width, height, true).getPixels(pixels, 0, width, 0, 0, width, height)
    fun pass(src: IntArray, dst: IntArray, w: Int, h: Int) {
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var a = 0
                var r = 0
                var g = 0
                var b = 0
                for (dx in -2..2) {
                    val pixel = src[row + (x + dx).coerceIn(0, w - 1)]
                    a += pixel ushr 24
                    r += pixel ushr 16 and 255
                    g += pixel ushr 8 and 255
                    b += pixel and 255
                }
                dst[x * h + y] = (a / 5 shl 24) or (r / 5 shl 16) or (g / 5 shl 8) or (b / 5)
            }
        }
    }
    repeat(2) {
        pass(pixels, buffer, width, height)
        pass(buffer, pixels, height, width)
    }
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
}
