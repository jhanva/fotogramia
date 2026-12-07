package dev.fotogramia.core.media

import android.content.ContentResolver
import android.content.Context
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

class MediaProbeException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Datos que la UI muestra al importar, además de la referencia guardada en el proyecto. */
data class ProbedMedia(val ref: MediaRef, val displayName: String?)

/** Lee los metadatos de un medio local sin copiarlo ni modificarlo. */
interface MediaProbe {
    /** @throws MediaProbeException si el archivo no se puede leer o no es un medio admitido. */
    suspend fun probe(uri: Uri, id: String): ProbedMedia
}

/** Implementación con el ContentResolver; toda la E/S ocurre en [Dispatchers.IO]. */
class ContentMediaProbe(private val context: Context) : MediaProbe {

    private val resolver: ContentResolver get() = context.contentResolver

    override suspend fun probe(uri: Uri, id: String): ProbedMedia = withContext(Dispatchers.IO) {
        val (displayName, querySize) = queryNameAndSize(uri)
        val kind = MediaFormats.kindOf(resolver.getType(uri), displayName ?: uri.lastPathSegment)
            ?: throw MediaProbeException("Formato no reconocido")
        val fingerprint = fingerprintOf(uri, querySize)
        val ref = when (kind) {
            MediaKind.IMAGE -> probeImage(uri, id, fingerprint)
            MediaKind.VIDEO, MediaKind.AUDIO -> probeTimed(uri, id, kind, fingerprint)
        }
        ProbedMedia(ref, displayName)
    }

    private fun queryNameAndSize(uri: Uri): Pair<String?, Long?> {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return uri.lastPathSegment to null
        return try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return null to null
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIndex >= 0 && !cursor.isNull(nameIndex)) cursor.getString(nameIndex) else null
                val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else null
                name to size
            } ?: (null to null)
        } catch (e: SecurityException) {
            throw MediaProbeException("Sin permiso para leer el medio", e)
        }
    }

    private fun fingerprintOf(uri: Uri, knownSize: Long?): String = try {
        val size = knownSize ?: resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        val head = resolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(MediaFormats.HEAD_BYTES)
            var read = 0
            while (read < buffer.size) {
                val n = input.read(buffer, read, buffer.size - read)
                if (n < 0) break
                read += n
            }
            buffer.copyOf(read)
        } ?: throw MediaProbeException("No se pudo abrir el medio")
        MediaFormats.fingerprint(size, head)
    } catch (e: IOException) {
        throw MediaProbeException("No se pudo leer el medio", e)
    } catch (e: SecurityException) {
        throw MediaProbeException("Sin permiso para leer el medio", e)
    }

    private fun probeImage(uri: Uri, id: String, fingerprint: String): MediaRef {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth <= 0 || options.outHeight <= 0) throw MediaProbeException("La imagen no se puede decodificar")
        val rotation = runCatching {
            resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegreesCompat() } ?: 0
        }.getOrDefault(0)
        val (width, height) = MediaFormats.displaySize(options.outWidth, options.outHeight, rotation)
        // Las imágenes no tienen duración propia: la fija el clip al insertarlas.
        return MediaRef(id, uri.toString(), MediaKind.IMAGE, durationUs = 0, width = width, height = height, fingerprint = fingerprint)
    }

    private fun probeTimed(uri: Uri, id: String, kind: MediaKind, fingerprint: String): MediaRef {
        var durationUs = 0L
        var hasAudio = false
        var hasVideo = false
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) hasAudio = true
                if (mime.startsWith("video/")) hasVideo = true
                if (format.containsKey(MediaFormat.KEY_DURATION)) durationUs = maxOf(durationUs, format.getLong(MediaFormat.KEY_DURATION))
            }
        } catch (e: IOException) {
            throw MediaProbeException("El contenedor no se puede leer", e)
        } finally {
            extractor.release()
        }

        var width = 0
        var height = 0
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            if (durationUs <= 0) {
                durationUs = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000
            }
            if (hasVideo) {
                val rawWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val rawHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val size = MediaFormats.displaySize(rawWidth, rawHeight, rotation)
                width = size.first
                height = size.second
            }
        } catch (e: RuntimeException) {
            throw MediaProbeException("No se pudieron leer los metadatos", e)
        } finally {
            retriever.release()
        }

        if (kind == MediaKind.VIDEO && !hasVideo) throw MediaProbeException("El archivo no contiene pista de video")
        if (durationUs <= 0) throw MediaProbeException("El medio no tiene duración válida")
        val effectiveKind = if (hasVideo) MediaKind.VIDEO else MediaKind.AUDIO
        return MediaRef(id, uri.toString(), effectiveKind, durationUs, width, height, hasAudio, fingerprint)
    }
}
