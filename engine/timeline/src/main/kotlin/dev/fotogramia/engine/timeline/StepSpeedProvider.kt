package dev.fotogramia.engine.timeline

import androidx.media3.common.C
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi

/**
 * Velocidad escalonada para Media3 a partir de los escalones de `SpeedMap` (ADR-0015). Cada
 * escalón es (inicio, fin, velocidad) en microsegundos desde el inicio del tramo recortado, que
 * es la base de tiempo con la que Media3 consulta al proveedor.
 */
@UnstableApi
class StepSpeedProvider(steps: List<Triple<Long, Long, Float>>) : SpeedProvider {

    private val starts = LongArray(steps.size) { steps[it].first }
    private val speeds = FloatArray(steps.size) { steps[it].third }

    init {
        require(steps.isNotEmpty()) { "Sin escalones de velocidad" }
        require(starts[0] == 0L) { "El primer escalón debe empezar en cero" }
    }

    private fun indexOf(timeUs: Long): Int =
        starts.binarySearch(timeUs.coerceAtLeast(0)).let { if (it >= 0) it else -it - 2 }.coerceIn(0, starts.size - 1)

    override fun getSpeed(timeUs: Long): Float = speeds[indexOf(timeUs)]

    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long {
        val next = indexOf(timeUs) + 1
        return if (next < starts.size) starts[next] else C.TIME_UNSET
    }

    override fun equals(other: Any?): Boolean =
        other is StepSpeedProvider && starts.contentEquals(other.starts) && speeds.contentEquals(other.speeds)

    override fun hashCode(): Int = 31 * starts.contentHashCode() + speeds.contentHashCode()
}
