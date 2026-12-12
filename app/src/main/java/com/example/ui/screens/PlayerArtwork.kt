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
            // A small, filtered copy gives the backdrop a soft focus even on pre-Android 12 devices.
            val scale = 180f / maxOf(bitmap.width, bitmap.height)
            val soft = Bitmap.createScaledBitmap(
                bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1), true,
            )
            PlayerArtwork(bitmap.asImageBitmap(), soft.asImageBitmap(), sampleRecordColors(pixels))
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
