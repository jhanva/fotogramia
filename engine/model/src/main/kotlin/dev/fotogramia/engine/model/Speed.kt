package dev.fotogramia.engine.model

import kotlinx.serialization.Serializable
import kotlin.math.floor

/** Punto de una rampa: [position] relativa al tramo en orden de reproducción (0 a 1) y velocidad. */
@Serializable
data class SpeedPoint(val position: Float, val speed: Float)

/**
 * Curva de velocidad de un clip (ADR-0015). Los puntos se unen en línea recta, así dividir la
 * curva en dos y volver a unirla reproduce la misma forma.
 */
@Serializable
data class SpeedRamp(val points: List<SpeedPoint>) {
    init {
        require(points.size >= 2) { "Una rampa necesita al menos dos puntos" }
        require(points.first().position == 0f && points.last().position == 1f) { "La rampa debe cubrir todo el clip" }
        require(points.zipWithNext().all { (a, b) -> b.position > a.position }) { "Las posiciones deben crecer" }
        require(points.all { it.speed in MIN_SPEED..MAX_SPEED }) { "Velocidad de rampa fuera de rango" }
    }

    fun speedAt(position: Float): Float {
        val p = position.coerceIn(0f, 1f)
        val index = points.indexOfLast { it.position <= p }.coerceAtMost(points.size - 2)
        val a = points[index]
        val b = points[index + 1]
        val t = (p - a.position) / (b.position - a.position)
        return a.speed + (b.speed - a.speed) * t
    }

    /** Parte de la curva entre [from] y [to], reescalada a 0..1. */
    fun slice(from: Float, to: Float): SpeedRamp {
        require(to > from) { "Tramo vacío" }
        val inner = points.filter { it.position > from && it.position < to }
        val all = listOf(SpeedPoint(from, speedAt(from))) + inner + SpeedPoint(to, speedAt(to))
        return SpeedRamp(all.map { SpeedPoint(((it.position - from) / (to - from)).coerceIn(0f, 1f), it.speed) }.normalized())
    }

    /** Une esta curva (fracción [share] del total) con [next]: inversa de [slice]. */
    fun concat(next: SpeedRamp, share: Float): SpeedRamp {
        val first = points.map { SpeedPoint(it.position * share, it.speed) }
        val second = next.points.map { SpeedPoint(share + it.position * (1f - share), it.speed) }
        return SpeedRamp((first + second.drop(1)).normalized())
    }

    companion object {
        const val MIN_SPEED = 0.1f
        const val MAX_SPEED = 10f

        /** Rampas predefinidas, en el orden del panel. */
        val PRESETS: Map<String, SpeedRamp> = linkedMapOf(
            "Montaje" to of(0f to 1f, 0.3f to 3f, 0.7f to 3f, 1f to 1f),
            "Héroe" to of(0f to 2f, 0.4f to 2f, 0.5f to 0.3f, 0.6f to 2f, 1f to 2f),
            "Bala" to of(0f to 1.5f, 0.35f to 0.2f, 0.65f to 0.2f, 1f to 1.5f),
            "Acelerar" to of(0f to 0.5f, 1f to 4f),
            "Frenar" to of(0f to 4f, 1f to 0.5f),
        )

        fun of(vararg points: Pair<Float, Float>): SpeedRamp = SpeedRamp(points.map { SpeedPoint(it.first, it.second) })

        /** Quita puntos con la misma posición (pueden aparecer al cortar sobre un punto). */
        private fun List<SpeedPoint>.normalized(): List<SpeedPoint> =
            fold(mutableListOf()) { acc, point ->
                if (acc.isNotEmpty() && point.position <= acc.last().position) {
                    if (point.position == 1f) acc[acc.size - 1] = point
                } else {
                    acc += point
                }
                acc
            }
    }
}

/**
 * Relación entre el tiempo de un clip y su fuente (ADR-0015). Una velocidad constante es un solo
 * escalón; una rampa se discretiza en escalones de [STEP_US] de fuente. Los mismos escalones van a
 * Media3 como `SpeedProvider`, y la duración se calcula con su fórmula (suma en coma flotante con
 * la velocidad en `float`, redondeada hacia abajo), así timeline, vista previa y export coinciden.
 *
 * Los desplazamientos de fuente cuentan en orden de reproducción desde el inicio del tramo; en un
 * clip invertido el primero es el final del tramo.
 */
