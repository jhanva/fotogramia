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
import dev.fotogramia.engine.model.FrameRates
import dev.fotogramia.engine.model.MeasuredFrameRate
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.ProjectSanity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer

class MediaProbeException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Datos que la UI muestra al importar, además de la referencia guardada en el proyecto. */
data class ProbedMedia(val ref: MediaRef, val displayName: String?)

/** Lee los metadatos de un medio local sin copiarlo ni modificarlo. */
interface MediaProbe {
    /** @throws MediaProbeException si el archivo no se puede leer o no es un medio admitido. */
    suspend fun probe(uri: Uri, id: String): ProbedMedia

    /**
     * Mide solo la frecuencia de cuadros del primer video de [media], para medios guardados en el
     * proyecto antes de que se midiera. `null` si el archivo se lee pero no permite una medida.
     *
     * @throws MediaProbeException si el archivo no se puede leer o no tiene pista de video.
     */
    suspend fun probeFrameRate(media: MediaRef): MeasuredFrameRate?
}

/** Implementación con el ContentResolver; toda la E/S ocurre en [Dispatchers.IO]. */
class ContentMediaProbe(private val context: Context) : MediaProbe {

    private companion object {
        const val END_WINDOW_US = 1_000_000L
        const val MAX_END_SAMPLES = 4000
        const val MAX_SAMPLE_BYTES = 16 * 1024 * 1024

        /** Muestras de video cuyos tiempos se leen para medir la frecuencia: unos dos segundos a 60 cuadros. */
        const val MAX_RATE_SAMPLES = 150
    }

    private val resolver: ContentResolver get() = context.contentResolver

    override suspend fun probe(uri: Uri, id: String): ProbedMedia = withContext(Dispatchers.IO) {
        if (uri.scheme?.lowercase() !in ProjectSanity.ALLOWED_SCHEMES) throw MediaProbeException("Origen del medio no admitido")
        try {
            probeChecked(uri, id)
        } catch (e: MediaProbeException) {
            throw e
        } catch (e: SecurityException) {
            throw MediaProbeException("Sin permiso para leer el medio", e)
        } catch (e: IOException) {
            throw MediaProbeException("No se pudo leer el medio", e)
        } catch (e: RuntimeException) {
            // Los extractores y decodificadores del sistema lanzan IllegalArgumentException o
            // IllegalStateException con archivos malformados.
            throw MediaProbeException("El archivo está dañado o no es un medio admitido", e)
        }
    }

    override suspend fun probeFrameRate(media: MediaRef): MeasuredFrameRate? = withContext(Dispatchers.IO) {
        val uri = Uri.parse(media.uri)
        if (media.kind != MediaKind.VIDEO) throw MediaProbeException("Solo los videos tienen frecuencia de cuadros")
        if (uri.scheme?.lowercase() !in ProjectSanity.ALLOWED_SCHEMES) throw MediaProbeException("Origen del medio no admitido")
        try {
            measureFirstVideo(uri)
        } catch (e: MediaProbeException) {
            throw e
        } catch (e: SecurityException) {
            throw MediaProbeException("Sin permiso para leer el medio", e)
        } catch (e: IOException) {
            throw MediaProbeException("No se pudo leer el medio", e)
        } catch (e: RuntimeException) {
            throw MediaProbeException("El archivo está dañado o no es un medio admitido", e)
        }
    }

