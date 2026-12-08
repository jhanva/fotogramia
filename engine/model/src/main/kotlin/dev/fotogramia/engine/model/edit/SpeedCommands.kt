package dev.fotogramia.engine.model.edit

import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.SpeedRamp
import dev.fotogramia.engine.model.edit.MainTrack.MIN_CLIP_DURATION_US
import dev.fotogramia.engine.model.edit.MainTrack.trackOf
import dev.fotogramia.engine.model.edit.MainTrack.updateClip
import dev.fotogramia.engine.model.edit.MainTrack.updateTrack

/** Comandos de tiempo del bloque A de la Fase 3 (ADR-0015). */

/**
 * Cambia la velocidad constante, la curva y el tono de un clip de video o de audio. En la pista
 * principal los clips siguientes se reacomodan; en una libre se rechaza si el clip pasa a solapar.
 */
data class SetSpeed(
    val clipId: String,
    val speed: Double,
    val ramp: SpeedRamp?,
    val keepPitch: Boolean,
) : EditCommand {
    override val label = "Velocidad"

    override fun apply(project: Project): Project {
        if (speed !in SpeedRamp.MIN_SPEED.toDouble()..SpeedRamp.MAX_SPEED.toDouble()) throw EditException("Velocidad fuera de rango")
        val clip = project.trackOf(clipId).clips.first { it.id == clipId }
        requireTimeable(project, clip)
        return project.updateClip(clipId) {
            val resized = it.copy(speed = speed, speedRamp = ramp, keepPitch = keepPitch)
            // La animación se estira con el contenido (ADR-0016).
            val factor = resized.timelineDurationUs.toDouble() / it.timelineDurationUs
            val retimed = resized.mapAnimation { value -> value.scaledTime(factor) }
            if (retimed.timelineDurationUs < MIN_CLIP_DURATION_US) throw EditException("El clip quedaría demasiado corto")
            retimed.copy(
                fadeInUs = minOf(it.fadeInUs, retimed.timelineDurationUs / 2),
                fadeOutUs = minOf(it.fadeOutUs, retimed.timelineDurationUs / 2),
            )
        }
    }
}

/**
 * Reproduce un clip de video al revés. El proxy invertido lo prepara el editor antes y lo registra
 * en el medio con [reversedUri] en el mismo paso, así deshacer quita las dos cosas.
 */
data class SetReversed(val clipId: String, val reversed: Boolean, val reversedUri: String? = null) : EditCommand {
    override val label = "Reversa"

    override fun apply(project: Project): Project {
        val clip = project.trackOf(clipId).clips.first { it.id == clipId }
        val media = project.mediaById(clip.mediaId)
        if (media?.kind != MediaKind.VIDEO) throw EditException("Solo los videos se invierten")
        val withProxy = if (reversedUri == null) project else project.copy(media = project.media.map { if (it.id == media.id) it.copy(reversedUri = reversedUri) else it })
        return withProxy.updateClip(clipId) { it.copy(reversed = reversed) }
    }
}

/**
 * Congela el cuadro de [atProjectUs]: divide el clip y pone entre las dos partes un clip de la
 * imagen [frame] (ya extraída por el editor) de [durationUs]. Cerca de un extremo no divide y
 * pone la imagen antes o después del clip. En una pista libre lo que sigue se desplaza.
 */
data class FreezeFrame(
    val clipId: String,
    val atProjectUs: Long,
    val frame: MediaRef,
    val freezeClipId: String,
    val secondClipId: String,
    val durationUs: Long = DEFAULT_FREEZE_US,
) : EditCommand {
    override val label = "Congelar"

    override fun apply(project: Project): Project {
        if (frame.kind != MediaKind.IMAGE) throw EditException("El cuadro congelado debe ser una imagen")
        if (durationUs < MIN_CLIP_DURATION_US) throw EditException("Duración demasiado corta")
        val track = project.trackOf(clipId)
        val clip = track.clips.first { it.id == clipId }
        if (project.mediaById(clip.mediaId)?.kind != MediaKind.VIDEO) throw EditException("Solo se congelan cuadros de video")
        val offset = atProjectUs - clip.timelineStartUs
        if (offset !in 0..clip.timelineDurationUs) throw EditException("El cabezal no está sobre el clip")
        val withMedia = project.copy(media = project.media + frame)

        val split = offset >= MIN_CLIP_DURATION_US && clip.timelineDurationUs - offset >= MIN_CLIP_DURATION_US
        val divided = if (split) EditCommand.Split(clipId, atProjectUs, secondClipId).apply(withMedia) else withMedia
        val placeAfter = if (split) true else offset >= clip.timelineDurationUs / 2
        val main = project.isMainTrack(track.id)

        return divided.updateTrack(track.id) { clips ->
            val anchor = clips.indexOfFirst { it.id == clipId }
            val first = clips[anchor]
            val freezeStart = if (placeAfter) first.timelineEndUs else first.timelineStartUs
            val freeze = Clip(
                id = freezeClipId,
                mediaId = frame.id,
                timelineStartUs = freezeStart,
                sourceStartUs = 0,
                sourceDurationUs = durationUs,
                transform = clip.transform.frozenAt(offset),
                effects = clip.effects.map { e -> e.mapAnimated { it.frozenAt(offset) } },
                mask = clip.mask,
                key = clip.key,
            )
            val insertAt = if (placeAfter) anchor + 1 else anchor
            val shifted = if (main) {
                clips
            } else {
                // Lo que queda desde el punto de inserción se corre la duración del congelado.
                clips.mapIndexed { i, c -> if (i >= insertAt) c.copy(timelineStartUs = c.timelineStartUs + durationUs) else c }
            }
            shifted.take(insertAt) + freeze + shifted.drop(insertAt)
        }
    }

    companion object {
        const val DEFAULT_FREEZE_US = 3_000_000L
    }
}

private fun requireTimeable(project: Project, clip: Clip) {
    val kind = project.mediaById(clip.mediaId)?.kind
    if (clip.text != null || kind == null || kind == MediaKind.IMAGE) {
        throw EditException("Solo los videos y los audios cambian de velocidad")
    }
}
