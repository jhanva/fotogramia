package dev.fotogramia.engine.model

import kotlinx.serialization.Serializable
import kotlin.math.log10
import kotlin.math.pow

/**
 * Canal del mezclador de una pista (ADR-0018). Media3 no procesa por pista, así que la cadena se
 * aplica a cada clip de la pista: ganancia del clip, [eq], [compressor], [gainDb] con la
 * atenuación de [ducking] y [pan].
 */
@Serializable
data class TrackMixer(
    val gainDb: Float = 0f,
    val pan: Float = 0f,
    val eq: Equalizer = Equalizer.FLAT,
    val compressor: Compressor? = null,
    val ducking: Ducking? = null,
) {
    init {
        require(gainDb in MIN_GAIN_DB..MAX_GAIN_DB) { "Ganancia de pista fuera de rango" }
        require(pan in -1f..1f) { "Panorama fuera de rango" }
    }

    val isNeutral: Boolean
        get() = gainDb == 0f && pan == 0f && eq.isFlat && compressor == null && ducking == null

    companion object {
        val DEFAULT = TrackMixer()
        const val MIN_GAIN_DB = -60f
        const val MAX_GAIN_DB = 12f
    }
}

/**
 * Ecualizador de tres bandas: estante de graves en [lowHz], campana en [midHz] y estante de
 * agudos en [highHz]. Ganancias en dB.
 */
@Serializable
data class Equalizer(
    val lowDb: Float = 0f,
    val midDb: Float = 0f,
    val midHz: Float = 1000f,
    val highDb: Float = 0f,
) {
    init {
        require(listOf(lowDb, midDb, highDb).all { it in -MAX_DB..MAX_DB }) { "Ganancia de EQ fuera de rango" }
        require(midHz in MIN_MID_HZ..MAX_MID_HZ) { "Frecuencia media fuera de rango" }
    }

    val isFlat: Boolean get() = lowDb == 0f && midDb == 0f && highDb == 0f

    companion object {
        val FLAT = Equalizer()
        const val MAX_DB = 12f
        const val MIN_MID_HZ = 200f
        const val MAX_MID_HZ = 5000f
        const val LOW_HZ = 120f
        const val HIGH_HZ = 8000f
        const val MID_Q = 1f
    }
}

/** Compresor de picos con rodilla dura; tiempos en milisegundos. */
@Serializable
data class Compressor(
    val thresholdDb: Float = -18f,
    val ratio: Float = 3f,
    val attackMs: Float = 10f,
    val releaseMs: Float = 120f,
    val makeupDb: Float = 0f,
) {
    init {
        require(thresholdDb in -60f..0f) { "Umbral fuera de rango" }
        require(ratio in 1f..20f) { "Relación fuera de rango" }
        require(attackMs in 0.1f..200f && releaseMs in 10f..2000f) { "Tiempos fuera de rango" }
        require(makeupDb in 0f..24f) { "Ganancia de compensación fuera de rango" }
    }

    /** Ganancia estática, en dB, para un nivel de entrada en dB (sin tiempos). */
    fun gainDbFor(levelDb: Float): Float =
        if (levelDb <= thresholdDb) makeupDb else (thresholdDb - levelDb) * (1f - 1f / ratio) + makeupDb

    companion object {
        val VOICE = Compressor(thresholdDb = -20f, ratio = 4f, attackMs = 5f, releaseMs = 100f, makeupDb = 6f)
        val GENTLE = Compressor(thresholdDb = -14f, ratio = 2f, attackMs = 20f, releaseMs = 200f, makeupDb = 2f)
        val STRONG = Compressor(thresholdDb = -28f, ratio = 8f, attackMs = 2f, releaseMs = 80f, makeupDb = 10f)
    }
}

/**
 * Atenuación automática de la pista mientras suena la pista [triggerTrackId] (una voz sobre la
 * música). Se decide por los clips audibles de esa pista, no por su nivel: baja [amountDb] desde
 * [attackMs] antes de cada tramo y vuelve en [releaseMs] después.
 */
@Serializable
data class Ducking(
    val triggerTrackId: String,
    val amountDb: Float = -12f,
    val attackMs: Float = 250f,
    val releaseMs: Float = 500f,
) {
    init {
        require(amountDb in -40f..0f) { "Atenuación fuera de rango" }
        require(attackMs in 0f..2000f && releaseMs in 0f..4000f) { "Tiempos fuera de rango" }
    }
}

/** Bus maestro: ganancia final y limitador de picos sin anticipación, para no recortar. */
@Serializable
data class MasterBus(
    val gainDb: Float = 0f,
    val limiter: Boolean = true,
    val ceilingDb: Float = -1f,
) {
    init {
        require(gainDb in -24f..12f) { "Ganancia maestra fuera de rango" }
        require(ceilingDb in -12f..0f) { "Techo fuera de rango" }
    }

    companion object {
        val DEFAULT = MasterBus()
    }
}

fun dbToGain(db: Float): Float = 10f.pow(db / 20f)

fun gainToDb(gain: Float): Float = if (gain <= 0f) Float.NEGATIVE_INFINITY else 20f * log10(gain)

/**
 * Factor de la atenuación automática en tiempo de proyecto: 1 fuera de los tramos de la pista que
 * la dispara, [Ducking.amountDb] dentro y rampas lineales en dB de [Ducking.attackMs] antes y
 * [Ducking.releaseMs] después. Los tramos que se tocan se unen.
 */
class DuckingEnvelope(
    intervals: List<LongRange>,
    private val ducking: Ducking,
) {
    private val attackUs = (ducking.attackMs * 1000).toLong()
    private val releaseUs = (ducking.releaseMs * 1000).toLong()
    val intervals: List<LongRange> = merge(intervals)

    fun gainAt(projectUs: Long): Float = dbToGain(ducking.amountDb * depthAt(projectUs))

    /** Profundidad de 0 (sin atenuar) a 1 (atenuación completa). */
    fun depthAt(projectUs: Long): Float {
        var depth = 0f
        for (range in intervals) {
            val d = when {
                projectUs in range -> 1f
                projectUs < range.first -> if (attackUs > 0 && range.first - projectUs < attackUs) 1f - (range.first - projectUs).toFloat() / attackUs else 0f
                else -> if (releaseUs > 0 && projectUs - range.last < releaseUs) 1f - (projectUs - range.last).toFloat() / releaseUs else 0f
            }
            if (d > depth) depth = d
            if (depth >= 1f) break
        }
        return depth
    }

    private fun merge(ranges: List<LongRange>): List<LongRange> {
        val sorted = ranges.filter { !it.isEmpty() }.sortedBy { it.first }
        val out = mutableListOf<LongRange>()
        for (r in sorted) {
            val last = out.lastOrNull()
            if (last != null && r.first <= last.last + 1) out[out.lastIndex] = last.first..maxOf(last.last, r.last) else out += r
        }
        return out
    }

    companion object {
        /** Tramos audibles de la pista que dispara la atenuación, o vacío si no suena. */
        fun of(project: Project, ducking: Ducking): DuckingEnvelope {
            val trigger = project.tracks.firstOrNull { it.id == ducking.triggerTrackId }
            val ranges = if (trigger == null || !project.trackHasAudibleAudio(trigger)) emptyList() else
                trigger.clips.filter { project.clipHasSound(it) }.map { it.timelineStartUs until it.timelineEndUs }
            return DuckingEnvelope(ranges, ducking)
        }
    }
}
