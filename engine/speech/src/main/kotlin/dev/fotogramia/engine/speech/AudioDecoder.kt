package dev.fotogramia.engine.speech

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Decodifica la pista de audio de un medio a PCM mono de 16 kHz en [-1, 1], lo que pide whisper
 * (ADR-0022). Mezcla los canales y remuestrea con interpolación lineal, suficiente para voz.
 */
object AudioDecoder {

    const val SAMPLE_RATE = 16_000
    private const val TIMEOUT_US = 10_000L

    /** Audio de [uri] entre [startUs] y [endUs] (tiempo de fuente); `null` si no tiene audio. */
    suspend fun decode(context: Context, uri: Uri, startUs: Long, endUs: Long, onProgress: (Float) -> Unit = {}): FloatArray? {
        require(endUs > startUs) { "Rango vacío" }
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            val format = extractor.getTrackFormat(index)
            extractor.selectTrack(index)
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            val resampler = Resampler(SAMPLE_RATE, ((endUs - startUs) * SAMPLE_RATE / 1_000_000L).toInt())
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var floatPcm = false
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                while (true) {
                    coroutineContext.ensureActive()
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                        if (inIndex >= 0) {
                            val size = extractor.readSampleData(codec.getInputBuffer(inIndex)!!, 0)
                            if (size < 0 || extractor.sampleTime > endUs) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                    if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val out = codec.outputFormat
                        channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        rate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        floatPcm = out.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            out.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        continue
                    }
                    if (outIndex < 0) continue
                    val buffer = codec.getOutputBuffer(outIndex)!!.order(ByteOrder.nativeOrder())
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val frames = info.size / channels / (if (floatPcm) 4 else 2)
                    val floats = if (floatPcm) buffer.asFloatBuffer() else null
                    val shorts = if (floatPcm) null else buffer.asShortBuffer()
                    for (frame in 0 until frames) {
                        val timeUs = info.presentationTimeUs + frame * 1_000_000L / rate
                        if (timeUs < startUs) continue
                        if (timeUs >= endUs) break
                        var sum = 0f
                        for (c in 0 until channels) {
                            sum += floats?.get(frame * channels + c) ?: (shorts!!.get(frame * channels + c) / 32768f)
                        }
                        resampler.push(sum / channels, (timeUs - startUs) / 1_000_000.0)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    onProgress(((info.presentationTimeUs - startUs).toFloat() / (endUs - startUs)).coerceIn(0f, 1f))
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            } finally {
                codec.release()
            }
            return resampler.result()
        } finally {
            extractor.release()
        }
    }
}

/**
 * Remuestreo lineal a [rate] guiado por el tiempo de cada muestra de entrada, así tolera huecos y
 * cualquier frecuencia de origen. [capacity] es el número esperado de muestras de salida.
 */
internal class Resampler(private val rate: Int, capacity: Int) {
    private var out = FloatArray(capacity.coerceAtLeast(1))
    private var count = 0
    private var lastTime = -1.0
    private var lastValue = 0f

    fun push(value: Float, timeSeconds: Double) {
        if (lastTime < 0) {
            lastTime = timeSeconds
            lastValue = value
        }
        // Emite las muestras de salida que caen entre la muestra anterior y esta.
        while (true) {
            val t = count.toDouble() / rate
            if (t > timeSeconds) break
            val v = if (timeSeconds <= lastTime || t <= lastTime) {
                if (t < lastTime) 0f else lastValue
            } else {
                lastValue + (value - lastValue) * ((t - lastTime) / (timeSeconds - lastTime)).toFloat()
            }
            if (count == out.size) out = out.copyOf(out.size * 2)
            out[count++] = v
        }
        lastTime = timeSeconds
        lastValue = value
    }

    fun result(): FloatArray = out.copyOf(count)
}
