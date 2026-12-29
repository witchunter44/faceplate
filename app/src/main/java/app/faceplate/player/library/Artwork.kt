// SPDX-License-Identifier: GPL-3.0-or-later
package app.faceplate.player.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.core.net.toUri
import app.faceplate.engine.AudioFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** Covers and lyrics: embedded in the file first, then what lies next to it. */
class Artwork(private val context: Context, private val db: FaceplateDatabase) {
    private val none = Bitmap.createBitmap(1, 1, Bitmap.Config.ALPHA_8)
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    suspend fun cover(track: Track, size: Int): Bitmap? {
        val key = "${if (track.album.isEmpty()) track.uri else track.folder + "/" + track.album}@$size"
        cache[key]?.let { return it.takeIf { b -> b !== none } }
        return withContext(Dispatchers.IO) {
            val bytes = open(track) { AudioFile.cover(it, track.name) }
                ?: db.sidecars().find(track.folder, Sidecar.COVER)?.let { s -> runCatching { context.contentResolver.openInputStream(s.uri.toUri())?.use { it.readBytes() } }.getOrNull() }
            val bitmap = bytes?.let { decode(it, size) }
            cache.put(key, bitmap ?: none)
            bitmap
        }
    }

    /** Small enough for a notification or a car screen. */
    suspend fun jpeg(track: Track): ByteArray? = cover(track, 512)?.let { b -> ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray() }

    suspend fun lyrics(track: Track): Lyrics? = withContext(Dispatchers.IO) {
        val base = "${track.folder}/${track.name.substringBeforeLast('.').lowercase()}"
        val beside = db.sidecars().find(base, Sidecar.LYRICS)?.let { s -> runCatching { context.contentResolver.openInputStream(s.uri.toUri())?.use { decodeText(it.readBytes()) } }.getOrNull() }?.let(Lyrics::parse)
        if (beside?.synced == true) return@withContext beside
        val tags = open(track) { AudioFile.read(it, track.name) }?.tags.orEmpty()
        val embedded = listOf("SYNCEDLYRICS", "LYRICS", "UNSYNCEDLYRICS", "UNSYNCED LYRICS").firstNotNullOfOrNull { tags[it] }?.let(Lyrics::parse)
        embedded?.takeIf { it.synced } ?: beside ?: embedded
    }

    fun forget() = cache.evictAll()

    private fun <T> open(track: Track, block: (android.os.ParcelFileDescriptor) -> T?): T? = runCatching { context.contentResolver.openFileDescriptor(track.uri.toUri(), "r")?.use(block) }.getOrNull()

    private fun decode(bytes: ByteArray, size: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= size) sample *= 2
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = size.toFloat() / minOf(raw.width, raw.height)
        return if (scale < 1) Bitmap.createScaledBitmap(raw, (raw.width * scale).toInt().coerceAtLeast(1), (raw.height * scale).toInt().coerceAtLeast(1), true) else raw
    }
}
