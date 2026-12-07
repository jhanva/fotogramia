package dev.fotogramia.engine.model.edit

import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.edit.MainTrack.MIN_CLIP_DURATION_US
import dev.fotogramia.engine.model.edit.MainTrack.trackOf
import dev.fotogramia.engine.model.edit.MainTrack.updateTrack
import kotlin.math.roundToLong

/**
 * Operación de edición con nombre. Es una función pura del proyecto: el historial guarda las
 * instantáneas inmutables antes y después (ADR-0012). Los identificadores nuevos los aporta
 * quien crea el comando, para que aplicar sea determinista.
 */
sealed interface EditCommand {
    val label: String
    fun apply(project: Project): Project

    /** Registra medios nuevos y añade un clip por medio al final de la pista o tras [afterClipId]. */
    data class InsertMedia(
        val trackId: String,
        val media: List<MediaRef>,
        val clipIds: List<String>,
        val afterClipId: String? = null,
        val imageDurationUs: Long = DEFAULT_IMAGE_DURATION_US,
    ) : EditCommand {
        override val label = "Añadir medios"

        override fun apply(project: Project): Project {
            require(media.size == clipIds.size) { "Cada medio necesita un identificador de clip" }
            val known = project.media.map { it.id }.toSet()
            val withMedia = project.copy(media = project.media + media.filterNot { it.id in known })
            val newClips = media.zip(clipIds) { ref, id ->
                val duration = if (ref.kind == MediaKind.IMAGE) imageDurationUs else ref.durationUs
                if (duration <= 0) throw EditException("El medio no tiene duración válida: ${ref.id}")
                Clip(id = id, mediaId = ref.id, timelineStartUs = 0, sourceStartUs = 0, sourceDurationUs = duration)
            }
            return withMedia.updateTrack(trackId) { clips ->
                val index = afterClipId?.let { id -> clips.indexOfFirst { it.id == id } + 1 } ?: clips.size
                clips.take(index) + newClips + clips.drop(index)
            }
        }
    }

    /** Divide un clip en [atProjectUs]; la segunda parte recibe [newClipId]. */
    data class Split(val clipId: String, val atProjectUs: Long, val newClipId: String) : EditCommand {
        override val label = "Dividir"

        override fun apply(project: Project): Project {
            val track = project.trackOf(clipId)
            return project.updateTrack(track.id) { clips ->
                val index = clips.indexOfFirst { it.id == clipId }
                val clip = clips[index]
                val offsetUs = atProjectUs - clip.timelineStartUs
                if (offsetUs < MIN_CLIP_DURATION_US || clip.timelineDurationUs - offsetUs < MIN_CLIP_DURATION_US) {
                    throw EditException("El punto de corte está demasiado cerca de un extremo")
                }
                val sourceOffset = (offsetUs * clip.speed).roundToLong()
                val first = clip.copy(sourceDurationUs = sourceOffset)
                val second = clip.copy(
                    id = newClipId,
                    sourceStartUs = clip.sourceStartUs + sourceOffset,
                    sourceDurationUs = clip.sourceDurationUs - sourceOffset,
                    transitionIn = null,
                )
                clips.take(index) + first + second + clips.drop(index + 1)
            }
        }
    }

    /**
     * Recorta los extremos de un clip en tiempo de fuente. Para videos el rango debe quedar dentro
     * del medio; las imágenes pueden alargarse libremente.
     */
    data class Trim(val clipId: String, val sourceStartUs: Long, val sourceDurationUs: Long) : EditCommand {
        override val label = "Recortar"

        override fun apply(project: Project): Project {
            val track = project.trackOf(clipId)
            val clip = track.clips.first { it.id == clipId }
            val media = project.mediaById(clip.mediaId) ?: throw EditException("Medio faltante: ${clip.mediaId}")
            if (sourceStartUs < 0 || (sourceDurationUs / clip.speed) < MIN_CLIP_DURATION_US) {
                throw EditException("Recorte fuera de rango")
            }
            if (media.kind != MediaKind.IMAGE && sourceStartUs + sourceDurationUs > media.durationUs) {
                throw EditException("El recorte supera la duración del medio")
            }
            return project.updateTrack(track.id) { clips ->
                clips.map { if (it.id == clipId) it.copy(sourceStartUs = sourceStartUs, sourceDurationUs = sourceDurationUs) else it }
            }
        }
    }

    /** Borra un clip y cierra el hueco (ripple). */
    data class Delete(val clipId: String) : EditCommand {
        override val label = "Borrar"

        override fun apply(project: Project): Project {
            val track = project.trackOf(clipId)
            return project.updateTrack(track.id) { clips -> clips.filterNot { it.id == clipId } }
        }
    }

    /** Copia un clip justo después del original. */
    data class Duplicate(val clipId: String, val newClipId: String) : EditCommand {
        override val label = "Duplicar"

        override fun apply(project: Project): Project {
            val track = project.trackOf(clipId)
            return project.updateTrack(track.id) { clips ->
                val index = clips.indexOfFirst { it.id == clipId }
                val copy = clips[index].copy(id = newClipId, transitionIn = null)
                clips.take(index + 1) + copy + clips.drop(index + 1)
            }
        }
    }

