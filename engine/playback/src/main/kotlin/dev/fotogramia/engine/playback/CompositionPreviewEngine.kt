package dev.fotogramia.engine.playback

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MultipleInputVideoGraph
import androidx.media3.transformer.Composition
import androidx.media3.transformer.CompositionPlayer
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.timeline.CompilationException
import dev.fotogramia.engine.timeline.CompositionCompiler
import dev.fotogramia.engine.timeline.PreviewKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Preview con [CompositionPlayer] de Media3. Debe usarse desde el hilo principal. La posición se
 * publica cada [POSITION_INTERVAL_MS] mientras reproduce.
 *
 * PoC 1 (Media3 1.11.1, S23 Ultra): con el grafo de varias entradas, que exigen las composiciones
 * de dos secuencias, el reproductor deja de entregar cuadros después de un salto aunque informa
 * READY; volver a cargar la composición en el mismo reproductor tampoco lo resuelve. Por eso se
 * usa el grafo de una entrada mientras el proyecto cabe en un carril y, con dos carriles, cada
 * salto crea un reproductor nuevo en la posición pedida (el caso que sí funciona, igual que al
 * abrir el proyecto). Mientras se arrastra con dos carriles solo se actualiza la posición.
 */
@OptIn(UnstableApi::class, ExperimentalApi::class) // androidx.annotation.OptIn: lo comprueba lint
class CompositionPreviewEngine(private val context: Context) : PreviewEngine {

    private val handler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()
    private var attached: SurfaceView? = null
    private var multiSequence = false
    private var player: CompositionPlayer = createPlayer(multiSequence = false)
    private var composition: Composition? = null
    /** Clave ([PreviewKey]) del último proyecto cargado sin error; evita recompilar y recargar si no cambió. */
    private var loaded: Project? = null
    private var lastRecoveryAt = 0L
    /** Duración de un cuadro del proyecto cargado; da la posición del último cuadro al terminar. */
    private var frameUs = DEFAULT_FRAME_US
    /**
     * El cabezal quedó en el último cuadro porque la reproducción llegó al fin ([stopAtEnd]). Mientras
     * siga así, Play empieza de cero sin depender de la precisión de la posición publicada.
     */
    private var parkedAtEnd = false

