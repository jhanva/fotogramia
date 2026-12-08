package dev.fotogramia.engine.model

import kotlinx.serialization.Serializable
import kotlin.math.abs

/**
 * Keyframe de una propiedad escalar. [timeUs] es tiempo relativo del clip. La
 * [interpolation] describe el tramo que empieza en este keyframe.
 */
@Serializable
data class Keyframe(
    val timeUs: Long,
    val value: Float,
    val interpolation: Interpolation = Interpolation.Linear,
)

/**
 * Valor animable: constante si no tiene keyframes, o interpolado entre ellos. Antes del primer
 * keyframe y después del último se mantiene el valor extremo.
 */
@Serializable
data class AnimatedValue(
    val constant: Float = 0f,
    val keyframes: List<Keyframe> = emptyList(),
) {
    init {
        require(keyframes.zipWithNext().all { (a, b) -> a.timeUs < b.timeUs }) {
            "Los keyframes deben estar ordenados por tiempo y sin repetir"
        }
    }

    val isAnimated: Boolean get() = keyframes.isNotEmpty()

    /** Siempre vale cero (sin keyframes distintos de cero). */
    val isZero: Boolean get() = if (keyframes.isEmpty()) constant == 0f else keyframes.all { it.value == 0f }

    /** Siempre vale uno: la ganancia unidad. */
    val isOne: Boolean get() = if (keyframes.isEmpty()) constant == 1f else keyframes.all { it.value == 1f }

    /** El valor constante y todos los keyframes están en [min, max]. */
    fun inRange(min: Float, max: Float): Boolean =
        if (keyframes.isEmpty()) constant in min..max else keyframes.all { it.value in min..max }

    fun valueAt(clipTimeUs: Long): Float {
        if (keyframes.isEmpty()) return constant
        val first = keyframes.first()
        if (clipTimeUs <= first.timeUs) return first.value
        val last = keyframes.last()
        if (clipTimeUs >= last.timeUs) return last.value
        val index = keyframes.indexOfLast { it.timeUs <= clipTimeUs }
        val a = keyframes[index]
        val b = keyframes[index + 1]
        val progress = (clipTimeUs - a.timeUs).toFloat() / (b.timeUs - a.timeUs).toFloat()
        val eased = a.interpolation.ease(progress)
        return a.value + (b.value - a.value) * eased
    }

    /** Keyframe a menos de [toleranceUs] de [timeUs], o `null`. */
    fun keyframeAt(timeUs: Long, toleranceUs: Long = KEYFRAME_TOLERANCE_US): Keyframe? =
        keyframes.firstOrNull { abs(it.timeUs - timeUs) <= toleranceUs }

    /**
     * Fija el valor en [timeUs] (ADR-0016): sin keyframes cambia la constante; con keyframes crea
     * o actualiza el de ese instante, así editar un valor animado no borra la animación.
     */
    fun withValueAt(timeUs: Long, value: Float): AnimatedValue =
        if (keyframes.isEmpty()) copy(constant = value) else upsert(timeUs, value)

    /** Añade un keyframe en [timeUs] con el valor que la curva ya tiene ahí. */
    fun withKeyframeAt(timeUs: Long): AnimatedValue = upsert(timeUs, valueAt(timeUs))

    /** Quita el keyframe de [timeUs]; si era el último, el valor queda constante. */
    fun withoutKeyframeAt(timeUs: Long): AnimatedValue {
        val target = keyframeAt(timeUs) ?: return this
        val rest = keyframes - target
        return if (rest.isEmpty()) AnimatedValue(constant = target.value) else copy(keyframes = rest)
    }

    /** Cambia la curva del tramo que empieza en el keyframe de [timeUs]. */
    fun withInterpolationAt(timeUs: Long, interpolation: Interpolation): AnimatedValue {
        val target = keyframeAt(timeUs) ?: return this
        return copy(keyframes = keyframes.map { if (it === target) it.copy(interpolation = interpolation) else it })
    }

    /** Corre todos los keyframes [deltaUs]; los que quedan fuera del clip siguen dando forma a la curva. */
    fun shifted(deltaUs: Long): AnimatedValue =
        if (deltaUs == 0L || keyframes.isEmpty()) this else copy(keyframes = keyframes.map { it.copy(timeUs = it.timeUs + deltaUs) })

    /** Multiplica los tiempos por [factor], para que la animación siga al contenido al cambiar la velocidad. */
    fun scaledTime(factor: Double): AnimatedValue {
        if (factor == 1.0 || keyframes.isEmpty()) return this
        val scaled = keyframes.map { it.copy(timeUs = Math.round(it.timeUs * factor)) }
        // El redondeo puede juntar dos keyframes muy próximos; se queda el primero.
        return copy(keyframes = scaled.distinctBy { it.timeUs })
    }

    /** Valor constante igual al de [timeUs]. */
    fun frozenAt(timeUs: Long): AnimatedValue = AnimatedValue(constant = valueAt(timeUs))

    private fun upsert(timeUs: Long, value: Float): AnimatedValue {
        val existing = keyframeAt(timeUs)
        if (existing != null) {
            return copy(keyframes = keyframes.map { if (it === existing) it.copy(value = value) else it })
        }
        // El tramo nuevo hereda la curva del tramo que se parte.
        val previous = keyframes.lastOrNull { it.timeUs < timeUs }
        val inserted = Keyframe(timeUs, value, previous?.interpolation ?: Interpolation.Linear)
        return copy(keyframes = (keyframes + inserted).sortedBy { it.timeUs })
    }

    companion object {
        /** Medio cuadro a 30 fps: dos keyframes más cercanos se tratan como el mismo. */
        const val KEYFRAME_TOLERANCE_US = 16_666L

        fun of(value: Float) = AnimatedValue(constant = value)
    }
}
