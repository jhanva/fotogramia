package dev.fotogramia.engine.timeline.audio

import dev.fotogramia.engine.model.Compressor
import dev.fotogramia.engine.model.Equalizer
import dev.fotogramia.engine.model.dbToGain
import dev.fotogramia.engine.model.gainToDb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * DSP del mezclador (ADR-0018) en Kotlin puro, sobre muestras float intercaladas. Lo envuelven
 * los procesadores de Media3 de [MixerProcessors] y se prueba en la JVM.
 */

/** Filtro biquad (fórmulas del "Audio EQ Cookbook" de R. Bristow-Johnson), un estado por canal. */
class Biquad private constructor(
    private val b0: Double,
    private val b1: Double,
    private val b2: Double,
    private val a1: Double,
    private val a2: Double,
    channels: Int,
) {
    private val z1 = DoubleArray(channels)
    private val z2 = DoubleArray(channels)

    /** Forma transpuesta directa II. */
    fun process(x: Float, channel: Int): Float {
        val y = b0 * x + z1[channel]
        z1[channel] = b1 * x - a1 * y + z2[channel]
        z2[channel] = b2 * x - a2 * y
        return y.toFloat()
    }

    /** Respuesta en magnitud a [hz], en dB; la usan las pruebas y la curva del panel. */
    fun magnitudeDb(hz: Double, sampleRate: Int): Double {
        val w = 2 * PI * hz / sampleRate
        val (c1, s1) = cos(w) to sin(w)
        val (c2, s2) = cos(2 * w) to sin(2 * w)
        val nr = b0 + b1 * c1 + b2 * c2
        val ni = -(b1 * s1 + b2 * s2)
        val dr = 1 + a1 * c1 + a2 * c2
        val di = -(a1 * s1 + a2 * s2)
        return 10 * kotlin.math.log10((nr * nr + ni * ni) / (dr * dr + di * di))
    }

    companion object {
        private const val SHELF_SLOPE = 1.0

        fun lowShelf(hz: Double, gainDb: Double, sampleRate: Int, channels: Int): Biquad = shelf(hz, gainDb, sampleRate, channels, low = true)

        fun highShelf(hz: Double, gainDb: Double, sampleRate: Int, channels: Int): Biquad = shelf(hz, gainDb, sampleRate, channels, low = false)

        fun peaking(hz: Double, gainDb: Double, q: Double, sampleRate: Int, channels: Int): Biquad {
            val a = 10.0.pow(gainDb / 40)
            val w = 2 * PI * hz / sampleRate
            val alpha = sin(w) / (2 * q)
            val a0 = 1 + alpha / a
            return Biquad(
                (1 + alpha * a) / a0, -2 * cos(w) / a0, (1 - alpha * a) / a0,
                -2 * cos(w) / a0, (1 - alpha / a) / a0, channels,
            )
        }

        private fun shelf(hz: Double, gainDb: Double, sampleRate: Int, channels: Int, low: Boolean): Biquad {
            val a = 10.0.pow(gainDb / 40)
            val w = 2 * PI * hz / sampleRate
            val cw = cos(w)
            val alpha = sin(w) / 2 * sqrt((a + 1 / a) * (1 / SHELF_SLOPE - 1) + 2)
            val k = 2 * sqrt(a) * alpha
            return if (low) {
                val a0 = (a + 1) + (a - 1) * cw + k
                Biquad(
                    a * ((a + 1) - (a - 1) * cw + k) / a0,
                    2 * a * ((a - 1) - (a + 1) * cw) / a0,
                    a * ((a + 1) - (a - 1) * cw - k) / a0,
                    -2 * ((a - 1) + (a + 1) * cw) / a0,
                    ((a + 1) + (a - 1) * cw - k) / a0,
                    channels,
                )
            } else {
                val a0 = (a + 1) - (a - 1) * cw + k
                Biquad(
                    a * ((a + 1) + (a - 1) * cw + k) / a0,
                    -2 * a * ((a - 1) + (a + 1) * cw) / a0,
                    a * ((a + 1) + (a - 1) * cw - k) / a0,
                    2 * ((a - 1) - (a + 1) * cw) / a0,
                    ((a + 1) - (a - 1) * cw - k) / a0,
                    channels,
                )
            }
        }
    }
}

/** Ecualizador de tres bandas; sin filtros si es plano. */
class EqualizerDsp(eq: Equalizer, sampleRate: Int, channels: Int) {
    private val filters: List<Biquad> = buildList {
        if (eq.lowDb != 0f) add(Biquad.lowShelf(Equalizer.LOW_HZ.toDouble(), eq.lowDb.toDouble(), sampleRate, channels))
        if (eq.midDb != 0f) add(Biquad.peaking(eq.midHz.toDouble(), eq.midDb.toDouble(), Equalizer.MID_Q.toDouble(), sampleRate, channels))
        if (eq.highDb != 0f) add(Biquad.highShelf(Equalizer.HIGH_HZ.toDouble(), eq.highDb.toDouble(), sampleRate, channels))
    }

    val isBypassed: Boolean get() = filters.isEmpty()

    fun process(x: Float, channel: Int): Float {
        var y = x
        for (f in filters) y = f.process(y, channel)
        return y
    }
}

/**
 * Compresor con detector de pico enlazado entre canales: el nivel sigue al pico con [Compressor.attackMs]
 * al subir y [Compressor.releaseMs] al bajar, y la ganancia sale de [Compressor.gainDbFor].
 */
class CompressorDsp(private val settings: Compressor, sampleRate: Int) {
    private val attack = coefficient(settings.attackMs, sampleRate)
    private val release = coefficient(settings.releaseMs, sampleRate)
    private var envelope = 0f

