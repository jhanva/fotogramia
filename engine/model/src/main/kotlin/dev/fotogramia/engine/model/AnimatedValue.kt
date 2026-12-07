package dev.fotogramia.engine.model

import kotlinx.serialization.Serializable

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

    companion object {
        fun of(value: Float) = AnimatedValue(constant = value)
    }
}
