package dev.fotogramia.engine.model

import kotlinx.serialization.Serializable
import kotlin.math.roundToLong

/**
 * Segmento de un medio colocado en la timeline.
 *
 * [sourceStartUs] y [sourceDurationUs] están en tiempo de fuente; [timelineStartUs] en tiempo
 * de proyecto. Con [speed] distinta de 1 la duración en la timeline es
 * `sourceDurationUs / speed`.
 */
@Serializable
data class Clip(
    val id: String,
    val mediaId: String,
    val timelineStartUs: Long,
    val sourceStartUs: Long,
    val sourceDurationUs: Long,
    val speed: Double = 1.0,
    val volume: Float = 1f,
    val effects: List<EffectInstance> = emptyList(),
    /** Transición con el clip anterior de la misma pista; exige solapamiento real. */
    val transitionIn: Transition? = null,
) {
    init {
        require(timelineStartUs >= 0) { "El clip no puede empezar antes de cero" }
        require(sourceStartUs >= 0) { "El inicio en la fuente no puede ser negativo" }
        require(sourceDurationUs > 0) { "La duración en la fuente debe ser positiva" }
        require(speed > 0.0 && speed.isFinite()) { "La velocidad debe ser positiva" }
    }

    val timelineDurationUs: Long
        get() = (sourceDurationUs / speed).roundToLong()

    val timelineEndUs: Long
        get() = timelineStartUs + timelineDurationUs

    val sourceEndUs: Long
        get() = sourceStartUs + sourceDurationUs

    fun containsProjectTime(projectUs: Long): Boolean = projectUs in timelineStartUs until timelineEndUs

    /** Tiempo de proyecto a tiempo relativo del clip. */
    fun toClipTime(projectUs: Long): Long = projectUs - timelineStartUs

    /** Tiempo de proyecto a tiempo de fuente, aplicando la velocidad. */
    fun toSourceTime(projectUs: Long): Long =
        sourceStartUs + (toClipTime(projectUs) * speed).roundToLong()
}

@Serializable
enum class TransitionType { CROSSFADE, WIPE_LEFT }

@Serializable
data class Transition(
    val type: TransitionType,
    val durationUs: Long,
    val easing: Interpolation = Interpolation.Linear,
) {
    init {
        require(durationUs > 0) { "La transición debe durar más de cero" }
    }
}

/** Efecto aplicado a un clip. Los parámetros pueden animarse con keyframes. */
@Serializable
data class EffectInstance(
    val effectId: String,
    val params: Map<String, AnimatedValue> = emptyMap(),
)
