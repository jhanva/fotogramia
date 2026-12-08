package dev.fotogramia.engine.model.edit

import dev.fotogramia.engine.model.MasterBus
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.TrackMixer

/**
 * Canal del mezclador de una pista (ADR-0018). La atenuación automática debe dispararla otra pista
 * con sonido que exista.
 */
data class SetTrackMixer(val trackId: String, val mixer: TrackMixer, override val label: String = "Mezclador") : EditCommand {
    override fun apply(project: Project): Project {
        val track = project.tracks.firstOrNull { it.id == trackId } ?: throw EditException("Pista inexistente")
        if (track.kind == TrackKind.TEXT) throw EditException("Una pista de texto no tiene sonido")
        mixer.ducking?.let { ducking ->
            val trigger = project.tracks.firstOrNull { it.id == ducking.triggerTrackId }
            if (trigger == null || trigger.id == trackId || trigger.kind == TrackKind.TEXT) {
                throw EditException("La atenuación necesita otra pista con sonido")
            }
        }
        return project.copy(tracks = project.tracks.map { if (it.id == trackId) it.copy(mixer = mixer) else it })
    }
}

/** Ganancia y limitador del bus maestro. */
data class SetMasterBus(val master: MasterBus) : EditCommand {
    override val label = "Maestro"

    override fun apply(project: Project): Project = project.copy(master = master)
}
