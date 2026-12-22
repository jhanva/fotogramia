package dev.fotogramia.engine.model.edit

import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectSanity
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.TrackOrder

/**
 * Gestión manual de pistas (ADR-0027): crear pistas vacías, reordenar capas, bloquear, renombrar
 * y eliminar las vacías. Ocultar y silenciar siguen siendo [SetTrackHidden] y
 * [EditCommand.SetTrackMuted]. Ninguna toca los clips, así que la composición solo cambia cuando
 * cambia el orden de las capas.
 */

private fun Project.trackById(trackId: String): Track =
    tracks.firstOrNull { it.id == trackId } ?: throw EditException("Pista inexistente: $trackId")

private fun Project.replaceTrack(trackId: String, change: (Track) -> Track): Project =
    copy(tracks = tracks.map { if (it.id == trackId) change(it) else it })

/**
 * Crea una pista vacía de [kind] con el identificador [trackId]. Los textos y las superposiciones
 * nuevos quedan en la capa más alta de su grupo y el audio al final. La pista creada a mano no
 * desaparece al quedar vacía. Las superposiciones necesitan pista principal: sin ella la nueva
 * pasaría a serlo.
 */
data class AddEmptyTrack(val kind: TrackKind, val trackId: String, val name: String = "") : EditCommand {
    override val label = when (kind) {
        TrackKind.VIDEO -> "Añadir pista de superposición"
        TrackKind.AUDIO -> "Añadir pista de audio"
        TrackKind.TEXT -> "Añadir pista de texto"
    }

    override fun apply(project: Project): Project {
        if (project.tracks.any { it.id == trackId }) throw EditException("La pista ya existe: $trackId")
        if (project.tracks.size >= ProjectSanity.MAX_TRACKS) throw EditException("Se alcanzó el máximo de pistas")
        if (kind == TrackKind.VIDEO && project.mainTrack == null) throw EditException("Falta la pista principal")
        return project.copy(tracks = project.tracks + Track(trackId, kind, name = validName(name), manual = true))
    }
}

/**
 * Cambia el nombre de una pista; un nombre en blanco devuelve el nombre por defecto. Se recorta
 * y no pasa de [TrackOrder.MAX_NAME_LENGTH] caracteres.
 */
data class RenameTrack(val trackId: String, val name: String) : EditCommand {
    override val label = "Renombrar pista"

    override fun apply(project: Project): Project {
        project.trackById(trackId)
        val valid = validName(name)
        return project.replaceTrack(trackId) { it.copy(name = valid) }
    }
}

/**
 * Bloquea o desbloquea una pista. Una pista bloqueada no admite cambios en sus clips (recortar,
 * mover, borrar, añadir), pero sigue sonando, viéndose y exportándose igual, y puede ocultarse,
 * silenciarse, reordenarse o renombrarse.
 */
data class SetTrackLocked(val trackId: String, val locked: Boolean) : EditCommand {
    override val label = if (locked) "Bloquear pista" else "Desbloquear pista"

    override fun apply(project: Project): Project {
        project.trackById(trackId)
        return project.replaceTrack(trackId) { it.copy(locked = locked) }
    }
}

/**
 * Mueve una pista [steps] posiciones visuales dentro de su grupo (ADR-0027): negativo la sube
 * hacia las capas más altas y positivo la baja. Solo se reordenan entre sí los textos, las
 * superposiciones o los audios, ocupando los mismos huecos del documento, así que la pista
 * principal sigue siendo la primera de video. Subir una superposición o un texto la dibuja
 * encima de las demás.
 */
data class MoveTrack(val trackId: String, val steps: Int) : EditCommand {
    override val label = if (steps < 0) "Subir pista" else "Bajar pista"

    override fun apply(project: Project): Project {
        val track = project.trackById(trackId)
        val group = TrackOrder.groupOf(project, track)
        if (group == TrackOrder.Group.MAIN) throw EditException("La pista principal no se mueve")
        if (steps == 0) return project
        val visual = TrackOrder.group(project, group)
        val from = visual.indexOfFirst { it.id == trackId }
        val to = from + steps
        if (to !in visual.indices) throw EditException(if (steps < 0) "La pista ya está arriba del todo" else "La pista ya está abajo del todo")
        val reordered = visual.toMutableList().apply { add(to, removeAt(from)) }
        // Del orden visual al del documento: texto y superposiciones se guardan de abajo arriba.
        val inDocument = if (group == TrackOrder.Group.TEXT || group == TrackOrder.Group.OVERLAY) reordered.asReversed() else reordered
        val slots = project.tracks.indices.filter { TrackOrder.groupOf(project, project.tracks[it]) == group }
        val tracks = project.tracks.toMutableList()
        slots.zip(inDocument).forEach { (slot, moved) -> tracks[slot] = moved }
        return project.copy(tracks = tracks)
    }
}

/**
 * Elimina una pista vacía. Las que tienen clips no se eliminan con este comando (el borrado de
 * clips es [EditCommand.Delete]) y la principal tampoco. Una pista bloqueada se desbloquea antes.
 */
data class DeleteEmptyTrack(val trackId: String) : EditCommand {
    override val label = "Eliminar pista"

    override fun apply(project: Project): Project {
        val track = project.trackById(trackId)
        if (project.isMainTrack(trackId)) throw EditException("La pista principal no se elimina")
        if (track.clips.isNotEmpty()) throw EditException("Solo se eliminan pistas vacías")
        if (track.locked) throw EditException("La pista está bloqueada")
        return project.copy(tracks = project.tracks.filterNot { it.id == trackId })
    }
}

private fun validName(name: String): String {
    val trimmed = name.trim()
    if (trimmed.length > TrackOrder.MAX_NAME_LENGTH) throw EditException("El nombre no puede pasar de ${TrackOrder.MAX_NAME_LENGTH} caracteres")
    return trimmed
}
