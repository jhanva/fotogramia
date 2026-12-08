package dev.fotogramia.engine.timeline

import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType

/** Tramo de un carril: una parte de un clip o un hueco, en tiempo de proyecto. */
sealed interface LaneSegment {
    val startUs: Long
    val durationUs: Long

    data class Gap(override val startUs: Long, override val durationUs: Long) : LaneSegment

    /**
     * Parte de [clip] entre [startUs] y [endUs]. El cuerpo empieza con el clip; la cola es el
     * tramo final que se solapa con el clip siguiente durante su transición de entrada.
     */
    data class Part(val clip: Clip, override val startUs: Long, val endUs: Long) : LaneSegment {
        override val durationUs: Long get() = endUs - startUs
        val isTail: Boolean get() = startUs > clip.timelineStartUs

        /** Desplazamiento de la parte dentro del clip, para recortar la fuente. */
        val offsetInClipUs: Long get() = startUs - clip.timelineStartUs

        fun contains(projectUs: Long): Boolean = projectUs in startUs until endUs
    }
}

/**
 * Reparto de una pista de video en dos carriles para poder solapar clips en las transiciones
 * (ADR-0014).
 *
 * El carril superior lleva el cuerpo de cada clip, desde su inicio hasta que empieza la
 * transición con el siguiente; el inferior lleva solo las colas, el tramo final de un clip que se
 * solapa con el entrante. Así, durante cualquier transición el clip entrante está encima y el
 * saliente debajo, y solo el carril superior decide qué se ve: Media3 no empareja los cuadros de
 * dos entradas del compositor con exactitud (desfases de unos cuadros medidos en el S23), y una
 * transición que dependiera de que ambos carriles coincidan dejaría franjas vacías.
 *
 * Un proyecto sin transiciones queda en un único carril, que se compila como una sola secuencia
 * (PoC 1). Con dos carriles, ambos cubren toda la duración con huecos.
 */
class LaneLayout private constructor(
    val top: List<LaneSegment>,
    val bottom: List<LaneSegment>,
    private val orderedClips: List<Clip>,
) {

    private val topParts = top.filterIsInstance<LaneSegment.Part>()
    private val bottomParts = bottom.filterIsInstance<LaneSegment.Part>()

    /** Opacidad de un carril: el superior según [topAlphaAt]; el inferior, opaco donde tiene cola. */
    fun laneAlphaAt(lane: Lane, projectUs: Long): Float = when (lane) {
        Lane.TOP -> topAlphaAt(projectUs)
        Lane.BOTTOM -> if (bottomParts.any { it.contains(projectUs) }) 1f else 0f
    }

    /**
     * Opacidad del carril superior en [projectUs]: 0 en sus huecos, rampa durante un fundido de
     * entrada y 1 en el resto. El resto de transiciones usa `TransitionEffect` en el clip entrante.
     */
    fun topAlphaAt(projectUs: Long): Float {
        val part = topParts.firstOrNull { it.contains(projectUs) } ?: return 0f
        val incoming = part.clip.transitionIn
        if (incoming != null && incoming.type == TransitionType.CROSSFADE &&
            projectUs < part.clip.timelineStartUs + incoming.durationUs
        ) {
            return progress(incoming, projectUs - part.clip.timelineStartUs)
        }
        return 1f
    }

    /** `false` si ningún clip tiene cola (no hay transiciones). */
    val needsSecondLane: Boolean get() = bottomParts.isNotEmpty()

    fun nextClip(clip: Clip): Clip? = orderedClips.getOrNull(orderedClips.indexOf(clip) + 1)

    private fun progress(transition: Transition, elapsedUs: Long): Float =
        transition.easing.ease(elapsedUs.toFloat() / transition.durationUs)

    companion object {
        fun of(clips: List<Clip>, totalDurationUs: Long): LaneLayout {
            val ordered = clips.sortedBy { it.timelineStartUs }
            val bodies = mutableListOf<LaneSegment.Part>()
            val tails = mutableListOf<LaneSegment.Part>()
            ordered.forEachIndexed { index, clip ->
                val next = ordered.getOrNull(index + 1)
                val bodyEnd = if (next?.transitionIn != null) next.timelineStartUs else clip.timelineEndUs
                require(bodyEnd > clip.timelineStartUs) { "El clip ${clip.id} no tiene cuerpo propio" }
                bodies += LaneSegment.Part(clip, clip.timelineStartUs, bodyEnd)
                if (bodyEnd < clip.timelineEndUs) tails += LaneSegment.Part(clip, bodyEnd, clip.timelineEndUs)
            }
            return LaneLayout(
                top = fill(bodies, totalDurationUs),
                bottom = fill(tails, totalDurationUs),
                orderedClips = ordered,
            )
        }

        private fun fill(parts: List<LaneSegment.Part>, totalDurationUs: Long): List<LaneSegment> {
            val segments = mutableListOf<LaneSegment>()
            var cursor = 0L
            for (part in parts) {
                require(part.startUs >= cursor) { "Partes solapadas en el mismo carril: ${part.clip.id}" }
                if (part.startUs > cursor) segments += LaneSegment.Gap(cursor, part.startUs - cursor)
                segments += part
                cursor = part.endUs
            }
            if (totalDurationUs > cursor) segments += LaneSegment.Gap(cursor, totalDurationUs - cursor)
            return segments
        }
    }
}

enum class Lane { TOP, BOTTOM }
