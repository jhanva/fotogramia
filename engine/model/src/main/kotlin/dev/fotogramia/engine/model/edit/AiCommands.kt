package dev.fotogramia.engine.model.edit

import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.BlendMode
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.Karaoke
import dev.fotogramia.engine.model.KaraokeStyle
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.PersonMatte
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.SubtitleCue
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.edit.MainTrack.MIN_CLIP_DURATION_US
import dev.fotogramia.engine.model.edit.MainTrack.trackOf
import dev.fotogramia.engine.model.edit.MainTrack.updateClip

/**
 * Comandos de las funciones de IA (ADR-0022). El análisis (transcripción, caras, superresolución)
 * lo hace el editor fuera del modelo; aquí solo se aplican sus resultados de forma pura.
 */

/** Estilo por defecto de los subtítulos: blanco con contorno, en el tercio inferior. */
object SubtitleStyle {
    val TEXT = TextSpec(content = "", bold = true, sizeFraction = 0.045f, strokeWidth = 0.12f)
    val TRANSFORM = ClipTransform(offsetY = AnimatedValue.of(-0.34f))
}

/**
 * Añade [cues] como clips de texto en una pista nueva [trackId] (los subtítulos pueden solaparse
 * con textos existentes). Con [karaoke] cada clip resalta sus palabras con ese estilo.
 */
data class AddSubtitles(
    val trackId: String,
    val cues: List<SubtitleCue>,
    val clipIds: List<String>,
    val style: TextSpec = SubtitleStyle.TEXT,
    val transform: ClipTransform = SubtitleStyle.TRANSFORM,
    val karaoke: KaraokeStyle? = null,
    val highlightColor: Int = Karaoke.YELLOW,
) : EditCommand {
    override val label = if (karaoke != null) "Subtítulos karaoke" else "Subtítulos automáticos"

    override fun apply(project: Project): Project {
        require(cues.size == clipIds.size) { "Cada subtítulo necesita un identificador de clip" }
        if (cues.isEmpty()) throw EditException("No se reconoció ninguna palabra")
        if (project.tracks.any { it.id == trackId }) throw EditException("La pista ya existe: $trackId")
        val sorted = cues.zip(clipIds).sortedBy { it.first.startUs }
        sorted.zipWithNext().forEach { (a, b) ->
            if (b.first.startUs < a.first.endUs) throw EditException("Los subtítulos se solapan")
        }
        val clips = sorted.map { (cue, id) ->
            val duration = maxOf(cue.durationUs, MIN_CLIP_DURATION_US)
            val spec = style.copy(
                content = cue.text,
                karaoke = karaoke?.let { Karaoke(cue.karaokeWords(), highlightColor, it) },
            )
            Clip(id, mediaId = "", timelineStartUs = cue.startUs, sourceStartUs = 0, sourceDurationUs = duration, text = spec, transform = transform)
        }
        return project.copy(tracks = project.tracks + Track(trackId, TrackKind.TEXT, clips))
    }
}

/** Activa, cambia o quita (`null`) el recorte de persona de un clip de video. */
data class SetPersonMatte(val clipId: String, val person: PersonMatte?) : EditCommand {
    override val label = "Quitar fondo"

    override fun apply(project: Project): Project {
        val track = project.trackOf(clipId)
        if (track.kind != TrackKind.VIDEO) throw EditException("Solo los clips de video admiten recorte de persona")
        val clip = track.clips.first { it.id == clipId }
        if (person != null && clip.blendMode != BlendMode.NORMAL) throw EditException("Una imagen con fusión no admite recorte")
        return project.updateClip(clipId) { it.copy(person = person) }
    }
}

/**
 * Cambia el lienzo a [width] x [height] y fija en un solo paso las transformaciones calculadas
 * para seguir las caras ([transforms] por id de clip).
 */
data class Reframe(val width: Int, val height: Int, val transforms: Map<String, ClipTransform>) : EditCommand {
    override val label = "Reencuadrar"

    override fun apply(project: Project): Project {
        val resized = SetCanvasSize(width, height).apply(project)
        return SetTransforms(transforms, label).apply(resized)
    }
}

/**
 * Sustituye el medio de un clip de imagen por [media] (por ejemplo, su versión con más
 * resolución). El medio anterior sigue en el proyecto si otro clip lo usa.
 */
data class ReplaceImage(val clipId: String, val media: MediaRef) : EditCommand {
    override val label = "Mejorar resolución"

    override fun apply(project: Project): Project {
        if (media.kind != MediaKind.IMAGE) throw EditException("El reemplazo debe ser una imagen")
        val clip = project.trackOf(clipId).clips.first { it.id == clipId }
        if (project.mediaById(clip.mediaId)?.kind != MediaKind.IMAGE) throw EditException("Solo se reemplazan imágenes")
        val withMedia = if (project.mediaById(media.id) == null) project.copy(media = project.media + media) else project
        val updated = withMedia.updateClip(clipId) { it.copy(mediaId = media.id) }
        val stillUsed = updated.tracks.any { t -> t.clips.any { it.mediaId == clip.mediaId } }
        return if (stillUsed) updated else updated.copy(media = updated.media.filterNot { it.id == clip.mediaId })
    }
}

/** Lienzo vertical 9:16 con el lado corto del lienzo actual (por ejemplo, 1920x1080 pasa a 1080x1920). */
fun Canvas.vertical(): Pair<Int, Int> {
    val short = minOf(width, height)
    val long = (short * 16 / 9).let { it - it % 2 }
    return short to long
}