    private fun measureFirstVideo(uri: Uri): MeasuredFrameRate? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                if (format.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")) {
                    return measureFrameRate(extractor, index, format)
                }
            }
        } finally {
            extractor.release()
        }
        throw MediaProbeException("El archivo no contiene pista de video")
    }

    private fun probeChecked(uri: Uri, id: String): ProbedMedia {
        val (displayName, querySize) = queryNameAndSize(uri)
        val kind = MediaFormats.kindOf(resolver.getType(uri), displayName ?: uri.lastPathSegment)
            ?: throw MediaProbeException("Formato no reconocido")
        val fingerprint = fingerprintOf(uri, querySize)
        val ref = when (kind) {
            MediaKind.IMAGE -> probeImage(uri, id, fingerprint)
            MediaKind.VIDEO, MediaKind.AUDIO -> probeTimed(uri, id, kind, fingerprint)
        }
        return ProbedMedia(ref, displayName)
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
        if (options.outWidth.toLong() * options.outHeight > MediaFormats.MAX_IMAGE_PIXELS) throw MediaProbeException("La imagen es demasiado grande")
        val rotation = runCatching {
            resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegreesCompat() } ?: 0
        }.getOrDefault(0)
        val (width, height) = MediaFormats.displaySize(options.outWidth, options.outHeight, rotation)
        // Las imágenes no tienen duración propia: la fija el clip al insertarlas.
        return MediaRef(id, uri.toString(), MediaKind.IMAGE, durationUs = 0, width = width, height = height, fingerprint = fingerprint)
    }

    /**
     * Lee las muestras del último segundo de la pista principal: un archivo copiado a medias
     * conserva el índice de muestras completo, pero le faltan los datos del final.
     */
    private fun reachesEnd(extractor: MediaExtractor, durationUs: Long): Boolean {
        val formats = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
        val track = formats.indexOfFirst { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
            .takeIf { it >= 0 } ?: formats.indexOfFirst { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
        if (track < 0) return true
        val format = formats[track]
        val trackDurationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else durationUs
        val maxInput = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
        val buffer = ByteBuffer.allocate(maxInput.takeIf { it in 1..MAX_SAMPLE_BYTES } ?: MAX_SAMPLE_BYTES)
        extractor.selectTrack(track)
        extractor.seekTo(maxOf(0L, trackDurationUs - END_WINDOW_US), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        // Tras buscar, el extractor apunta a una muestra que el índice del contenedor dice que existe:
        // si no se puede leer, o falla una de las siguientes antes del final, faltan datos.
        repeat(MAX_END_SAMPLES) {
            if (extractor.readSampleData(buffer, 0) < 0) return false
            if (!extractor.advance()) return true
        }
        return true
    }

    /**
     * Frecuencia de cuadros del video medida con los tiempos de presentación de sus primeras muestras
     * (mediana de las separaciones, ver [FrameRates.measure]). El valor que declara el contenedor
     * redondea (59,65 aparece como 60) o falta, así que solo se usa si no hay muestras suficientes.
     */
    private fun measureFrameRate(extractor: MediaExtractor, track: Int, format: MediaFormat): MeasuredFrameRate? {
        val times = ArrayList<Long>(MAX_RATE_SAMPLES)
        extractor.selectTrack(track)
        try {
            while (times.size < MAX_RATE_SAMPLES) {
                val timeUs = extractor.sampleTime
                if (timeUs < 0) break
                times += timeUs
                if (!extractor.advance()) break
            }
        } finally {
            extractor.unselectTrack(track)
        }
        FrameRates.measure(times)?.let { return it }
        if (!format.containsKey(MediaFormat.KEY_FRAME_RATE)) return null
        val declared = runCatching { format.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble() }
            .recoverCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble() }
            .getOrNull() ?: return null
        return FrameRates.fromFps(declared)
    }

    private fun probeTimed(uri: Uri, id: String, kind: MediaKind, fingerprint: String): MediaRef {
        var durationUs = 0L
        var hasAudio = false
        var hasVideo = false
        var frameRate: MeasuredFrameRate? = null
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) hasAudio = true
                if (mime.startsWith("video/")) {
                    if (!hasVideo) frameRate = measureFrameRate(extractor, index, format)
                    hasVideo = true
                }
                if (format.containsKey(MediaFormat.KEY_DURATION)) durationUs = maxOf(durationUs, format.getLong(MediaFormat.KEY_DURATION))
            }
            if (durationUs > 0 && !reachesEnd(extractor, durationUs)) throw MediaProbeException("El archivo está incompleto o dañado")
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
        if (durationUs > ProjectSanity.MAX_DURATION_US) throw MediaProbeException("El medio dura demasiado")
        if (width > ProjectSanity.MAX_MEDIA_SIDE || height > ProjectSanity.MAX_MEDIA_SIDE) throw MediaProbeException("El video es demasiado grande")
        val effectiveKind = if (hasVideo) MediaKind.VIDEO else MediaKind.AUDIO
        return MediaRef(
            id, uri.toString(), effectiveKind, durationUs, width, height, hasAudio, fingerprint,
            frameRateNum = frameRate?.num ?: 0, frameRateDen = frameRate?.den ?: 1,
        )
    }
}
