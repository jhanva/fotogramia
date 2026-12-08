package dev.fotogramia.engine.export

import dev.fotogramia.engine.model.Background
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TrackKind

/**
 * Cuándo se puede conservar el HDR al exportar (ADR-0020), según lo medido en el S23 con Media3
 * 1.11.1:
 * - Varias secuencias de video (capas, transiciones, fondo desenfocado) hacen que Media3 rellene
 *   los huecos con cuadros SDR, que en modo HDR cierran el proceso entero.
 * - El texto y las imágenes SDR hacen fallar el export.
 * - Los efectos de color, las LUT, las claves y los fondos de color se definen sobre valores SDR:
 *   en HDR darían otro resultado que en la vista previa.
 * Cortes, recortes, transformaciones, opacidad, velocidad y máscaras geométricas sí se conservan.
 */
object HdrPolicy {

    /**
     * Motivo por el que [project] no puede conservar HDR, o `null` si puede. [hdrMediaIds] son los
     * medios de video con transferencia HLG o PQ.
     */
    fun blocker(project: Project, hdrMediaIds: Set<String>): String? {
        val visual = project.tracks.filter { it.kind == TrackKind.VIDEO && !it.hidden && it.clips.isNotEmpty() }
        val clips = visual.flatMap { it.clips }
        if (clips.none { it.mediaId in hdrMediaIds }) return "El proyecto no tiene videos HDR"
        if (project.tracks.any { it.kind == TrackKind.TEXT && !it.hidden && it.clips.isNotEmpty() }) return "Los textos no admiten HDR"
        if (clips.any { project.mediaById(it.mediaId)?.kind == MediaKind.IMAGE }) return "Las fotos no admiten HDR"
        if (clips.any { it.mediaId !in hdrMediaIds }) return "Todos los videos deben ser HDR"
        if (visual.size > 1) return "Las capas de video no admiten HDR"
        if (clips.any { it.transitionIn != null }) return "Las transiciones no admiten HDR"
        if (clips.any { it.reversed }) return "Los clips en reversa no admiten HDR"
        if (clips.any { it.effects.isNotEmpty() || it.key != null }) return "Los efectos y las claves de color no admiten HDR"
        val background = project.background
        if (background is Background.Blur) return "El fondo desenfocado no admite HDR"
        if (background != Background.DEFAULT) return "Solo el fondo negro admite HDR"
        return null
    }
}
