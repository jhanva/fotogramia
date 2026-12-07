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
                t.durationUs < prev.timelineDurationUs && t.durationUs < original.timelineDurationUs
            }
            val start = cursor - (transition?.durationUs ?: 0L)
            val placed = original.copy(timelineStartUs = start, transitionIn = transition)
            cursor = placed.timelineEndUs
            previous = placed
            placed
        }
    }

    fun Project.updateTrack(trackId: String, transform: (List<Clip>) -> List<Clip>): Project {
        val track = tracks.firstOrNull { it.id == trackId } ?: throw EditException("Pista inexistente: $trackId")
        if (track.locked) throw EditException("La pista está bloqueada")
        val updated: Track = track.copy(clips = relayout(transform(track.clips)))
        return copy(tracks = tracks.map { if (it.id == trackId) updated else it })
    }

    fun Project.trackOf(clipId: String): Track =
        tracks.firstOrNull { track -> track.clips.any { it.id == clipId } }
            ?: throw EditException("Clip inexistente: $clipId")
}

class EditException(message: String) : IllegalArgumentException(message)
