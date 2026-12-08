package dev.fotogramia.engine.timeline.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Base de los procesadores del mezclador: acepta PCM de 16 bits o float, lo pasa a float, procesa
 * y devuelve la misma codificación. Como `GainProcessor`, cuenta los cuadros desde el
 * `positionOffsetUs` del último vaciado, que en un ítem recortado vale 0 al inicio del clip.
 */
@UnstableApi
abstract class FloatAudioProcessor : BaseAudioProcessor() {
    private var input = FloatArray(0)
    private var output = FloatArray(0)
    protected var readFrames = 0L
        private set

    /** Canales de salida para [inputChannels] de entrada. */
    protected open fun outputChannels(inputChannels: Int): Int = inputChannels

    /** Se llama al configurar el formato, antes de procesar. */
    protected abstract fun prepare(sampleRate: Int, inputChannels: Int)

    protected abstract fun process(input: FloatArray, output: FloatArray, frames: Int, firstFrame: Long)

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val encoding = inputAudioFormat.encoding
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) {
            throw UnhandledAudioFormatException("Se esperaba PCM de 16 bits o float", inputAudioFormat)
        }
        prepare(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        return AudioFormat(inputAudioFormat.sampleRate, outputChannels(inputAudioFormat.channelCount), encoding)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val inChannels = inputAudioFormat.channelCount
        val outChannels = outputAudioFormat.channelCount
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bytesPerSample = if (float) 4 else 2
        val frames = inputBuffer.remaining() / (bytesPerSample * inChannels)
        if (frames == 0) return
        val inSamples = frames * inChannels
        if (input.size < inSamples) input = FloatArray(inSamples)
        if (output.size < frames * outChannels) output = FloatArray(frames * outChannels)
        val source = inputBuffer.order(ByteOrder.nativeOrder())
        if (float) {
            for (i in 0 until inSamples) input[i] = source.getFloat()
        } else {
            for (i in 0 until inSamples) input[i] = source.getShort() / 32768f
        }
        process(input, output, frames, readFrames)
        readFrames += frames
        val outSamples = frames * outChannels
        val target = replaceOutputBuffer(outSamples * bytesPerSample)
        if (float) {
            for (i in 0 until outSamples) target.putFloat(output[i])
        } else {
            for (i in 0 until outSamples) target.putShort((output[i] * 32768f).coerceIn(-32768f, 32767f).toInt().toShort())
        }
        target.flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        readFrames = Util.durationUsToSampleCount(streamMetadata.positionOffsetUs, inputAudioFormat.sampleRate)
        prepare(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
    }

    override fun onReset() {
        readFrames = 0
        input = FloatArray(0)
        output = FloatArray(0)
    }
}

/**
 * Cadena de la pista aplicada a un clip (ADR-0018). [offsetUs] es el inicio del ítem dentro del
 * clip cuando el clip se reparte en cuerpo y cola (ADR-0014).
 */
@UnstableApi
class StripProcessor(private val config: StripConfig, private val offsetUs: Long = 0) : FloatAudioProcessor() {
    private var dsp: StripDsp? = null
    private var sampleRate = 0

    override fun outputChannels(inputChannels: Int): Int = if (inputChannels == 1) 2 else inputChannels

    override fun prepare(sampleRate: Int, inputChannels: Int) {
        this.sampleRate = sampleRate
        dsp = StripDsp(config, sampleRate, inputChannels)
    }

    override fun process(input: FloatArray, output: FloatArray, frames: Int, firstFrame: Long) {
        dsp!!.process(input, output, frames, offsetUs + firstFrame * 1_000_000L / sampleRate)
    }
}

/** Ganancia y limitador sobre la mezcla de todas las pistas (efectos de la composición). */
@UnstableApi
class MasterProcessor(private val gainDb: Float, private val limiterCeilingDb: Float?) : FloatAudioProcessor() {
    private var dsp: MasterDsp? = null

    override fun prepare(sampleRate: Int, inputChannels: Int) {
        dsp = MasterDsp(gainDb, limiterCeilingDb, sampleRate, inputChannels)
    }

    override fun process(input: FloatArray, output: FloatArray, frames: Int, firstFrame: Long) {
        val channels = inputAudioFormat.channelCount
        System.arraycopy(input, 0, output, 0, frames * channels)
        dsp!!.process(output, frames)
    }
}