class SpeedMap(val sourceDurationUs: Long, constantSpeed: Double, ramp: SpeedRamp?) {

    /** Inicio de cada escalón en la fuente; el último termina en [sourceDurationUs]. */
    private val starts: LongArray
    private val speeds: FloatArray

    /** Tiempo de clip acumulado al inicio de cada escalón, sin redondear. */
    private val clipStarts: DoubleArray
    private val totalClipUs: Double

    init {
        require(sourceDurationUs > 0)
        if (ramp == null) {
            starts = longArrayOf(0)
            speeds = floatArrayOf(constantSpeed.toFloat())
        } else {
            val count = ((sourceDurationUs + STEP_US - 1) / STEP_US).toInt()
            starts = LongArray(count) { it * STEP_US }
            speeds = FloatArray(count) { i ->
                val end = minOf(sourceDurationUs, (i + 1) * STEP_US)
                ramp.speedAt(((starts[i] + end) / 2.0 / sourceDurationUs).toFloat())
            }
        }
        clipStarts = DoubleArray(starts.size)
        var acc = 0.0
        for (i in starts.indices) {
            clipStarts[i] = acc
            acc += (endOf(i) - starts[i]) / speeds[i].toDouble()
        }
        totalClipUs = acc
    }

    private fun endOf(index: Int): Long = if (index + 1 < starts.size) starts[index + 1] else sourceDurationUs

    val isConstant: Boolean get() = starts.size == 1

    /** Duración en la timeline, igual que `SpeedProviderUtil.getDurationAfterSpeedProviderApplied`. */
    val timelineDurationUs: Long get() = floor(totalClipUs).toLong()

    /** Duración en la timeline del tramo de fuente entre [fromUs] y [toUs] (en orden de reproducción). */
    fun clipDurationOf(fromUs: Long, toUs: Long): Long {
        var acc = 0.0
        stepsBetween(fromUs, toUs).forEach { (start, end, speed) -> acc += (end - start) / speed.toDouble() }
        return floor(acc).toLong()
    }

    /** Desplazamiento de fuente que se muestra en el tiempo de clip [clipUs]. */
    fun sourceOffsetAt(clipUs: Long): Long {
        if (clipUs <= 0) return 0
        if (clipUs >= totalClipUs) return sourceDurationUs
        var index = clipStarts.binarySearch(clipUs.toDouble()).let { if (it >= 0) it else -it - 2 }
        index = index.coerceIn(0, starts.size - 1)
        val offset = starts[index] + (clipUs - clipStarts[index]) * speeds[index]
        return offset.toLong().coerceIn(starts[index], endOf(index))
    }

    /** Tiempo de clip en que se muestra el desplazamiento de fuente [sourceUs]. */
    fun clipTimeAt(sourceUs: Long): Long {
        if (sourceUs <= 0) return 0
        if (sourceUs >= sourceDurationUs) return timelineDurationUs
        var index = starts.binarySearch(sourceUs).let { if (it >= 0) it else -it - 2 }
        index = index.coerceIn(0, starts.size - 1)
        return floor(clipStarts[index] + (sourceUs - starts[index]) / speeds[index].toDouble()).toLong()
    }

    /** Velocidad en el desplazamiento de fuente [sourceUs]. */
    fun speedAtSource(sourceUs: Long): Float {
        val index = starts.binarySearch(sourceUs.coerceIn(0, sourceDurationUs - 1)).let { if (it >= 0) it else -it - 2 }
        return speeds[index.coerceIn(0, starts.size - 1)]
    }

    /**
     * Escalones entre [fromUs] y [toUs], recortados a ese tramo, como (inicio, fin, velocidad) en
     * desplazamientos de fuente. Es lo que el compilador entrega a Media3, relativo a [fromUs].
     */
    fun stepsBetween(fromUs: Long, toUs: Long): List<Triple<Long, Long, Float>> {
        val from = fromUs.coerceIn(0, sourceDurationUs)
        val to = toUs.coerceIn(from, sourceDurationUs)
        if (to == from) return emptyList()
        return starts.indices.mapNotNull { i ->
            val start = maxOf(starts[i], from)
            val end = minOf(endOf(i), to)
            if (end > start) Triple(start, end, speeds[i]) else null
        }
    }

    companion object {
        /** Un cuadro de fuente a 30 fps. */
        const val STEP_US = 33_333L
    }
}