    private val listener = object : Player.Listener {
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
            // Media3 1.11.1 falla a veces dentro de su mezclador de audio tras saltos con velocidad
            // ("Source not found" en DefaultAudioMixer). Un reproductor nuevo en la misma posición
            // lo resuelve; solo si vuelve a fallar enseguida se muestra el error.
            val current = composition
            val now = SystemClock.elapsedRealtime()
            if (current != null && now - lastRecoveryAt > RECOVERY_WINDOW_MS) {
                lastRecoveryAt = now
                Log.w(TAG, "Fallo del reproductor; se recrea en la misma posición", error)
                val positionUs = _state.value.positionUs
                handler.post { recreateAt(current, positionUs) }
                return
            }
            _state.update { it.copy(error = error.errorCodeName, isPlaying = false) }
        }
    }

    private val positionTicker = object : Runnable {
        override fun run() {
            // El fin lo manda la duración del proyecto, no el del reproductor: Media3 puede seguir
            // avanzando (medio largo recortado, otras pistas) y la reproducción no terminaría nunca.
            if (player.isPlaying && bounds().hasEnded(player.currentPosition * 1000)) {
                stopAtEnd()
                return
            }
            publishPosition()
            if (player.isPlaying) handler.postDelayed(this, POSITION_INTERVAL_MS)
        }
    }

    init {
        player.addListener(listener)
    }

    private fun createPlayer(multiSequence: Boolean): CompositionPlayer {
        val builder = CompositionPlayer.Builder(context)
        if (multiSequence) builder.setVideoGraphFactory(MultipleInputVideoGraph.Factory())
        return builder.build()
    }

    /** Cambia de reproductor si la composición necesita otro grafo de video. */
    private fun ensurePlayer(needsMultiSequence: Boolean) {
        if (needsMultiSequence == multiSequence) return
        replacePlayer(needsMultiSequence)
    }

    private fun replacePlayer(needsMultiSequence: Boolean) {
        handler.removeCallbacks(positionTicker)
        player.removeListener(listener)
        attached?.let(player::clearVideoSurfaceView)
        player.release()
        multiSequence = needsMultiSequence
        player = createPlayer(needsMultiSequence)
        player.addListener(listener)
        attached?.let(player::setVideoSurfaceView)
        _state.update { it.copy(isPlaying = false, isReady = false) }
    }

    override fun setProject(project: Project) {
        // Una edición sin efecto, deshacer hasta el mismo estado o soltar la comparación sin filtro
        // vuelven a publicar el mismo documento, y bloquear una pista o importar un medio sin
        // usarlo no cambian la composición: recargarla dejaría el visor sin cuadro mientras el
        // reproductor se prepara de nuevo.
        val key = PreviewKey.of(project)
        if (key == loaded && composition != null && _state.value.error == null) return
        loaded = null
        parkedAtEnd = false
        frameUs = project.canvas.frameDurationUs
        // Sin clips en la pista principal no hay nada que reproducir, aunque haya textos (un
        // proyecto recién creado desde una plantilla, ADR-0019): el editor lo muestra vacío.
        if (project.mainTrack?.clips.isNullOrEmpty()) {
            player.stop()
            composition = null
            _state.update { PlaybackState() }
            return
        }
        val compiled = try {
            CompositionCompiler.compile(project, realtime = true)
        } catch (e: CompilationException) {
            // La duración se actualiza igual: el límite de la reproducción es la del documento.
            _state.update { it.copy(error = e.message, durationUs = project.durationUs) }
            return
        }
        val multi = compiled.videoSequenceCount > 1
        // PoC 1: con varias secuencias, recargar la composición en el mismo reproductor no vuelve a
        // dibujar (pasa lo mismo que tras un salto), así que cada cambio usa un reproductor nuevo.
        val wasPlaying = isPlayingIntent()
        if (multi) replacePlayer(needsMultiSequence = true) else ensurePlayer(needsMultiSequence = false)
        val keepUs = _state.value.positionUs.coerceIn(0, (project.durationUs - 1).coerceAtLeast(0))
        composition = compiled.composition
        try {
            player.setComposition(compiled.composition, keepUs / 1000)
            player.prepare()
            // Tras terminar, el reproductor conserva la intención de reproducir: editar no debe
            // volver a arrancarlo.
            if (multi || !wasPlaying) player.playWhenReady = wasPlaying
        } catch (e: RuntimeException) {
            // Un fallo del reproductor no debe impedir abrir el proyecto: se muestra en el visor.
            Log.e(TAG, "El reproductor rechazó la composición", e)
            _state.update { it.copy(error = e.message ?: e.javaClass.simpleName, durationUs = project.durationUs) }
            return
        }
        _state.update { it.copy(durationUs = project.durationUs, positionUs = keepUs, error = null) }
        loaded = key
    }

    private fun recreateAt(current: Composition, positionUs: Long) {
        if (current !== composition) return
        replacePlayer(multiSequence)
        try {
            player.setComposition(current, positionUs.coerceIn(0, (_state.value.durationUs - 1).coerceAtLeast(0)) / 1000)
            player.prepare()
        } catch (e: RuntimeException) {
            Log.e(TAG, "El reproductor rechazó la composición al recuperarse", e)
            _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
        }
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
        // Al final, Play empieza de cero; en cualquier otro punto reanuda donde estaba.
        if (parkedAtEnd || player.playbackState == Player.STATE_ENDED || bounds().isAtEnd(_state.value.positionUs)) seekTo(0)
        player.play()
    }

    override fun pause() = player.pause()

    override fun seekTo(positionUs: Long, scrubbing: Boolean) {
        parkedAtEnd = false
        val clamped = positionUs.coerceIn(0, (_state.value.durationUs - 1).coerceAtLeast(0))
        val current = composition
        if (multiSequence && current != null) {
            if (!scrubbing) {
                val started = SystemClock.elapsedRealtime()
                val wasPlaying = isPlayingIntent()
                replacePlayer(needsMultiSequence = true)
                player.setComposition(current, clamped / 1000)
                player.prepare()
                player.playWhenReady = wasPlaying
                Log.d(TAG, "Salto con dos carriles: reproductor nuevo en ${SystemClock.elapsedRealtime() - started} ms")
            }
        } else {
            if (player.isScrubbingModeEnabled != scrubbing) player.setScrubbingModeEnabled(scrubbing)
            player.seekTo(clamped / 1000)
        }
        _state.update { it.copy(positionUs = clamped) }
    }

    override fun release() {
        handler.removeCallbacks(positionTicker)
        player.removeListener(listener)
        player.release()
    }

    private fun bounds() = PlaybackBounds(_state.value.durationUs, frameUs)

    /** El reproductor está o estaba reproduciendo; tras terminar, `playWhenReady` sigue activo y no cuenta. */
    private fun isPlayingIntent() = player.playWhenReady && player.playbackState != Player.STATE_ENDED

    /**
     * La reproducción llegó al fin del proyecto: se pausa y el cabezal queda en el último cuadro,
     * que sigue a la vista. Un Play posterior reinicia desde cero ([play]).
     */
    private fun stopAtEnd() {
        player.pause()
        seekTo(bounds().lastFrameUs)
        parkedAtEnd = true
    }

    private fun publishPosition() {
        _state.update { it.copy(positionUs = bounds().clamp(player.currentPosition * 1000)) }
    }

    private companion object {
        const val POSITION_INTERVAL_MS = 33L
        const val RECOVERY_WINDOW_MS = 2_000L
        const val DEFAULT_FRAME_US = 33_333L
        const val TAG = "FotogramiaPreview"
    }
}