    /** Ganancia lineal para un cuadro cuyo pico entre canales es [peak]. */
    fun gainFor(peak: Float): Float {
        val c = if (peak > envelope) attack else release
        envelope = c * envelope + (1 - c) * peak
        val levelDb = if (envelope <= 1e-6f) -120f else gainToDb(envelope)
        return dbToGain(settings.gainDbFor(levelDb))
    }
}

/**
 * Limitador de picos sin anticipación: ataque instantáneo (la ganancia nunca deja pasar un pico por
 * encima de [ceilingDb]) y recuperación exponencial. No añade latencia, a costa de algo de
 * distorsión en transitorios muy fuertes.
 */
class LimiterDsp(ceilingDb: Float, sampleRate: Int, releaseMs: Float = 80f) {
    private val ceiling = dbToGain(ceilingDb)
    private val release = coefficient(releaseMs, sampleRate)
    private var gain = 1f

    fun gainFor(peak: Float): Float {
        val needed = if (peak > ceiling) ceiling / peak else 1f
        gain = if (needed < gain) needed else min(needed, release * gain + (1 - release) * 1f)
        return gain
    }
}

/**
 * Balance estéreo: el centro deja los dos canales intactos y cada extremo apaga el canal opuesto.
 * Una fuente mono sale siempre en estéreo (ver [StripDsp]).
 */
fun balanceGains(pan: Float): Pair<Float, Float> = min(1f, 1f - pan) to min(1f, 1f + pan)

private fun coefficient(ms: Float, sampleRate: Int): Float =
    if (ms <= 0f) 0f else exp(-1.0 / (ms / 1000.0 * sampleRate)).toFloat()

/** Configuración de la cadena de un clip: ganancias en función del tiempo y la cadena de la pista. */
class StripConfig(
    /** Ganancia del clip (volumen animado y fundidos) en tiempo de clip. */
    val clipGain: (clipUs: Long) -> Float,
    /** Ganancia de la pista por la atenuación automática, en tiempo de clip; `null` si no hay. */
    val ducking: ((clipUs: Long) -> Float)?,
    val eq: Equalizer,
    val compressor: Compressor?,
    val faderGain: Float,
    val pan: Float,
)

/**
 * Cadena de un clip: ganancia del clip, EQ, compresor, fader con atenuación y balance. Las
 * ganancias dependientes del tiempo se evalúan cada [BLOCK] cuadros y se interpolan. Una fuente
 * mono sale en estéreo: el mezclador de Media3 adapta cada entrada a los canales de la primera, y
 * así ninguna pista con balance se reduce a mono.
 */
class StripDsp(private val config: StripConfig, private val sampleRate: Int, val inputChannels: Int) {
    val outputChannels: Int = if (inputChannels == 1) 2 else inputChannels
    private val eq = EqualizerDsp(config.eq, sampleRate, inputChannels)
    private val compressor = config.compressor?.let { CompressorDsp(it, sampleRate) }
    private val balance = balanceGains(config.pan)
    private val frame = FloatArray(inputChannels)

    /**
     * Procesa [frames] cuadros de [input] (intercalado, [inputChannels]) y escribe en [output]
     * ([outputChannels]). [firstClipUs] es el tiempo de clip del primer cuadro.
     */
    fun process(input: FloatArray, output: FloatArray, frames: Int, firstClipUs: Long) {
        var f = 0
        while (f < frames) {
            val n = min(BLOCK, frames - f)
            val t0 = firstClipUs + f * 1_000_000L / sampleRate
            val t1 = firstClipUs + (f + n) * 1_000_000L / sampleRate
            val clip0 = config.clipGain(t0)
            val clip1 = config.clipGain(t1)
            val duck0 = config.ducking?.invoke(t0) ?: 1f
            val duck1 = config.ducking?.invoke(t1) ?: 1f
            for (i in 0 until n) {
                val p = i.toFloat() / n
                val clipGain = clip0 + (clip1 - clip0) * p
                val postGain = config.faderGain * (duck0 + (duck1 - duck0) * p)
                val base = (f + i) * inputChannels
                var peak = 0f
                for (c in 0 until inputChannels) {
                    val y = eq.process(input[base + c] * clipGain, c)
                    frame[c] = y
                    peak = max(peak, abs(y))
                }
                val gain = (compressor?.gainFor(peak) ?: 1f) * postGain
                val out = (f + i) * outputChannels
                when {
                    outputChannels == 2 && inputChannels == 1 -> {
                        output[out] = frame[0] * gain * balance.first
                        output[out + 1] = frame[0] * gain * balance.second
                    }
                    inputChannels == 2 -> {
                        output[out] = frame[0] * gain * balance.first
                        output[out + 1] = frame[1] * gain * balance.second
                    }
                    else -> for (c in 0 until inputChannels) output[out + c] = frame[c] * gain
                }
            }
            f += n
        }
    }

    companion object {
        const val BLOCK = 32
    }
}

/** Bus maestro: ganancia y limitador enlazado entre canales. */
class MasterDsp(gainDb: Float, limiterCeilingDb: Float?, sampleRate: Int, private val channels: Int) {
    private val gain = dbToGain(gainDb)
    private val limiter = limiterCeilingDb?.let { LimiterDsp(it, sampleRate) }

    fun process(buffer: FloatArray, frames: Int) {
        for (f in 0 until frames) {
            val base = f * channels
            var peak = 0f
            for (c in 0 until channels) {
                buffer[base + c] *= gain
                peak = max(peak, abs(buffer[base + c]))
            }
            val g = limiter?.gainFor(peak) ?: continue
            if (g != 1f) for (c in 0 until channels) buffer[base + c] *= g
        }
    }
}
