package dev.fotogramia.engine.model

/** Errores estructurales que impiden previsualizar o exportar un proyecto. */
sealed interface ValidationError {
    data class MissingMedia(val clipId: String, val mediaId: String) : ValidationError
    data class SourceOutOfRange(val clipId: String) : ValidationError
    data class UnexpectedOverlap(val trackId: String, val clipId: String) : ValidationError
    data class TransitionWithoutOverlap(val clipId: String) : ValidationError
    data class DuplicateId(val id: String) : ValidationError

    /** El tipo de medio o de contenido no corresponde a la pista (por ejemplo, audio en una pista de video). */
    data class WrongContent(val trackId: String, val clipId: String) : ValidationError

    /** Solo la pista principal admite transiciones (ADR-0013). */
    data class TransitionOutsideMainTrack(val clipId: String) : ValidationError

    data class FadesTooLong(val clipId: String) : ValidationError

    /** Las transiciones de entrada y de salida de un clip no pueden solaparse (ADR-0014). */
    data class TransitionsOverlap(val clipId: String) : ValidationError

    /** Velocidad o reversa en un clip que no las admite: imagen, texto, o reversa sin video (ADR-0015). */
    data class SpeedNotAllowed(val clipId: String) : ValidationError

    /**
     * Efecto desconocido, en un clip que no lo admite (texto o audio), LUT sin tabla o parámetro no
     * animable con keyframes (ADR-0017). También un filtro con receta desconocida, parámetros
     * ajenos, intensidad fuera de 0 a 1 o repetido en el clip (ADR-0025).
     */
    data class InvalidEffect(val clipId: String, val effectId: String) : ValidationError

    /** Modo de fusión fuera de una imagen de pista libre, o junto a efectos, máscara o clave (ADR-0017). */
    data class BlendNotAllowed(val clipId: String) : ValidationError
}

object ProjectValidator {

    fun validate(project: Project): List<ValidationError> {
        val errors = mutableListOf<ValidationError>()
        val ids = project.media.map { it.id } + project.tracks.flatMap { t -> listOf(t.id) + t.clips.map { it.id } }
        ids.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.forEach {
            errors += ValidationError.DuplicateId(it)
        }
        val mainId = project.mainTrack?.id
        for (track in project.tracks) {
            val sorted = track.clips.sortedBy { it.timelineStartUs }
            for (clip in sorted) {
                errors += contentErrors(project, track, clip)
                errors += effectErrors(track, clip)
                if (clip.blendMode != BlendMode.NORMAL && !blendable(project, track, clip, mainId)) errors += ValidationError.BlendNotAllowed(clip.id)
                if (clip.fadeInUs + clip.fadeOutUs > clip.timelineDurationUs) errors += ValidationError.FadesTooLong(clip.id)
                if (track.id != mainId && clip.transitionIn != null) errors += ValidationError.TransitionOutsideMainTrack(clip.id)
            }
            for ((previous, current) in sorted.zipWithNext()) {
                val overlapUs = previous.timelineEndUs - current.timelineStartUs
                val transition = current.transitionIn
                when {
                    transition != null && overlapUs != transition.durationUs ->
                        errors += ValidationError.TransitionWithoutOverlap(current.id)
                    transition == null && overlapUs > 0 ->
                        errors += ValidationError.UnexpectedOverlap(track.id, current.id)
                }
            }
            sorted.forEachIndexed { index, clip ->
                val incoming = clip.transitionIn?.durationUs ?: 0L
                val outgoing = sorted.getOrNull(index + 1)?.transitionIn?.durationUs ?: 0L
                if (incoming + outgoing > clip.timelineDurationUs) errors += ValidationError.TransitionsOverlap(clip.id)
            }
            sorted.firstOrNull()?.transitionIn?.let { errors += ValidationError.TransitionWithoutOverlap(sorted.first().id) }
        }
        return errors.distinct()
    }

    private fun contentErrors(project: Project, track: Track, clip: Clip): List<ValidationError> {
        if (track.kind != TrackKind.VIDEO && (clip.mask != null || clip.key != null)) {
            return listOf(ValidationError.WrongContent(track.id, clip.id))
        }
        val retimed = !clip.isNormalSpeed || clip.reversed
        if (track.kind == TrackKind.TEXT) {
            val valid = clip.text != null && clip.mediaId.isEmpty()
            return listOfNotNull(
                ValidationError.WrongContent(track.id, clip.id).takeUnless { valid },
                ValidationError.SpeedNotAllowed(clip.id).takeIf { retimed },
            )
        }
        if (clip.text != null) return listOf(ValidationError.WrongContent(track.id, clip.id))
        val media = project.mediaById(clip.mediaId) ?: return listOf(ValidationError.MissingMedia(clip.id, clip.mediaId))
        val fits = when (track.kind) {
            TrackKind.VIDEO -> media.kind != MediaKind.AUDIO
            TrackKind.AUDIO -> media.kind == MediaKind.AUDIO || (media.kind == MediaKind.VIDEO && media.hasAudio)
            TrackKind.TEXT -> false
        }
        return buildList {
            if (!fits) add(ValidationError.WrongContent(track.id, clip.id))
            if (media.kind != MediaKind.IMAGE && clip.sourceEndUs > media.durationUs) add(ValidationError.SourceOutOfRange(clip.id))
            if ((retimed && media.kind == MediaKind.IMAGE) || (clip.reversed && media.kind != MediaKind.VIDEO)) {
                add(ValidationError.SpeedNotAllowed(clip.id))
            }
        }
    }

    private fun effectErrors(track: Track, clip: Clip): List<ValidationError> = clip.effects.mapNotNull { effect ->
        val allowed = track.kind == TrackKind.VIDEO && clip.text == null
        if (effect.isFilter) {
            val valid = allowed && FilterCatalog.preset(effect.resource) != null &&
                effect.params.keys.all { it == FilterCatalog.INTENSITY } && effect.filterIntensity.inRange(0f, 1f) &&
                clip.effects.count { it.isFilter } == 1
            return@mapNotNull ValidationError.InvalidEffect(clip.id, effect.effectId).takeUnless { valid }
        }
        val manifest = EffectCatalog.manifest(effect.effectId)
        val valid = manifest != null && allowed &&
            (effect.effectId != EffectCatalog.LUT || effect.resource.isNotEmpty()) &&
            effect.params.all { (id, value) -> manifest.param(id)?.let { it.animatable || !value.isAnimated } == true }
        ValidationError.InvalidEffect(clip.id, effect.effectId).takeUnless { valid }
    }

    /** La fusión se dibuja aparte sobre el resultado: solo imágenes de pistas libres, sin efectos ni recortes de color. */
    private fun blendable(project: Project, track: Track, clip: Clip, mainId: String?): Boolean =
        track.kind == TrackKind.VIDEO && track.id != mainId && project.mediaById(clip.mediaId)?.kind == MediaKind.IMAGE &&
            clip.effects.isEmpty() && clip.mask == null && clip.key == null
}
