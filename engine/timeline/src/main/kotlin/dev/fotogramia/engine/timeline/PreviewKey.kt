package dev.fotogramia.engine.timeline

import dev.fotogramia.engine.model.Project

/**
 * Parte del documento que [CompositionCompiler] lee. Dos proyectos con la misma clave producen la
 * misma composición, así que el preview no necesita recompilar ni recargar el reproductor: el
 * nombre y el identificador del proyecto, el bloqueo de pistas y los medios importados que ningún
 * clip usa no cambian ni un píxel ni una muestra de audio.
 */
object PreviewKey {
    fun of(project: Project): Project {
        val used = project.tracks.flatMapTo(HashSet()) { track -> track.clips.map { it.mediaId } }
        return project.copy(
            id = "",
            name = "",
            media = project.media.filter { it.id in used },
            tracks = project.tracks.map { if (it.locked) it.copy(locked = false) else it },
        )
    }
}
