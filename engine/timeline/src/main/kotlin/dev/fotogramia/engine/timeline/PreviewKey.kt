package dev.fotogramia.engine.timeline

import dev.fotogramia.engine.model.Project

/**
 * Parte del documento que [CompositionCompiler] lee. Dos proyectos con la misma clave producen la
 * misma composición, así que el preview no necesita recompilar ni recargar el reproductor: el
 * nombre y el identificador del proyecto, el bloqueo, el nombre y la marca de creada a mano de las
 * pistas, las pistas libres vacías y los medios importados que ningún clip usa no cambian ni un
 * píxel ni una muestra de audio. El orden de las pistas sí cuenta: es el de composición.
 */
object PreviewKey {
    fun of(project: Project): Project {
        val used = project.tracks.flatMapTo(HashSet()) { track -> track.clips.map { it.mediaId } }
        return project.copy(
            id = "",
            name = "",
            // El modo automático ya está resuelto en la frecuencia del lienzo; la marca no cambia la composición.
            canvas = project.canvas.copy(frameRateAuto = false),
            media = project.media.filter { it.id in used },
            tracks = project.tracks
                .filter { it.clips.isNotEmpty() || project.isMainTrack(it.id) }
                .map { it.copy(locked = false, name = "", manual = false) },
        )
    }
}
