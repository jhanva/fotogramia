package dev.fotogramia.engine.model.edit

import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track

/**
 * Reglas de la pista principal magnética: los clips van uno tras otro, sin huecos, y solo se
 * solapan durante una transición. Cada edición deja la pista normalizada con [relayout].
 */
object MainTrack {

    /** Duración mínima de un clip tras recortar o dividir: un cuadro a 30 fps. */
    const val MIN_CLIP_DURATION_US = 33_334L

    /**
     * Recalcula las posiciones: cada clip empieza donde termina el anterior menos la duración de
     * su transición de entrada. Elimina transiciones que ya no caben (el primer clip, o clips
     * más cortos que la transición).
     */
    fun relayout(clips: List<Clip>): List<Clip> {
        var cursor = 0L
        var previous: Clip? = null
        return clips.map { original ->
            val transition = original.transitionIn?.takeIf { t ->
                val prev = previous ?: return@takeIf false
                // Las ventanas de entrada y salida de un clip no pueden solaparse (ADR-0014).
                val previousIn = prev.transitionIn?.durationUs ?: 0L
                t.durationUs < prev.timelineDurationUs && t.durationUs + previousIn <= prev.timelineDurationUs &&
                    t.durationUs < original.timelineDurationUs
            }
            val start = cursor - (transition?.durationUs ?: 0L)
            val placed = original.copy(timelineStartUs = start, transitionIn = transition)
            cursor = placed.timelineEndUs
            previous = placed
            placed
        }
    }

    /**
     * Aplica [transform] a los clips de una pista. La principal se reacomoda con [relayout]; las
     * libres (ADR-0013) conservan las posiciones, se ordenan, no pueden solaparse y desaparecen
     * al quedar vacías, salvo las creadas a mano (ADR-0027).
     */
    fun Project.updateTrack(trackId: String, transform: (List<Clip>) -> List<Clip>): Project {
        val track = tracks.firstOrNull { it.id == trackId } ?: throw EditException("Pista inexistente: $trackId")
        if (track.locked) throw EditException("La pista está bloqueada")
        if (isMainTrack(trackId)) {
            val updated: Track = track.copy(clips = relayout(transform(track.clips)))
            return copy(tracks = tracks.map { if (it.id == trackId) updated else it })
        }
        val clips = FreeTrack.arrange(transform(track.clips))
        if (clips.isEmpty() && !track.manual) return copy(tracks = tracks.filterNot { it.id == trackId })
        return copy(tracks = tracks.map { if (it.id == trackId) track.copy(clips = clips) else it })
    }

    /** Sustituye un clip de cualquier pista por el resultado de [change]. */
    fun Project.updateClip(clipId: String, change: (Clip) -> Clip): Project {
        val track = trackOf(clipId)
        return updateTrack(track.id) { clips -> clips.map { if (it.id == clipId) change(it) else it } }
    }

    fun Project.trackOf(clipId: String): Track =
        tracks.firstOrNull { track -> track.clips.any { it.id == clipId } }
            ?: throw EditException("Clip inexistente: $clipId")
}

class EditException(message: String) : IllegalArgumentException(message)

/** Reglas de las pistas libres: superposiciones, texto y audio (ADR-0013). */
object FreeTrack {

    /** Ordena por inicio y rechaza solapes: en una pista libre cada instante tiene un solo clip. */
    fun arrange(clips: List<Clip>): List<Clip> {
        val sorted = clips.sortedBy { it.timelineStartUs }
        sorted.zipWithNext().firstOrNull { (a, b) -> a.timelineEndUs > b.timelineStartUs }?.let { (_, b) ->
            throw EditException("El clip se solapa con otro de la misma pista: ${b.id}")
        }
        return sorted
    }

    /** `true` si un clip de [startUs] a [endUs] cabe en la pista sin solapar a nadie salvo a [ignoreClipId]. */
    fun fits(track: Track, startUs: Long, endUs: Long, ignoreClipId: String? = null): Boolean =
        track.clips.none { it.id != ignoreClipId && it.timelineStartUs < endUs && startUs < it.timelineEndUs }
}