    /** Mueve un clip a otra posición de la misma pista. */
    data class Move(val clipId: String, val toIndex: Int) : EditCommand {
        override val label = "Mover"

        override fun apply(project: Project): Project {
            val track = project.trackOf(clipId)
            return project.updateTrack(track.id) { clips ->
                val clip = clips.first { it.id == clipId }
                val rest = clips.filterNot { it.id == clipId }
                val target = toIndex.coerceIn(0, rest.size)
                rest.take(target) + clip.copy(transitionIn = null) + rest.drop(target)
            }
        }
    }

    /**
     * Une dos clips consecutivos del mismo medio cuyo rango de fuente es continuo, como deshacer
     * una división. Se rechaza si no son unibles en lugar de inventar un resultado.
     */
    data class Join(val firstClipId: String, val secondClipId: String) : EditCommand {
        override val label = "Unir"

        override fun apply(project: Project): Project {
            val track = project.trackOf(firstClipId)
            return project.updateTrack(track.id) { clips ->
                val index = clips.indexOfFirst { it.id == firstClipId }
                val first = clips[index]
                val second = clips.getOrNull(index + 1)
                if (second == null || second.id != secondClipId) throw EditException("Los clips no son consecutivos")
                val joinable = first.mediaId == second.mediaId && first.sourceEndUs == second.sourceStartUs &&
                    first.speed == second.speed && second.transitionIn == null && second.effects == first.effects
                if (!joinable) throw EditException("Solo se unen partes continuas del mismo medio")
                val merged = first.copy(sourceDurationUs = first.sourceDurationUs + second.sourceDurationUs)
                clips.take(index) + merged + clips.drop(index + 2)
            }
        }
    }

    /** Pone o quita la transición de entrada de un clip. */
    data class SetTransition(val clipId: String, val transition: Transition?) : EditCommand {
        override val label = if (transition == null) "Quitar transición" else "Transición"

        override fun apply(project: Project): Project {
            val track = project.trackOf(clipId)
            val index = track.clips.indexOfFirst { it.id == clipId }
            if (transition != null) {
                val previous = track.clips.getOrNull(index - 1) ?: throw EditException("El primer clip no admite transición")
                val clip = track.clips[index]
                if (transition.durationUs >= previous.timelineDurationUs || transition.durationUs >= clip.timelineDurationUs) {
                    throw EditException("La transición es más larga que uno de los clips")
                }
            }
            return project.updateTrack(track.id) { clips ->
                clips.map { if (it.id == clipId) it.copy(transitionIn = transition) else it }
            }
        }
    }

    /**
     * Pone la misma transición en todas las uniones de la pista (o las quita con null). Cada una
     * se acorta a la mitad del clip más corto de su unión, para que las transiciones de entrada y
     * de salida de un clip no se solapen; las uniones donde no cabe un cuadro quedan sin transición.
     */
    data class ApplyTransitionToAll(val trackId: String, val transition: Transition?) : EditCommand {
        override val label = if (transition == null) "Quitar transiciones" else "Transición en todos"

        override fun apply(project: Project): Project = project.updateTrack(trackId) { clips ->
            clips.mapIndexed { index, clip ->
                val previous = clips.getOrNull(index - 1)
                if (previous == null || transition == null) return@mapIndexed clip.copy(transitionIn = null)
                val fits = minOf(previous.timelineDurationUs, clip.timelineDurationUs) / 2
                clip.copy(transitionIn = if (fits < MIN_CLIP_DURATION_US) null else transition.copy(durationUs = minOf(transition.durationUs, fits)))
            }
        }
    }

    /** Silencia o activa el audio de una pista entera. */
    data class SetTrackMuted(val trackId: String, val muted: Boolean) : EditCommand {
        override val label = if (muted) "Silenciar pista" else "Activar audio de la pista"

        override fun apply(project: Project): Project {
            if (project.tracks.none { it.id == trackId }) throw EditException("Pista inexistente: $trackId")
            return project.copy(tracks = project.tracks.map { if (it.id == trackId) it.copy(muted = muted) else it })
        }
    }

    /**
     * Relocaliza un medio faltante: cambia la URI y los metadatos de [mediaId] sin tocar los clips.
     * El nuevo medio debe ser de la misma clase y cubrir todos los rangos que usan los clips.
     */
    data class ReplaceMedia(val mediaId: String, val replacement: MediaRef) : EditCommand {
        override val label = "Reemplazar medio"

        override fun apply(project: Project): Project {
            val current = project.mediaById(mediaId) ?: throw EditException("Medio inexistente: $mediaId")
            if (replacement.kind != current.kind) throw EditException("El reemplazo debe ser del mismo tipo de medio")
            if (current.kind != MediaKind.IMAGE) {
                val neededUs = project.tracks.flatMap { it.clips }.filter { it.mediaId == mediaId }.maxOfOrNull { it.sourceEndUs } ?: 0L
                if (replacement.durationUs < neededUs) throw EditException("El reemplazo es más corto que lo que usan los clips")
            }
            val updated = replacement.copy(id = mediaId)
            return project.copy(media = project.media.map { if (it.id == mediaId) updated else it })
        }
    }

    companion object {
        const val DEFAULT_IMAGE_DURATION_US = 3_000_000L
    }
}
