package dev.fotogramia.engine.model.edit

import dev.fotogramia.engine.model.BlendMode
import dev.fotogramia.engine.model.EffectInstance
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.ValidationError
import dev.fotogramia.engine.model.edit.MainTrack.updateClip
import dev.fotogramia.engine.model.withFilter

/**
 * Sustituye la lista de efectos de un clip, en orden de aplicación (ADR-0017). Se rechaza si algún
 * efecto no es válido para el clip, en lugar de guardarlo y fallar al compilar.
 */
data class SetEffects(
    val clipId: String,
    val effects: List<EffectInstance>,
    override val label: String = "Efectos",
) : EditCommand {
    override fun apply(project: Project): Project {
        val updated = project.updateClip(clipId) { it.copy(effects = effects) }
        val invalid = ProjectValidator.validate(updated).filterIsInstance<ValidationError.InvalidEffect>().firstOrNull { it.clipId == clipId }
        if (invalid != null) throw EditException("El efecto ${invalid.effectId} no es válido para este clip")
        if (ProjectValidator.validate(updated).any { it is ValidationError.BlendNotAllowed && it.clipId == clipId }) {
            throw EditException("Una imagen con fusión no admite efectos")
        }
        return updated
    }
}

/** Cambia el modo de fusión de una imagen en una pista libre (ADR-0017). */
data class SetBlendMode(val clipId: String, val mode: BlendMode) : EditCommand {
    override val label = "Fusión"

    override fun apply(project: Project): Project {
        val updated = project.updateClip(clipId) { it.copy(blendMode = mode) }
        if (ProjectValidator.validate(updated).any { it is ValidationError.BlendNotAllowed && it.clipId == clipId }) {
            throw EditException("La fusión solo se aplica a imágenes de una pista de capas, sin efectos, máscara ni clave")
        }
        return updated
    }
}

/**
 * Pone [filter] (o lo quita si es `null`) en todos los clips de video e imagen que admiten
 * efectos: pistas de video, sin texto y sin fusión (ADR-0025). Es un solo paso de deshacer.
 */
data class ApplyFilterToAll(val filter: EffectInstance?) : EditCommand {
    override val label = if (filter == null) "Quitar filtros" else "Filtro en todos"

    override fun apply(project: Project): Project {
        val updated = project.copy(
            tracks = project.tracks.map { track ->
                if (track.kind != TrackKind.VIDEO) return@map track
                track.copy(
                    clips = track.clips.map { clip ->
                        if (clip.text != null || clip.blendMode != BlendMode.NORMAL) clip else clip.copy(effects = clip.effects.withFilter(filter))
                    },
                )
            },
        )
        val before = ProjectValidator.validate(project).filterIsInstance<ValidationError.InvalidEffect>().toSet()
        if (ProjectValidator.validate(updated).any { it is ValidationError.InvalidEffect && it !in before }) throw EditException("El filtro no es válido")
        return updated
    }
}
