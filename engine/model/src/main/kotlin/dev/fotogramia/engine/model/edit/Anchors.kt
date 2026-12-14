package dev.fotogramia.engine.model.edit

import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipAnchor
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.edit.MainTrack.MIN_CLIP_DURATION_US

/**
 * Clips anclados (ADR-0024): un clip de una pista libre que sigue a un clip de video del mismo
 * medio. [follow] se aplica tras cada comando del historial y deja cada clip anclado donde su
 * contenido coincide con el del video, más el desfase del ancla.
 */
object Anchors {

    /**
     * Momento en que [anchor] muestra el instante de fuente con que empieza [clip], sin desfase.
     * La suma con [ClipAnchor.offsetUs] es el inicio que le corresponde a [clip].
     */
    fun syncStartUs(clip: Clip, anchor: Clip): Long = anchor.projectTimeOfSource(clip.sourceAtOffset(0))

    /** El ancla de [clip] es utilizable: el clip ancla existe, es de una pista de video y usa el mismo medio. */
    fun anchorOf(project: Project, clip: Clip): Clip? {
        val anchor = clip.anchor ?: return null
        val track = project.tracks.firstOrNull { t -> t.clips.any { it.id == anchor.clipId } } ?: return null
        if (track.kind != TrackKind.VIDEO || anchor.clipId == clip.id) return null
        return track.clips.first { it.id == anchor.clipId }.takeIf { it.mediaId == clip.mediaId }
    }

    /**
     * Recoloca los clips anclados. Las anclas rotas (clip borrado, otro medio o clip de la pista
     * principal) se quitan y el clip queda donde está. Un clip que al moverse chocaría con otro
     * pasa a otra pista libre del mismo tipo donde quepa, o a una pista nueva. Si su contenido
     * empezaría antes del cero, se recorta su inicio para conservar la sincronía. Las pistas
     * bloqueadas no se tocan.
     */
    fun follow(project: Project): Project {
        if (project.tracks.none { track -> track.clips.any { it.anchor != null } }) return project
        val mainId = project.mainTrack?.id
        val moving = mutableListOf<Pair<String, Clip>>()
        var tracks = project.tracks.map { track ->
            if (track.locked) return@map track
            val clips = track.clips.map { clip ->
                if (clip.anchor == null) return@map clip
                val anchor = if (track.id == mainId) null else anchorOf(project, clip)
                if (anchor == null) return@map clip.copy(anchor = null)
                placed(clip, syncStartUs(clip, anchor) + clip.anchor.offsetUs)
            }
            val (stay, move) = clips.partition { clip -> track.clips.any { it.id == clip.id && it.timelineStartUs == clip.timelineStartUs } }
            moving += move.map { track.id to it }
            track.copy(clips = stay)
        }
        if (moving.isEmpty()) return project.copy(tracks = tracks)
        for ((origin, clip) in moving.sortedBy { it.second.timelineStartUs }) {
            val kind = tracks.first { it.id == origin }.kind
            val candidates = listOf(origin) + tracks.filter { it.kind == kind && it.id != origin && it.id != mainId && !it.locked }.map { it.id }
            val target = candidates.firstOrNull { id -> FreeTrack.fits(tracks.first { it.id == id }, clip.timelineStartUs, clip.timelineEndUs) }
            tracks = if (target != null) {
                tracks.map { if (it.id == target) it.copy(clips = FreeTrack.arrange(it.clips + clip)) else it }
            } else {
                tracks + Track(newTrackId(project, tracks, origin), kind, listOf(clip))
            }
        }
        // Como en el resto de comandos, una pista libre que queda vacía desaparece.
        return project.copy(
            tracks = tracks.filter { track ->
                track.id == mainId || track.clips.isNotEmpty() || project.tracks.firstOrNull { it.id == track.id }?.clips?.isEmpty() == true
            },
        )
    }

    /** [clip] empezando en [startUs]; si es negativo, sin la parte que caería antes del cero. */
    private fun placed(clip: Clip, startUs: Long): Clip {
        if (startUs >= 0) return clip.copy(timelineStartUs = startUs)
        val dropUs = -startUs
        // Una curva de velocidad no se recorta aquí; el clip queda en cero y deja de seguir al video.
        if (clip.speedRamp != null || clip.timelineDurationUs - dropUs < MIN_CLIP_DURATION_US) {
            return clip.copy(timelineStartUs = 0, anchor = null)
        }
        val sourceDrop = clip.sourceOffsetAt(dropUs).coerceIn(1, clip.sourceDurationUs - 1)
        val trimmed = clip.copy(
            timelineStartUs = 0,
            sourceStartUs = if (clip.reversed) clip.sourceStartUs else clip.sourceStartUs + sourceDrop,
            sourceDurationUs = clip.sourceDurationUs - sourceDrop,
            fadeInUs = 0,
        ).animationShifted(-dropUs)
        return trimmed.copy(fadeOutUs = minOf(trimmed.fadeOutUs, trimmed.timelineDurationUs))
    }

    private fun newTrackId(project: Project, tracks: List<Track>, origin: String): String {
        val used = project.media.map { it.id }.toSet() + tracks.flatMap { t -> listOf(t.id) + t.clips.map { it.id } }
        return generateSequence(2) { it + 1 }.map { "$origin-$it" }.first { it !in used }
    }
}

/** Fija el desfase del ancla de un clip; `0` lo vuelve a sincronizar con su video (ADR-0024). */
data class SetAnchorOffset(val clipId: String, val offsetUs: Long) : EditCommand {
    override val label = if (offsetUs == 0L) "Resincronizar" else "Desfase"

    override fun apply(project: Project): Project {
        val clip = project.tracks.flatMap { it.clips }.firstOrNull { it.id == clipId } ?: throw EditException("Clip inexistente: $clipId")
        val anchor = clip.anchor ?: throw EditException("El clip no está anclado")
        return project.copy(
            tracks = project.tracks.map { track ->
                track.copy(clips = track.clips.map { if (it.id == clipId) it.copy(anchor = anchor.copy(offsetUs = offsetUs)) else it })
            },
        )
    }
}
