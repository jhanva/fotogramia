package dev.fotogramia.engine.timeline

import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType

/** Tramo de un carril: un clip o un hueco, en tiempo de proyecto. */
sealed interface LaneSegment {
    val startUs: Long
    val durationUs: Long

    data class Gap(override val startUs: Long, override val durationUs: Long) : LaneSegment
    data class ClipSegment(val clip: Clip) : LaneSegment {
        override val startUs: Long get() = clip.timelineStartUs
        override val durationUs: Long get() = clip.timelineDurationUs
    }
}

/**
 * Reparto de una pista de video en dos carriles para poder solapar clips en las transiciones.
 *
 * Un clip cambia de carril solo cuando entra con transición: así cada transición ocurre entre
 * carriles distintos y el compositor solo varía la opacidad del carril superior (índice 0,
 * primario y dibujado encima). Un proyecto sin transiciones queda en un único carril sin huecos,
 * que se compila como una sola secuencia (PoC 1: el preview de varias secuencias deja de
 * entregar cuadros tras un salto, ver docs/RESEARCH.md). Con dos carriles, ambos cubren toda la
 * duración con huecos porque el primario fija los tiempos de salida.
 */
class LaneLayout private constructor(
    val top: List<LaneSegment>,
    val bottom: List<LaneSegment>,
    private val topClips: List<Clip>,
    private val bottomClips: List<Clip>,
    private val orderedClips: List<Clip>,
) {

    /** Opacidad de un carril: el superior según [topAlphaAt]; el inferior, opaco solo donde tiene clip. */
    fun laneAlphaAt(lane: Lane, projectUs: Long): Float = when (lane) {
        Lane.TOP -> topAlphaAt(projectUs)
        Lane.BOTTOM -> if (bottomClips.any { it.containsProjectTime(projectUs) }) 1f else 0f
    }


    /**
     * Opacidad del carril superior en [projectUs]: 0 en sus huecos, rampa en los fundidos
     * encadenados y 1 en el resto. Las cortinillas no usan opacidad sino una máscara.
     */
    fun topAlphaAt(projectUs: Long): Float {
        val clip = topClips.firstOrNull { it.containsProjectTime(projectUs) } ?: return 0f
        val index = orderedClips.indexOf(clip)
        val incoming = clip.transitionIn
        if (incoming != null && incoming.type == TransitionType.CROSSFADE &&
            projectUs < clip.timelineStartUs + incoming.durationUs
        ) {
            return progress(incoming, projectUs - clip.timelineStartUs)
        }
        val next = orderedClips.getOrNull(index + 1)
        val outgoing = next?.transitionIn
        if (outgoing != null && outgoing.type == TransitionType.CROSSFADE && projectUs >= next.timelineStartUs) {
            return 1f - progress(outgoing, projectUs - next.timelineStartUs)
        }
        return 1f
    }

    /** `false` si todos los clips caben en el carril superior (no hay transiciones). */
    val needsSecondLane: Boolean get() = topClips.size < orderedClips.size

    /** Clips del carril superior: se usan para colocar las máscaras de cortinilla. */
    fun isOnTopLane(clip: Clip): Boolean = clip in topClips

    fun nextClip(clip: Clip): Clip? = orderedClips.getOrNull(orderedClips.indexOf(clip) + 1)

    private fun progress(transition: Transition, elapsedUs: Long): Float =
        transition.easing.ease(elapsedUs.toFloat() / transition.durationUs)

    companion object {
        fun of(clips: List<Clip>, totalDurationUs: Long): LaneLayout {
            val ordered = clips.sortedBy { it.timelineStartUs }
            val topClips = mutableListOf<Clip>()
            val bottomClips = mutableListOf<Clip>()
            var onTop = true
            ordered.forEachIndexed { index, clip ->
                if (index > 0 && clip.transitionIn != null) onTop = !onTop
                if (onTop) topClips += clip else bottomClips += clip
            }
            return LaneLayout(
                top = fill(topClips, totalDurationUs),
                bottom = fill(bottomClips, totalDurationUs),
                topClips = topClips,
                bottomClips = bottomClips,
                orderedClips = ordered,
            )
        }

        private fun fill(clips: List<Clip>, totalDurationUs: Long): List<LaneSegment> {
            val segments = mutableListOf<LaneSegment>()
            var cursor = 0L
            for (clip in clips) {
                require(clip.timelineStartUs >= cursor) { "Clips solapados en el mismo carril: ${clip.id}" }
                if (clip.timelineStartUs > cursor) segments += LaneSegment.Gap(cursor, clip.timelineStartUs - cursor)
                segments += LaneSegment.ClipSegment(clip)
                cursor = clip.timelineEndUs
            }
            if (totalDurationUs > cursor) segments += LaneSegment.Gap(cursor, totalDurationUs - cursor)
            return segments
        }
    }
}

enum class Lane { TOP, BOTTOM }
