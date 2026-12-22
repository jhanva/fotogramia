package dev.fotogramia.engine.model.edit

import dev.fotogramia.engine.model.BlendMode
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.PersonMatte
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.SubtitleBuilder
import dev.fotogramia.engine.model.SubtitleCue
import dev.fotogramia.engine.model.SubtitleStyle
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.edit.MainTrack.MIN_CLIP_DURATION_US
import dev.fotogramia.engine.model.edit.MainTrack.trackOf
import dev.fotogramia.engine.model.edit.MainTrack.updateClip
import dev.fotogramia.engine.model.edit.MainTrack.updateTrack

/**
 * Comandos de las funciones de IA (ADR-0022). El análisis (transcripción, caras, superresolución)
 * lo hace el editor fuera del modelo; aquí solo se aplican sus resultados de forma pura.
 */

/**
 * Añade [cues] como clips de texto en una pista nueva [trackId] (los subtítulos pueden solaparse
 * con textos existentes). Cada clip guarda el tiempo de sus palabras: con un [style] de karaoke
 * resalta la que suena y, sin karaoke, sirve para restilizar o agrupar de otra forma sin transcribir.
 */
data class AddSubtitles(
    val trackId: String,
    val cues: List<SubtitleCue>,
    val clipIds: List<String>,
    val style: SubtitleStyle = SubtitleStyle.DEFAULT,
) : EditCommand {
    override val label = if (style.isKaraoke) "Subtítulos karaoke" else "Subtítulos automáticos"

    override fun apply(project: Project): Project {
        require(cues.size == clipIds.size) { "Cada subtítulo necesita un identificador de clip" }
        if (cues.isEmpty()) throw EditException("No se reconoció ninguna palabra")
        if (project.tracks.any { it.id == trackId }) throw EditException("La pista ya existe: $trackId")
        return project.copy(tracks = project.tracks + Track(trackId, TrackKind.TEXT, subtitleClips(cues, clipIds, style)))
    }
}

/**
 * Cambia el aspecto de los subtítulos de la pista [trackId] sin tocar su texto ni sus tiempos:
 * estilo, posición, palabra activa y karaoke (ADR-0022). Es el cambio de estilo sin retranscribir.
 * Los subtítulos cuyo texto se editó a mano (sin tiempo de palabras) cambian de estilo pero no
 * pueden resaltar palabras. En una pista que mezcla subtítulos con otros textos del usuario (títulos)
 * solo cambian los subtítulos y los textos editados que conservaban su aspecto; los demás quedan
 * intactos. Una pista bloqueada no admite el cambio.
 */
data class RestyleSubtitles(val trackId: String, val style: SubtitleStyle) : EditCommand {
    override val label = "Estilo de subtítulos"

    override fun apply(project: Project): Project {
        val track = project.tracks.firstOrNull { it.id == trackId }
        if (track == null || track.kind != TrackKind.TEXT) throw EditException("No hay subtítulos que cambiar")
        val owned = subtitleClipIds(track)
        return project.updateTrack(trackId) { clips ->
            clips.map { clip ->
                val old = clip.text
                if (old == null || (owned != null && clip.id !in owned)) clip
                else clip.copy(text = style.restyle(old), transform = style.place(clip.transform))
            }
        }
    }
}

/**
 * Sustituye los subtítulos transcritos de la pista [trackId] por [cues] con [style]: agrupa de otra
 * forma las mismas palabras (líneas, palabras por línea) y las restiliza en un solo paso, con los
 * tiempos de la transcripción original ([SubtitleBuilder.regrouped]). Los subtítulos nuevos reciben
 * [clipIds]. Los textos que no son subtítulos transcritos se quedan donde están, con su contenido,
 * su aspecto y su tiempo, salvo los editados a mano que conservaban el aspecto de los subtítulos,
 * que reciben el estilo nuevo. Una pista bloqueada no admite el cambio.
 */
data class RegroupSubtitles(
    val trackId: String,
    val cues: List<SubtitleCue>,
    val clipIds: List<String>,
    val style: SubtitleStyle,
) : EditCommand {
    override val label = "Agrupar subtítulos"

    override fun apply(project: Project): Project {
        require(cues.size == clipIds.size) { "Cada subtítulo necesita un identificador de clip" }
        val track = project.tracks.firstOrNull { it.id == trackId }
        if (track == null || track.kind != TrackKind.TEXT) throw EditException("No hay subtítulos que agrupar")
        if (cues.isEmpty()) throw EditException("No quedan palabras que agrupar")
        val owned = subtitleClipIds(track)
        return project.updateTrack(trackId) { clips ->
            val kept = clips.filterNot { SubtitleBuilder.isTranscribed(it) }.map { clip ->
                val old = clip.text
                if (old == null || owned == null || clip.id !in owned) clip
                else clip.copy(text = style.restyle(old), transform = style.place(clip.transform))
            }
            kept + subtitleClips(cues, clipIds, style)
        }
    }
}

/**
 * Clips de [track] que son subtítulos: los transcritos y los editados a mano que conservan el
 * aspecto de uno transcrito. `null` si ninguno está transcrito (la pista entera se trata como
 * subtítulos, porque el usuario la eligió). Un título con su propio aspecto no es un subtítulo.
 */
private fun subtitleClipIds(track: Track): Set<String>? {
    val transcribed = track.clips.filter { SubtitleBuilder.isTranscribed(it) }
    if (transcribed.isEmpty()) return null
    val looks = transcribed.map { look(it) }.toSet()
    return track.clips.filter { it in transcribed || look(it) in looks }.map { it.id }.toSet()
}

/** Aspecto de un clip de texto sin su contenido ni el tiempo de sus palabras, con su posición. */
private fun look(clip: Clip): Pair<TextSpec?, ClipTransform> =
    clip.text?.copy(content = "", karaoke = null) to clip.transform

/** Clips de texto de [cues] con [style], en orden de tiempo y sin solaparse. */
private fun subtitleClips(cues: List<SubtitleCue>, clipIds: List<String>, style: SubtitleStyle): List<Clip> {
    val sorted = cues.zip(clipIds).sortedBy { it.first.startUs }
    sorted.zipWithNext().forEach { (a, b) ->
        if (b.first.startUs < a.first.endUs) throw EditException("Los subtítulos se solapan")
    }
    val transform = style.place()
    return sorted.map { (cue, id) ->
        val duration = maxOf(cue.durationUs, MIN_CLIP_DURATION_US)
        Clip(id, mediaId = "", timelineStartUs = cue.startUs, sourceStartUs = 0, sourceDurationUs = duration, text = style.specFor(cue), transform = transform)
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
