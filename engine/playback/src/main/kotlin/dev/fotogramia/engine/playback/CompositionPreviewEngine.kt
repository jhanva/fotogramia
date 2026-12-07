package dev.fotogramia.engine.playback

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.CompositionPlayer
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.timeline.CompilationException
import dev.fotogramia.engine.timeline.CompositionCompiler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Preview con [CompositionPlayer] de Media3. Debe usarse desde el hilo principal. La posición se
 * publica cada [POSITION_INTERVAL_MS] mientras reproduce.
 */
@OptIn(UnstableApi::class, ExperimentalApi::class) // androidx.annotation.OptIn: lo comprueba lint
class CompositionPreviewEngine(context: Context) : PreviewEngine {

    private val player = CompositionPlayer.Builder(context).build()
    private val handler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()
    private var attached: SurfaceView? = null

    private val positionTicker = object : Runnable {
        override fun run() {
            publishPosition()
            if (player.isPlaying) handler.postDelayed(this, POSITION_INTERVAL_MS)
        }
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(isPlaying = isPlaying) }
                handler.removeCallbacks(positionTicker)
                if (isPlaying) handler.post(positionTicker) else publishPosition()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _state.update { it.copy(isReady = playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) }
                if (playbackState == Player.STATE_ENDED) publishPosition()
            }

            override fun onPlayerError(error: PlaybackException) {
                _state.update { it.copy(error = error.errorCodeName, isPlaying = false) }
            }
        })
    }

    override fun setProject(project: Project) {
        val hasClips = project.tracks.any { it.clips.isNotEmpty() }
        if (!hasClips) {
            player.stop()
            _state.update { PlaybackState() }
            return
        }
        val compiled = try {
            CompositionCompiler.compile(project)
        } catch (e: CompilationException) {
            _state.update { it.copy(error = e.message) }
            return
        }
        val keepUs = _state.value.positionUs.coerceIn(0, (project.durationUs - 1).coerceAtLeast(0))
        player.setComposition(compiled.composition, keepUs / 1000)
        player.prepare()
        _state.update { it.copy(durationUs = project.durationUs, positionUs = keepUs, error = null) }
    }

    override fun attach(surfaceView: SurfaceView) {
        attached = surfaceView
        player.setVideoSurfaceView(surfaceView)
    }

    override fun detach(surfaceView: SurfaceView) {
        if (attached === surfaceView) {
            player.clearVideoSurfaceView(surfaceView)
            attached = null
        }
    }

    override fun play() {
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        player.play()
    }

    override fun pause() = player.pause()

    override fun seekTo(positionUs: Long, scrubbing: Boolean) {
        if (player.isScrubbingModeEnabled != scrubbing) player.setScrubbingModeEnabled(scrubbing)
        val clamped = positionUs.coerceIn(0, (_state.value.durationUs - 1).coerceAtLeast(0))
        player.seekTo(clamped / 1000)
        _state.update { it.copy(positionUs = clamped) }
    }

    override fun release() {
        handler.removeCallbacks(positionTicker)
        player.release()
    }

    private fun publishPosition() {
        _state.update { it.copy(positionUs = player.currentPosition * 1000) }
    }

    private companion object {
        const val POSITION_INTERVAL_MS = 33L
    }
}
