package dev.fotogramia.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Miniaturas para la timeline. Los tiempos se cuantizan a [stepUs] para reutilizar cuadros al
 * hacer zoom, y la caché se limita por bytes. Los decodificadores se crean bajo demanda y se
 * liberan con [release].
 */
class ThumbnailCache(
    private val context: Context,
    maxBytes: Int = DEFAULT_MAX_BYTES,
    private val stepUs: Long = DEFAULT_STEP_US,
) {
    private val cache = object : LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val retrievers = LinkedHashMap<String, MediaMetadataRetriever>()
    private val mutex = Mutex()
    private val decodeDispatcher = Dispatchers.IO.limitedParallelism(2)

    fun quantize(timeUs: Long): Long = (timeUs / stepUs) * stepUs

    fun peek(media: MediaRef, timeUs: Long, heightPx: Int): Bitmap? = cache.get(key(media, timeUs, heightPx))

    suspend fun frame(media: MediaRef, timeUs: Long, heightPx: Int): Bitmap? {
        val key = key(media, timeUs, heightPx)
        cache.get(key)?.let { return it }
        val bitmap = withContext(decodeDispatcher) {
            runCatching {
                when (media.kind) {
                    MediaKind.IMAGE -> decodeImage(media, heightPx)
                    MediaKind.VIDEO -> decodeVideo(media, quantize(timeUs), heightPx)
                    MediaKind.AUDIO -> null
                }
            }.getOrNull()
        } ?: return null
        cache.put(key, bitmap)
        return bitmap
    }

    suspend fun release() = mutex.withLock {
        retrievers.values.forEach { it.release() }
        retrievers.clear()
        cache.evictAll()
    }

    private fun key(media: MediaRef, timeUs: Long, heightPx: Int): String {
        val time = if (media.kind == MediaKind.IMAGE) 0 else quantize(timeUs)
        return "${media.uri}|$time|$heightPx"
    }

    private fun targetWidth(media: MediaRef, heightPx: Int): Int {
        if (media.width <= 0 || media.height <= 0) return heightPx
        return (heightPx.toLong() * media.width / media.height).toInt().coerceAtLeast(1)
    }

    private suspend fun decodeVideo(media: MediaRef, timeUs: Long, heightPx: Int): Bitmap? = mutex.withLock {
        val retriever = retrievers.getOrPut(media.uri) {
            MediaMetadataRetriever().apply { setDataSource(context, Uri.parse(media.uri)) }
        }
        // Se mantiene un número acotado de decodificadores abiertos.
        while (retrievers.size > MAX_RETRIEVERS) {
            val eldest = retrievers.keys.first()
            retrievers.remove(eldest)?.release()
        }
        retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, targetWidth(media, heightPx), heightPx)
    }

    private fun decodeImage(media: MediaRef, heightPx: Int): Bitmap? {
        val uri = Uri.parse(media.uri)
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val shortest = minOf(bounds.outWidth, bounds.outHeight)
        if (shortest <= 0) return null
        var sample = 1
        while (shortest / (sample * 2) >= heightPx) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val rotation = runCatching { resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegreesCompat() } ?: 0 }.getOrDefault(0)
        if (rotation == 0) return decoded
        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
        if (rotated !== decoded) decoded.recycle()
        return rotated
    }

    private companion object {
        const val DEFAULT_MAX_BYTES = 48 * 1024 * 1024
        const val DEFAULT_STEP_US = 500_000L
        const val MAX_RETRIEVERS = 4
    }
}
