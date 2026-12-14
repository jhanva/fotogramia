package dev.fotogramia.engine.model.edit

import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.BlendMode
import dev.fotogramia.engine.model.Background
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipAnchor
import dev.fotogramia.engine.model.ClipKey
import dev.fotogramia.engine.model.ClipMask
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.TextTemplate
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.edit.MainTrack.MIN_CLIP_DURATION_US
import dev.fotogramia.engine.model.edit.MainTrack.trackOf
import dev.fotogramia.engine.model.edit.MainTrack.updateClip
import dev.fotogramia.engine.model.edit.MainTrack.updateTrack

/**
 * Comandos de capas (ADR-0013): pistas libres de superposición, texto y audio, transformaciones,
 * audio por clip, fondo y lienzo.
 */

/**
 * Coloca [clip] en [startUs] sobre la primera pista libre de [kind] donde quepa; si no cabe en
 * ninguna crea la pista [newTrackId]. Las superposiciones de video nuevas quedan encima de las
 * existentes. [media] se registra si aún no está en el proyecto.
 */
data class AddToLayer(
    val kind: TrackKind,
    val clip: Clip,
    val newTrackId: String,
    val media: MediaRef? = null,
) : EditCommand {
    override val label = when (kind) {
        TrackKind.VIDEO -> "Añadir superposición"
        TrackKind.AUDIO -> "Añadir audio"
        TrackKind.TEXT -> "Añadir texto"
    }

    override fun apply(project: Project): Project {
        if (clip.transitionIn != null) throw EditException("Las pistas libres no admiten transiciones")
        val known = project.media.map { it.id }.toSet()
        val withMedia = if (media == null || media.id in known) project else project.copy(media = project.media + media)
        val mainId = withMedia.mainTrack?.id
        val target = withMedia.tracks.firstOrNull { track ->
            track.kind == kind && track.id != mainId && !track.locked &&
                FreeTrack.fits(track, clip.timelineStartUs, clip.timelineEndUs)
        }
        if (target != null) return withMedia.updateTrack(target.id) { it + clip }
        if (withMedia.tracks.any { it.id == newTrackId }) throw EditException("La pista ya existe: $newTrackId")
        return withMedia.copy(tracks = withMedia.tracks + Track(newTrackId, kind, listOf(clip)))
    }

    companion object {
        /** Clip de texto de [durationUs] que empieza en [startUs]. */
        fun text(clipId: String, newTrackId: String, startUs: Long, durationUs: Long, spec: TextSpec) = AddToLayer(
            kind = TrackKind.TEXT,
            clip = Clip(clipId, mediaId = "", timelineStartUs = startUs, sourceStartUs = 0, sourceDurationUs = durationUs, text = spec),
            newTrackId = newTrackId,
        )

        /** Medio completo (o [imageDurationUs] para imágenes) en [startUs]. */
        fun media(
            kind: TrackKind,
            media: MediaRef,
            clipId: String,
            newTrackId: String,
            startUs: Long,
            imageDurationUs: Long = EditCommand.DEFAULT_IMAGE_DURATION_US,
            transform: ClipTransform = ClipTransform.IDENTITY,
        ): AddToLayer {
            val duration = if (media.kind == MediaKind.IMAGE) imageDurationUs else media.durationUs
            if (duration <= 0) throw EditException("El medio no tiene duración válida: ${media.id}")
            val clip = Clip(clipId, media.id, startUs, 0, duration, transform = transform)
            return AddToLayer(kind, clip, newTrackId, media)
        }
    }
}

/**
 * Mueve un clip de una pista libre a [startUs], opcionalmente a otra pista libre del mismo tipo.
 * Se rechaza si se solapa en el destino. Un clip anclado sigue anclado con el desfase nuevo
 * (ADR-0024).
 */
data class MoveInTime(val clipId: String, val startUs: Long, val toTrackId: String? = null) : EditCommand {
    override val label = "Mover"

