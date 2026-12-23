package dev.fotogramia.engine.export.prerender

import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.edit.EditCommand
import dev.fotogramia.engine.model.edit.EditException
import dev.fotogramia.engine.model.edit.MainTrack

/**
 * Recorta un proyecto a un rango y lo lleva a tiempo cero: la ventana que se renderiza para un
 * segmento. Es una función pura del documento y reutiliza [EditCommand.Split], de modo que los
 * clips que cruzan un extremo se dividen igual que en el editor (keyframes corridos, curvas de
 * velocidad cortadas, fundidos y animaciones de texto repartidos entre las dos partes). La ventana
 * conserva las pistas, el lienzo, el fondo y el bus maestro del original: se compila con
 * `CompositionCompiler` y se exporta con el mismo motor que el export final.
 *
 * Reglas:
 * - Un clip pertenece a la ventana si su punto medio cae dentro de `[start, end)`. Si un extremo
 *   queda a menos de [MIN_PIECE_US] del borde del rango no se divide (el editor tampoco lo permite)
 *   y el clip entero va al lado donde está su punto medio; ventanas contiguas siguen repartiendo
 *   cada clip exactamente una vez.
 * - Un extremo no puede caer dentro de una transición de la pista principal: dividir ahí dejaría
 *   una unión sin solapamiento real. [isCuttable] lo comprueba y los segmentos del planificador
 *   solo se cortan en uniones sin transición.
 * - Las anclas se quitan: apuntan a clips que pueden quedar fuera y la compilación no las usa.
 */
object RangeWindow {

    /** Menor trozo que deja una división; el mismo mínimo del editor (un cuadro a 30 fps). */
    const val MIN_PIECE_US = MainTrack.MIN_CLIP_DURATION_US

    /** `true` si [timeUs] no cae dentro del solapamiento de una transición de la pista principal. */
    fun isCuttable(project: Project, timeUs: Long): Boolean {
        val main = project.mainTrack ?: return true
        val clips = main.clips.sortedBy { it.timelineStartUs }
        return clips.zipWithNext().none { (previous, next) ->
            next.transitionIn != null && timeUs > next.timelineStartUs && timeUs < previous.timelineEndUs
        }
    }

    /**
     * Ventana de [project] entre [startUs] y [endUs], con los tiempos desplazados para empezar en
     * cero. Lanza [IllegalArgumentException] si el rango es vacío, si un extremo cae dentro de una
     * transición o si la pista principal queda sin clips.
     */
    fun of(project: Project, startUs: Long, endUs: Long): Project {
        require(startUs >= 0 && endUs > startUs) { "Rango inválido: $startUs a $endUs" }
        require(isCuttable(project, startUs) && isCuttable(project, endUs)) { "El rango empieza o termina dentro de una transición" }
        var work = project.copy(tracks = project.tracks.map { it.copy(locked = false) })
        work = splitAll(work, startUs)
        work = splitAll(work, endUs)
        val tracks = work.tracks.mapNotNull { track -> windowTrack(work, track, startUs, endUs) }
        val windowed = work.copy(tracks = tracks)
        val main = windowed.mainTrack
        require(main != null && main.clips.isNotEmpty()) { "El rango no tiene clips en la pista principal" }
        return windowed
    }

    /** Divide, en [timeUs], todos los clips que lo cruzan con trozos de al menos [MIN_PIECE_US]. */
    private fun splitAll(project: Project, timeUs: Long): Project {
        var work = project
        for (clip in project.tracks.flatMap { it.clips }) {
            val offset = timeUs - clip.timelineStartUs
            val rest = clip.timelineEndUs - timeUs
            if (offset < MIN_PIECE_US || rest < MIN_PIECE_US) continue
            try {
                work = EditCommand.Split(clip.id, timeUs, "${clip.id}~${timeUs}").apply(work)
            } catch (e: EditException) {
                throw IllegalArgumentException("No se pudo dividir el clip ${clip.id} en $timeUs: ${e.message}", e)
            }
        }
        return work
    }

    private fun windowTrack(project: Project, track: Track, startUs: Long, endUs: Long): Track? {
        val inside = track.clips.filter { clip -> midpoint(clip) in startUs until endUs }
        val isMain = project.isMainTrack(track.id)
        if (inside.isEmpty() && !isMain) return null
        val moved = if (isMain) {
            // La pista principal es magnética: relayout la lleva a cero y descarta una transición sin clip previo.
            MainTrack.relayout(inside.sortedBy { it.timelineStartUs }.map { it.copy(anchor = null) })
        } else {
            inside.map { it.copy(timelineStartUs = (it.timelineStartUs - startUs).coerceAtLeast(0), anchor = null) }
        }
        return track.copy(clips = moved)
    }

    private fun midpoint(clip: Clip): Long = clip.timelineStartUs + clip.timelineDurationUs / 2
}
