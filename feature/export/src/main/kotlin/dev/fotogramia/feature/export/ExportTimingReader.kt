package dev.fotogramia.feature.export

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException

/**
 * Tiempos de presentación de las muestras de cada pista de un MP4, en microsegundos, con los datos
 * del formato de audio que hacen falta para interpretarlos: el retardo del codificador (cebado) y el
 * relleno del final, en microsegundos. Un AAC exportado con cebado empieza en un tiempo negativo
 * (por ejemplo -36 281 us con 1600 muestras de retardo a 44,1 kHz): son muestras que se decodifican
 * pero no se presentan.
 */
data class SampleTimes(
    val videoUs: List<Long>,
    val audioUs: List<Long>,
    val audioSampleRate: Int,
    val audioDelayUs: Long = 0,
    val audioPaddingUs: Long = 0,
)

/** Cursor sobre las muestras de las pistas seleccionadas de un contenedor; lo implementa [MediaExtractor]. */
internal interface SampleCursor {
    /** Pista de la muestra actual, o -1 si no quedan muestras. */
    val trackIndex: Int

    /** Tiempo de presentación de la muestra actual; puede ser negativo (cebado), no marca el final. */
    val timeUs: Long

    /** Pasa a la muestra siguiente; `false` cuando no hay más. */
    fun advance(): Boolean
}

/**
 * Lee con [MediaExtractor] los tiempos de las muestras del archivo exportado para validarlo
 * ([ExportValidator]). No decodifica nada. Llamar fuera del hilo principal.
 */
object ExportTimingReader {

    /** Claves de la plataforma para el cebado y el relleno AAC (las constantes públicas son del API 30). */
    private const val KEY_ENCODER_DELAY = "encoder-delay"
    private const val KEY_ENCODER_PADDING = "encoder-padding"
    private const val KEY_FRAME_COUNT = "frame-count"

    fun read(file: File): SampleTimes {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val cursor = ExtractorCursor(extractor)
            val video = ArrayList<Long>()
            val audio = ArrayList<Long>()
            var sampleRate = ExportValidator.DEFAULT_AUDIO_SAMPLE_RATE
            var delaySamples = 0
            var paddingSamples = 0
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                val isAudio = mime.startsWith("audio/")
                val target = when {
                    mime.startsWith("video/") -> video
                    isAudio -> audio
                    else -> continue
                }
                if (isAudio) {
                    format.intOrNull(MediaFormat.KEY_SAMPLE_RATE)?.let { sampleRate = it }
                    delaySamples = format.intOrNull(KEY_ENCODER_DELAY) ?: 0
                    paddingSamples = format.intOrNull(KEY_ENCODER_PADDING) ?: 0
                }
                // Una pista cada vez: la lectura de una no mezcla las muestras de la otra.
                extractor.selectTrack(index)
                target += readTrack(cursor, index, format.intOrNull(KEY_FRAME_COUNT))
                extractor.unselectTrack(index)
            }
            return SampleTimes(
                videoUs = video,
                audioUs = audio,
                audioSampleRate = sampleRate,
                audioDelayUs = samplesToUs(delaySamples, sampleRate),
                audioPaddingUs = samplesToUs(paddingSamples, sampleRate),
            )
        } catch (e: RuntimeException) {
            throw IOException("No se pudo leer el archivo exportado", e)
        } finally {
            extractor.release()
        }
    }

    /**
     * Todos los tiempos de la pista [trackIndex], que debe ser la única seleccionada. El final lo
     * marca el cursor (pista -1 o `advance` falso), nunca el signo del tiempo: el cebado de un AAC da
     * tiempos negativos en las primeras muestras y no es el fin de la pista.
     *
     * Falla con [IOException] si la lectura no llegó al final de la pista o si [declaredCount], el
     * número de muestras que declara el formato, no coincide con lo leído: así una lectura parcial no
     * se toma por un archivo sin audio ni por uno desincronizado.
     */
    internal fun readTrack(cursor: SampleCursor, trackIndex: Int, declaredCount: Int?): List<Long> {
        val times = ArrayList<Long>()
        while (cursor.trackIndex == trackIndex) {
            times += cursor.timeUs
            if (!cursor.advance()) break
        }
        if (cursor.trackIndex != -1) {
            throw IOException("Lectura incompleta de la pista $trackIndex: se detuvo en la pista ${cursor.trackIndex} tras ${times.size} muestras")
        }
        if (declaredCount != null && declaredCount > 0 && declaredCount != times.size) {
            throw IOException("Lectura incompleta de la pista $trackIndex: ${times.size} muestras leídas de $declaredCount declaradas")
        }
        return times
    }

    internal fun samplesToUs(samples: Int, sampleRate: Int): Long =
        if (samples <= 0 || sampleRate <= 0) 0L else samples * 1_000_000L / sampleRate

    /** Valida [file] frente a [targetFps]; con [expectAudio] exige además una pista de audio. */
    fun validate(file: File, targetFps: Double, expectAudio: Boolean): ExportValidation {
        val times = read(file)
        return ExportValidator.validate(
            videoPtsUs = times.videoUs,
            audioPtsUs = times.audioUs,
            expectAudio = expectAudio,
            targetFps = targetFps,
            audioSampleRate = times.audioSampleRate,
            audioDelayUs = times.audioDelayUs,
            audioPaddingUs = times.audioPaddingUs,
        )
    }

    private fun MediaFormat.intOrNull(key: String): Int? =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrNull() else null

    private class ExtractorCursor(private val extractor: MediaExtractor) : SampleCursor {
        override val trackIndex: Int get() = extractor.sampleTrackIndex
        override val timeUs: Long get() = extractor.sampleTime
        override fun advance(): Boolean = extractor.advance()
    }
}