    override fun apply(project: Project): Project {
        if (startUs < 0) throw EditException("El clip no puede empezar antes de cero")
        val source = project.trackOf(clipId)
        if (project.isMainTrack(source.id)) throw EditException("En la pista principal se mueve por orden")
        val moved = source.clips.first { it.id == clipId }.copy(timelineStartUs = startUs)
        val clip = Anchors.anchorOf(project, moved)?.let { anchor ->
            moved.copy(anchor = moved.anchor?.copy(offsetUs = startUs - Anchors.syncStartUs(moved, anchor)))
        } ?: moved
        val destinationId = toTrackId ?: source.id
        if (destinationId == source.id) return project.updateClip(clipId) { clip }
        val destination = project.tracks.firstOrNull { it.id == destinationId } ?: throw EditException("Pista inexistente: $destinationId")
        if (destination.kind != source.kind || project.isMainTrack(destinationId)) {
            throw EditException("Solo se mueve a otra pista libre del mismo tipo")
        }
        return project.updateTrack(destinationId) { it + clip }.updateTrack(source.id) { clips -> clips.filterNot { it.id == clipId } }
    }
}

/** Fija transformaciones de varios clips en un solo paso (por ejemplo, pantalla dividida). */
data class SetTransforms(val transforms: Map<String, ClipTransform>, override val label: String = "Transformar") : EditCommand {
    override fun apply(project: Project): Project =
        transforms.entries.fold(project) { current, (clipId, transform) ->
            current.updateClip(clipId) { it.copy(transform = transform) }
        }
}

/** Volumen y fundidos de audio de un clip. Los fundidos no pueden sumar más que el clip. */
data class SetClipAudio(val clipId: String, val volume: AnimatedValue, val fadeInUs: Long, val fadeOutUs: Long) : EditCommand {
    override val label = "Audio del clip"

    override fun apply(project: Project): Project = project.updateClip(clipId) { clip ->
        if (!volume.inRange(0f, Clip.MAX_VOLUME)) throw EditException("Volumen fuera de rango")
        if (fadeInUs < 0 || fadeOutUs < 0 || fadeInUs + fadeOutUs > clip.timelineDurationUs) {
            throw EditException("Los fundidos no caben en el clip")
        }
        clip.copy(volume = volume, fadeInUs = fadeInUs, fadeOutUs = fadeOutUs)
    }
}

/**
 * Separa el sonido de un clip de video (ADR-0024): el clip queda mudo y su audio pasa a un clip
 * nuevo [newClipId] en la primera pista de audio donde quepa (o en la pista nueva [newTrackId]),
 * con el mismo tramo de fuente, velocidad, reversa, volumen y fundidos. El clip de audio queda
 * anclado al de video: lo acompaña cuando la pista principal se reacomoda, pero se edita, se mueve
 * y se borra por su cuenta.
 */
data class DetachAudio(val clipId: String, val newClipId: String, val newTrackId: String) : EditCommand {
    override val label = "Separar audio"

    override fun apply(project: Project): Project {
        val track = project.trackOf(clipId)
        val clip = track.clips.first { it.id == clipId }
        val media = project.mediaById(clip.mediaId) ?: throw EditException("Medio inexistente: ${clip.mediaId}")
        if (track.kind != TrackKind.VIDEO || media.kind != MediaKind.VIDEO) {
            throw EditException("Solo se separa el audio de un clip de video")
        }
        if (!media.hasAudio) throw EditException("El video no tiene audio")
        if (clip.volume.isZero) throw EditException("El clip no tiene sonido que separar")
        val audio = Clip(
            id = newClipId,
            mediaId = clip.mediaId,
            timelineStartUs = clip.timelineStartUs,
            sourceStartUs = clip.sourceStartUs,
            sourceDurationUs = clip.sourceDurationUs,
            speed = clip.speed,
            volume = clip.volume,
            fadeInUs = clip.fadeInUs,
            fadeOutUs = clip.fadeOutUs,
            speedRamp = clip.speedRamp,
            keepPitch = clip.keepPitch,
            reversed = clip.reversed,
            anchor = ClipAnchor(clipId),
        )
        val muted = project.updateClip(clipId) { it.copy(volume = AnimatedValue.of(0f), fadeInUs = 0, fadeOutUs = 0) }
        return AddToLayer(TrackKind.AUDIO, audio, newTrackId).apply(muted)
    }
}

