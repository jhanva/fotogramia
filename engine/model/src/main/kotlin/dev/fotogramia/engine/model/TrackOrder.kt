package dev.fotogramia.engine.model

/**
 * Orden visual de las pistas en la línea de tiempo (ADR-0027). Es una vista del documento: el
 * orden de [Project.tracks] sigue siendo el de composición (la última pista de video y el último
 * texto quedan encima) y el orden visual se deduce de él, así que los proyectos anteriores se
 * leen sin migrar nada.
 *
 * De arriba abajo: textos, superposiciones de video, la pista principal y el audio. Es el orden
 * real de la composición, porque el texto se dibuja siempre sobre todo el video.
 */
object TrackOrder {

    /** Grupo de una pista; las pistas solo se reordenan dentro de su grupo. */
    enum class Group { TEXT, OVERLAY, MAIN, AUDIO }

    /** Máximo de caracteres del nombre de una pista. */
    const val MAX_NAME_LENGTH = 40

    fun groupOf(project: Project, track: Track): Group = when (track.kind) {
        TrackKind.TEXT -> Group.TEXT
        TrackKind.AUDIO -> Group.AUDIO
        TrackKind.VIDEO -> if (project.isMainTrack(track.id)) Group.MAIN else Group.OVERLAY
    }

    /** Todas las pistas de arriba abajo: textos, superposiciones, principal y audio. */
    fun visual(project: Project): List<Track> =
        group(project, Group.TEXT) + group(project, Group.OVERLAY) + group(project, Group.MAIN) + group(project, Group.AUDIO)

    /** Las pistas de [group] de arriba abajo, es decir, de la capa más alta a la más baja. */
    fun group(project: Project, group: Group): List<Track> {
        val members = project.tracks.filter { groupOf(project, it) == group }
        return when (group) {
            // La última del documento se dibuja encima.
            Group.TEXT, Group.OVERLAY -> members.asReversed()
            Group.MAIN, Group.AUDIO -> members
        }
    }

    /**
     * Nombre visible: el del usuario o uno por defecto con el número de la capa contada desde la
     * más baja de su grupo ("Superposición 1" es la que queda justo sobre la principal).
     */
    fun displayName(project: Project, track: Track): String {
        if (track.name.isNotBlank()) return track.name
        val group = groupOf(project, track)
        if (group == Group.MAIN) return "Principal"
        val ordinal = project.tracks.filter { groupOf(project, it) == group }.indexOfFirst { it.id == track.id } + 1
        return when (group) {
            Group.TEXT -> "Texto $ordinal"
            Group.OVERLAY -> "Superposición $ordinal"
            Group.AUDIO -> "Audio $ordinal"
            Group.MAIN -> "Principal"
        }
    }

    /**
     * Posiciones que [trackId] puede subir y bajar dentro de su grupo, en pasos visuales
     * (la primera cifra hacia arriba y la segunda hacia abajo). La principal no se mueve.
     */
    fun moveRoom(project: Project, trackId: String): Pair<Int, Int> {
        val track = project.tracks.firstOrNull { it.id == trackId } ?: return 0 to 0
        val group = groupOf(project, track)
        if (group == Group.MAIN) return 0 to 0
        val members = group(project, group)
        val index = members.indexOfFirst { it.id == trackId }
        return index to (members.size - 1 - index)
    }
}
