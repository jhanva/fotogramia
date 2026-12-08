package dev.fotogramia.engine.model.edit

import dev.fotogramia.engine.model.BlendMode
import dev.fotogramia.engine.model.EffectInstance
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.ValidationError
import dev.fotogramia.engine.model.edit.MainTrack.updateClip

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