/** Máscara geométrica y clave de color de un clip de video; `null` las quita (ADR-0014). */
data class SetMatte(val clipId: String, val mask: ClipMask?, val key: ClipKey?) : EditCommand {
    override val label = "Máscara"

    override fun apply(project: Project): Project {
        val track = project.trackOf(clipId)
        if (track.kind != TrackKind.VIDEO) throw EditException("Solo los clips de video admiten máscara")
        if (mask != null || key != null) {
            val clip = track.clips.first { it.id == clipId }
            if (clip.blendMode != BlendMode.NORMAL) throw EditException("Una imagen con fusión no admite máscara ni clave")
        }
        return project.updateClip(clipId) { it.copy(mask = mask, key = key) }
    }
}

/** Cambia el contenido o el estilo de un clip de texto. */
data class SetText(val clipId: String, val spec: TextSpec) : EditCommand {
    override val label = "Editar texto"

    override fun apply(project: Project): Project = project.updateClip(clipId) { clip ->
        val old = clip.text ?: throw EditException("El clip no es de texto")
        // Los rangos del karaoke apuntan a caracteres del texto: si cambia, ya no valen (ADR-0022).
        clip.copy(text = if (spec.content != old.content && spec.karaoke != null) spec.copy(karaoke = null) else spec)
    }
}

/**
 * Aplica una plantilla de estilo (ADR-0019): estilo, animaciones y posición; conserva el texto y
 * el resto de la transformación.
 */
data class ApplyTextTemplate(val clipId: String, val template: TextTemplate) : EditCommand {
    override val label = "Plantilla de texto"

    override fun apply(project: Project): Project = project.updateClip(clipId) { clip ->
        val text = clip.text ?: throw EditException("El clip no es de texto")
        clip.copy(text = template.applyTo(text.content), transform = template.place(clip.transform))
    }
}

/** Cambia la duración de un clip de texto o de imagen en una pista libre manteniendo su inicio. */
data class SetLayerDuration(val clipId: String, val durationUs: Long) : EditCommand {
    override val label = "Duración"

    override fun apply(project: Project): Project {
        if (durationUs < MIN_CLIP_DURATION_US) throw EditException("Duración demasiado corta")
        val track = project.trackOf(clipId)
        val clip = track.clips.first { it.id == clipId }
        val stretchable = clip.text != null || project.mediaById(clip.mediaId)?.kind == MediaKind.IMAGE
        if (!stretchable) throw EditException("Solo el texto y las imágenes cambian de duración libremente")
        return EditCommand.Trim(clipId, clip.sourceStartUs, durationUs).apply(project)
    }
}

data class SetBackground(val background: Background) : EditCommand {
    override val label = "Fondo"

    override fun apply(project: Project): Project = project.copy(background = background)
}

/** Cambia la proporción o la resolución del lienzo; la frecuencia de cuadros no cambia. */
data class SetCanvasSize(val width: Int, val height: Int) : EditCommand {
    override val label = "Formato"

    override fun apply(project: Project): Project {
        if (width <= 0 || height <= 0 || width % 2 != 0 || height % 2 != 0) {
            throw EditException("El lienzo necesita dimensiones pares y positivas")
        }
        return project.copy(canvas = Canvas(width, height, project.canvas.frameRateNum, project.canvas.frameRateDen))
    }
}

data class SetTrackHidden(val trackId: String, val hidden: Boolean) : EditCommand {
    override val label = if (hidden) "Ocultar pista" else "Mostrar pista"

    override fun apply(project: Project): Project {
        if (project.tracks.none { it.id == trackId }) throw EditException("Pista inexistente: $trackId")
        return project.copy(tracks = project.tracks.map { if (it.id == trackId) it.copy(hidden = hidden) else it })
    }
}
