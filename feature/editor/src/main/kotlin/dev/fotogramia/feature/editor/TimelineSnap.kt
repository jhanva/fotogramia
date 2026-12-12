package dev.fotogramia.feature.editor

import dev.fotogramia.engine.model.Project
import kotlin.math.abs

/**
 * Encaje magnético de la línea de tiempo (Fase 6 E): al recortar o mover, un borde se pega al
 * cabezal, al inicio y a los bordes de los demás clips si queda a menos de un umbral. Solo cuentan
 * los puntos visibles, para que nada salte hacia algo que no se ve.
 */
object TimelineSnap {

    /** Umbral de encaje en pantalla, en dp. */
    const val THRESHOLD_DP = 10f

    /** Puntos de encaje dentro de [visibleUs]: cabezal, inicio y bordes de clips salvo [excludeClipId]. */
    fun targets(project: Project, excludeClipId: String, playheadUs: Long, visibleUs: LongRange): List<Long> =
        buildList {
            add(0L)
            add(playheadUs)
            for (track in project.tracks) {
                for (clip in track.clips) {
                    if (clip.id == excludeClipId) continue
                    add(clip.timelineStartUs)
                    add(clip.timelineEndUs)
                }
            }
        }.filter { it in visibleUs }.distinct()

    /** El punto de [targets] más cercano a [timeUs] dentro de [thresholdUs], o `null`. */
    fun snap(timeUs: Long, targets: List<Long>, thresholdUs: Long): Long? =
        targets.minByOrNull { abs(it - timeUs) }?.takeIf { abs(it - timeUs) <= thresholdUs }

    /**
     * Inicio de un clip de [durationUs] que se mueve a [startUs]: encaja su inicio o su final, el
     * que quede más cerca. Devuelve el inicio corregido y el punto encajado, o `null` si ninguno.
     */
    fun snapRange(startUs: Long, durationUs: Long, targets: List<Long>, thresholdUs: Long): Pair<Long, Long>? {
        val byStart = snap(startUs, targets, thresholdUs)?.let { (it - startUs) to it }
        val byEnd = snap(startUs + durationUs, targets, thresholdUs)?.let { (it - startUs - durationUs) to it }
        val best = listOfNotNull(byStart, byEnd).minByOrNull { abs(it.first) } ?: return null
        return (startUs + best.first).coerceAtLeast(0) to best.second
    }
}
