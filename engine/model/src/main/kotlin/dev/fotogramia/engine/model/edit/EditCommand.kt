package dev.fotogramia.engine.model.edit

import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.edit.MainTrack.MIN_CLIP_DURATION_US
import dev.fotogramia.engine.model.edit.MainTrack.trackOf
import dev.fotogramia.engine.model.edit.MainTrack.updateClip
import dev.fotogramia.engine.model.edit.MainTrack.updateTrack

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
                // Las partes van en orden de reproducción; en un clip invertido la primera es el
                // final del tramo de fuente (ADR-0015).
                val sourceOffset = clip.sourceOffsetAt(offsetUs).coerceIn(1, clip.sourceDurationUs - 1)
                val fraction = sourceOffset.toFloat() / clip.sourceDurationUs
                val rest = clip.sourceDurationUs - sourceOffset
                val first = clip.copy(
                    sourceStartUs = if (clip.reversed) clip.sourceStartUs + rest else clip.sourceStartUs,
                    sourceDurationUs = sourceOffset,
                    speedRamp = clip.speedRamp?.slice(0f, fraction),
                    fadeOutUs = 0,
                    // Como los fundidos: la entrada del texto queda en la primera parte y la salida en la segunda.
                    text = clip.text?.copy(animationOut = null),
                )
                // Los keyframes son tiempo de clip: la segunda parte los ve corridos (ADR-0016).
                val second = clip.copy(
                    id = newClipId,
                    timelineStartUs = clip.timelineStartUs + first.timelineDurationUs,
                    fadeInUs = 0,
                    text = clip.text?.copy(animationIn = null),
                    sourceStartUs = if (clip.reversed) clip.sourceStartUs else clip.sourceStartUs + sourceOffset,
                    sourceDurationUs = rest,
                    speedRamp = clip.speedRamp?.slice(fraction, 1f),
                    transitionIn = null,
                ).animationShifted(-first.timelineDurationUs)
                clips.take(index) + first + second + clips.drop(index + 1)
            }
        }
    }

    /**
     * Recorta los extremos de un clip en tiempo de fuente. Para videos el rango debe quedar dentro
     * del medio; las imágenes pueden alargarse libremente.
     */
    data class Trim(
        val clipId: String,
        val sourceStartUs: Long,
        val sourceDurationUs: Long,
        /** Solo pistas libres: inicio explícito, para imágenes y texto recortados por la izquierda. */
        val timelineStartUs: Long? = null,
    ) : EditCommand {
        override val label = "Recortar"

        override fun apply(project: Project): Project {
            val track = project.trackOf(clipId)
            val clip = track.clips.first { it.id == clipId }
            val media = project.mediaById(clip.mediaId)
            if (media == null && clip.text == null) throw EditException("Medio faltante: ${clip.mediaId}")
            if (sourceStartUs < 0 || sourceDurationUs <= 0) throw EditException("Recorte fuera de rango")
            val resized = clip.copy(sourceStartUs = sourceStartUs, sourceDurationUs = sourceDurationUs)
            if (resized.timelineDurationUs < MIN_CLIP_DURATION_US) throw EditException("Recorte fuera de rango")
            if (media != null && media.kind != MediaKind.IMAGE && sourceStartUs + sourceDurationUs > media.durationUs) {
                throw EditException("El recorte supera la duración del medio")
            }
            // En una pista libre el extremo que no se recorta queda quieto en la timeline. Se
            // recorta el inicio de la reproducción si cambia el inicio de la fuente (o su final en
            // un clip invertido).
            val playbackStartMoved = if (clip.reversed) resized.sourceEndUs != clip.sourceEndUs else sourceStartUs != clip.sourceStartUs
            val start = when {
                project.isMainTrack(track.id) -> clip.timelineStartUs
                timelineStartUs != null -> timelineStartUs
                playbackStartMoved -> clip.timelineEndUs - resized.timelineDurationUs
                else -> clip.timelineStartUs
            }
            if (start < 0) throw EditException("Recorte fuera de rango")
            // Si se recorta el inicio de la reproducción, la animación sigue pegada al contenido.
            val keyShift = if (playbackStartMoved) resized.timelineDurationUs - clip.timelineDurationUs else 0L
            return project.updateClip(clipId) {
                val trimmed = it.copy(
                    timelineStartUs = start,
                    sourceStartUs = sourceStartUs,
                    sourceDurationUs = sourceDurationUs,
                ).animationShifted(keyShift)
                trimmed.copy(fadeInUs = minOf(it.fadeInUs, trimmed.timelineDurationUs / 2), fadeOutUs = minOf(it.fadeOutUs, trimmed.timelineDurationUs / 2))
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

    /**
     * Copia un clip justo después del original. En una pista libre la copia va tras el último
     * clip de la pista para no solapar, y sin ancla para que no vuelva junto al original.
     */
    data class Duplicate(val clipId: String, val newClipId: String) : EditCommand {
        override val label = "Duplicar"

        override fun apply(project: Project): Project {
            val track = project.trackOf(clipId)
            val main = project.isMainTrack(track.id)
            return project.updateTrack(track.id) { clips ->
                val index = clips.indexOfFirst { it.id == clipId }
                val start = if (main) 0L else clips.maxOf { it.timelineEndUs }
                val copy = clips[index].copy(id = newClipId, transitionIn = null, timelineStartUs = start, anchor = null)
                clips.take(index + 1) + copy + clips.drop(index + 1)
            }
        }
    }

    /** Mueve un clip a otra posición de la pista principal. */
    data class Move(val clipId: String, val toIndex: Int) : EditCommand {
        override val label = "Mover"

        override fun apply(project: Project): Project {
            val track = project.trackOf(clipId)
            if (!project.isMainTrack(track.id)) throw EditException("En una pista libre se mueve por tiempo")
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
                val continuous = if (first.reversed) second.sourceEndUs == first.sourceStartUs else first.sourceEndUs == second.sourceStartUs
                val joinable = first.mediaId == second.mediaId && continuous && first.reversed == second.reversed &&
                    first.speed == second.speed && (first.speedRamp == null) == (second.speedRamp == null) &&
                    first.keepPitch == second.keepPitch && second.transitionIn == null &&
                    // Tras dividir, la segunda parte tiene la animación corrida (ADR-0016).
                    second.animationShifted(first.timelineDurationUs).let {
                        it.transform == first.transform && it.effects == first.effects && it.volume == first.volume
                    } &&
                    first.mask == second.mask && first.key == second.key
                if (!joinable) throw EditException("Solo se unen partes continuas del mismo medio")
                val total = first.sourceDurationUs + second.sourceDurationUs
                val ramp = first.speedRamp?.concat(second.speedRamp!!, first.sourceDurationUs.toFloat() / total)
                val merged = first.copy(
                    sourceStartUs = if (first.reversed) second.sourceStartUs else first.sourceStartUs,
                    sourceDurationUs = total,
                    speedRamp = ramp,
                    fadeOutUs = second.fadeOutUs,
                )
                clips.take(index) + merged + clips.drop(index + 2)
            }
        }
    }

    /** Pone o quita la transición de entrada de un clip. */
    data class SetTransition(val clipId: String, val transition: Transition?) : EditCommand {
        override val label = if (transition == null) "Quitar transición" else "Transición"

        override fun apply(project: Project): Project {
            val track = project.trackOf(clipId)
            if (!project.isMainTrack(track.id)) throw EditException("Solo la pista principal admite transiciones")
            val index = track.clips.indexOfFirst { it.id == clipId }
            if (transition != null) {
                val previous = track.clips.getOrNull(index - 1) ?: throw EditException("El primer clip no admite transición")
                val clip = track.clips[index]
                if (transition.durationUs >= previous.timelineDurationUs || transition.durationUs >= clip.timelineDurationUs) {
                    throw EditException("La transición es más larga que uno de los clips")
                }
                val previousIn = previous.transitionIn?.durationUs ?: 0L
                val nextIn = track.clips.getOrNull(index + 1)?.transitionIn?.durationUs ?: 0L
                if (transition.durationUs + previousIn > previous.timelineDurationUs ||
                    transition.durationUs + nextIn > clip.timelineDurationUs
                ) {
                    throw EditException("La transición se solaparía con otra")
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

        override fun apply(project: Project): Project {
            if (!project.isMainTrack(trackId)) throw EditException("Solo la pista principal admite transiciones")
            return applyToMain(project)
        }

        private fun applyToMain(project: Project): Project = project.updateTrack(trackId) { clips ->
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
