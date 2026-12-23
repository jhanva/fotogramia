package dev.fotogramia.engine.playback.proxy

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import dev.fotogramia.engine.model.MediaRef
import java.io.File

/** Helpers de plataforma del motor de proxies. */
internal object AndroidProxyEnvironment {

    fun fileUri(file: File): String = Uri.fromFile(file).toString()

    /**
     * Marca del contenido de un archivo local (tamaño y fecha de modificación): si el archivo se
     * reemplaza en la misma ruta, los proxies viejos dejan de coincidir. Para `content://` no hay una
     * marca barata y fiable; ahí manda la huella del medio.
     */
    fun stamp(media: MediaRef): String {
        val uri = Uri.parse(media.uri)
        if (uri.scheme?.lowercase() != "file") return ""
        val file = uri.path?.let(::File) ?: return ""
        return "${file.length()}:${file.lastModified()}"
    }
}

/**
 * Inspección con [MediaExtractor]: lee solo el contenedor, sin decodificar. Los cuadros clave se
 * buscan con `seekTo` sobre la pista de video, que usa el índice del archivo.
 */
internal class ExtractorSourceReader(private val context: Context) : SourceReader {

    override fun open(uri: String): SourceSession? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, Uri.parse(uri), null)
            session(extractor)
        } catch (e: Exception) {
            // Archivo ausente, sin permiso o dañado: el motor lo trata como "sin proxy".
            extractor.release()
            null
        }
    }

    private fun session(extractor: MediaExtractor): SourceSession {
        var video: MediaFormat? = null
        var videoIndex = -1
        var hasAudio = false
        var durationUs = 0L
        for (index in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(index)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (format.containsKey(MediaFormat.KEY_DURATION)) durationUs = maxOf(durationUs, format.getLong(MediaFormat.KEY_DURATION))
            when {
                mime.startsWith("video/") && video == null -> {
                    video = format
                    videoIndex = index
                }
                mime.startsWith("audio/") -> hasAudio = true
            }
        }
        if (video == null) return Session(extractor, "", 0, 0, hdr = false, hasVideo = false, hasAudio = hasAudio, durationUs = durationUs)
        extractor.selectTrack(videoIndex)
        val rotation = if (video.containsKey(MediaFormat.KEY_ROTATION)) video.getInteger(MediaFormat.KEY_ROTATION) else 0
        val storedWidth = video.intOrZero(MediaFormat.KEY_WIDTH)
        val storedHeight = video.intOrZero(MediaFormat.KEY_HEIGHT)
        val turned = rotation % 180 != 0
        val transfer = video.intOrZero(MediaFormat.KEY_COLOR_TRANSFER)
        val mime = video.getString(MediaFormat.KEY_MIME).orEmpty()
        return Session(
            extractor = extractor,
            mime = mime,
            width = if (turned) storedHeight else storedWidth,
            height = if (turned) storedWidth else storedHeight,
            hdr = transfer == MediaFormat.COLOR_TRANSFER_HLG || transfer == MediaFormat.COLOR_TRANSFER_ST2084 || mime == DOLBY_VISION,
            hasVideo = true,
            hasAudio = hasAudio,
            durationUs = durationUs,
        )
    }

    private fun MediaFormat.intOrZero(key: String): Int = if (containsKey(key)) getInteger(key) else 0

    private class Session(
        private val extractor: MediaExtractor,
        override val mime: String,
        override val width: Int,
        override val height: Int,
        override val hdr: Boolean,
        override val hasVideo: Boolean,
        override val hasAudio: Boolean,
        override val durationUs: Long,
    ) : SourceSession {

        override fun previousSyncUs(timeUs: Long): Long? {
            if (!hasVideo) return null
            extractor.seekTo(timeUs.coerceAtLeast(0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val sync = extractor.sampleTime
            return sync.takeIf { it in 0..timeUs }
        }

        override fun nextSyncUs(timeUs: Long): Long? {
            if (!hasVideo) return null
            extractor.seekTo(timeUs.coerceAtLeast(0), MediaExtractor.SEEK_TO_NEXT_SYNC)
            val sync = extractor.sampleTime
            return sync.takeIf { it >= timeUs }
        }

        override fun close() = extractor.release()
    }

    private companion object {
        const val DOLBY_VISION = "video/dolby-vision"
    }
}
