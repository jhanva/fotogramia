package dev.fotogramia.engine.export.prerender

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Remux con `MediaExtractor` y `MediaMuxer`. El video se copia muestra a muestra: exige que todos los
 * tramos compartan códec, tamaño, giro, color y datos de configuración (SPS/PPS o equivalentes), y
 * cada tramo empieza en un cuadro clave. El audio sale de un solo archivo AAC codificado de una vez,
 * copiado con sus marcas de tiempo, así que no hay cebado ni relleno en los empalmes.
 */
class Mp4SegmentJoiner : SegmentJoiner {

    override fun join(parts: List<JoinPart>, audio: File?, output: File, checkpoint: () -> Unit): Long {
        require(parts.isNotEmpty()) { "No hay tramos que unir" }
        var muxer: MediaMuxer? = null
        var video: VideoCursor? = null
        var sound: Track? = null
        var completed = false
        try {
            video = VideoCursor(parts, checkpoint)
            sound = audio?.let { Track.open(it, "audio/") ?: throw SegmentJoinException("El audio continuo no tiene pista de sonido") }
            val target = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = target
            val videoFormat = video.format
            if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) target.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION))
            val videoTrack = target.addTrack(videoFormat)
            val audioTrack = sound?.let { target.addTrack(it.format) }
            target.start()

            val capacity = maxOf(video.maxSampleSize, sound?.format.maxInputSize())
            val buffer = ByteBuffer.allocateDirect(capacity)
            val info = MediaCodec.BufferInfo()
            var videoPending = video.advanceToSample()
            // El cebado de AAC puede dar marcas negativas: el fin lo dice el índice de pista, no el tiempo.
            var audioPending = sound != null && sound.extractor.sampleTrackIndex >= 0
            var audioSamples = 0
            // Intercalado por tiempo: el archivo queda como lo escribiría el codificador.
            while (videoPending || audioPending) {
                checkpoint()
                val audioTime = if (audioPending) sound!!.extractor.sampleTime else Long.MAX_VALUE
                if (videoPending && video.timeUs <= audioTime) {
                    val size = video.read(buffer)
                    info.set(0, size, video.timeUs, video.flags)
                    target.writeSampleData(videoTrack, buffer, info)
                    video.consume()
                    videoPending = video.advanceToSample()
                } else {
                    val extractor = sound!!.extractor
                    val size = extractor.readSampleData(buffer, 0)
                    info.set(0, size, audioTime, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    target.writeSampleData(audioTrack!!, buffer, info)
                    audioSamples++
                    audioPending = extractor.advance()
                }
            }
            if (sound != null && audioSamples == 0) throw SegmentJoinException("El audio continuo no tiene muestras")
            val durationUs = parts.sumOf { it.durationUs }
            // Fija la duración del último cuadro: sin esto el muxer repite el intervalo anterior.
            info.set(0, 0, durationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            target.writeSampleData(videoTrack, ByteBuffer.allocateDirect(0), info)
            target.stop()
            completed = true
            return durationUs
        } catch (e: SegmentJoinException) {
            throw e
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw SegmentJoinException("No se pudieron unir los segmentos: ${e.javaClass.simpleName}", e)
        } finally {
            video?.close()
            sound?.close()
            // Sin stop() correcto, release() basta; el archivo parcial lo borra quien llama.
            runCatching { muxer?.release() }
            if (!completed) output.delete()
        }
    }

    private class Track(val extractor: MediaExtractor, val format: MediaFormat) : AutoCloseable {
        override fun close() = extractor.release()

        companion object {
            fun open(file: File, mimePrefix: String): Track? {
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(file.absolutePath)
                    for (index in 0 until extractor.trackCount) {
                        val format = extractor.getTrackFormat(index)
                        if (format.getString(MediaFormat.KEY_MIME)?.startsWith(mimePrefix) == true) {
                            extractor.selectTrack(index)
                            return Track(extractor, format)
                        }
                    }
                } catch (e: Exception) {
                    extractor.release()
                    throw e
                }
                extractor.release()
                return null
            }
        }
    }

    /** Recorre las muestras de video de todos los tramos, en orden de decodificación. */
    private class VideoCursor(private val parts: List<JoinPart>, private val checkpoint: () -> Unit) : AutoCloseable {
        private var index = 0
        private var offsetUs = 0L
        private var current: Track = openVideo(parts[0])

        /** Formato del primer tramo; los demás tienen que coincidir. */
        val format: MediaFormat = current.format
        var maxSampleSize: Int = format.maxInputSize()
            private set

        init {
            // Se comprueban todos antes de escribir nada.
            for (part in parts.drop(1)) {
                checkpoint()
                openVideo(part).use { other ->
                    requireCompatible(format, other.format)
                    maxSampleSize = maxOf(maxSampleSize, other.format.maxInputSize())
                }
            }
        }

        val timeUs: Long get() = offsetUs + current.extractor.sampleTime

        val flags: Int
            get() = if (current.extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0

        fun read(buffer: ByteBuffer): Int = current.extractor.readSampleData(buffer, 0)

        fun consume() {
            current.extractor.advance()
        }

        /** Deja el cursor en la siguiente muestra válida, pasando de tramo; `false` al terminar el último. */
        fun advanceToSample(): Boolean {
            while (true) {
                val time = current.extractor.sampleTime
                if (time >= 0 && time < parts[index].durationUs) return true
                if (time >= 0) {
                    // Un cuadro que cae fuera de su tramo pisaría al siguiente: solo se descarta si es la cola.
                    while (current.extractor.advance()) {
                        if (current.extractor.sampleTime < parts[index].durationUs) {
                            throw SegmentJoinException("Un segmento tiene cuadros reordenados más allá de su duración")
                        }
                    }
                }
                if (index == parts.lastIndex) return false
                offsetUs += parts[index].durationUs
                index++
                current.close()
                current = openVideo(parts[index])
                if (current.extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC == 0) {
                    throw SegmentJoinException("Un segmento no empieza en un cuadro clave")
                }
            }
        }

        override fun close() = current.close()

        private fun openVideo(part: JoinPart): Track =
            Track.open(part.file, "video/") ?: throw SegmentJoinException("Un segmento no tiene pista de video")

        private fun requireCompatible(a: MediaFormat, b: MediaFormat) {
            if (a.getString(MediaFormat.KEY_MIME) != b.getString(MediaFormat.KEY_MIME)) throw SegmentJoinException("Códecs distintos")
            for (key in INTEGER_KEYS) {
                val left = if (a.containsKey(key)) a.getInteger(key) else null
                val right = if (b.containsKey(key)) b.getInteger(key) else null
                if (left != right) throw SegmentJoinException("Formatos de video distintos ($key: $left y $right)")
            }
            for (key in CONFIG_KEYS) {
                if (a.getByteBuffer(key)?.duplicate() != b.getByteBuffer(key)?.duplicate()) {
                    throw SegmentJoinException("La configuración del codificador cambió entre segmentos ($key)")
                }
            }
        }
    }

    private companion object {
        val INTEGER_KEYS = listOf(
            MediaFormat.KEY_WIDTH,
            MediaFormat.KEY_HEIGHT,
            MediaFormat.KEY_ROTATION,
            MediaFormat.KEY_COLOR_STANDARD,
            MediaFormat.KEY_COLOR_TRANSFER,
            MediaFormat.KEY_COLOR_RANGE,
        )
        val CONFIG_KEYS = listOf("csd-0", "csd-1", "csd-2")
        const val DEFAULT_SAMPLE_BYTES = 4 * 1024 * 1024

        fun MediaFormat?.maxInputSize(): Int = when {
            this == null -> 0
            containsKey(MediaFormat.KEY_MAX_INPUT_SIZE) -> maxOf(getInteger(MediaFormat.KEY_MAX_INPUT_SIZE), 1)
            else -> DEFAULT_SAMPLE_BYTES
        }
    }
}
