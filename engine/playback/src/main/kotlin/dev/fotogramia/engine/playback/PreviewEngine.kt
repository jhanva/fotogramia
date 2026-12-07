package dev.fotogramia.engine.playback

import android.view.SurfaceView
import dev.fotogramia.engine.model.Project
import kotlinx.coroutines.flow.StateFlow

data class PlaybackState(
    val positionUs: Long = 0,
    val durationUs: Long = 0,
    val isPlaying: Boolean = false,
    val isReady: Boolean = false,
    val error: String? = null,
)

/**
 * Previsualización del proyecto (ADR-0002). Usa la misma compilación que el export, de modo que
 * lo que se ve es lo que se exporta. La UI no conoce Media3.
 */
interface PreviewEngine {
    val state: StateFlow<PlaybackState>

    /** Recompila y conserva la posición actual (acotada a la nueva duración). */
    fun setProject(project: Project)
    fun attach(surfaceView: SurfaceView)
    fun detach(surfaceView: SurfaceView)
    fun play()
    fun pause()

    /** Salto preciso; con [scrubbing] activo se prioriza la respuesta al arrastrar. */
    fun seekTo(positionUs: Long, scrubbing: Boolean = false)
    fun release()
}
