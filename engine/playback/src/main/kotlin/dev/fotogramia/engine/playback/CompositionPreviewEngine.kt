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
import dev.fotogramia.engine.timeline.CadenceEffect
import dev.fotogramia.engine.timeline.CadenceStrategy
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
 * Alguna vez el reproductor nuevo tampoco termina de prepararse (una secuencia se queda en
 * BUFFERING sin error y el visor en negro): pasado [PREPARE_LIMIT_MS] se crea otro, como mucho
 * [PREPARE_RETRIES] veces por salto o edición.
 *
 * Cadencia (ver [CadenceStrategy]): la variante la elige la propiedad `fotogramia.preview.cadence`
 * al compilar; sin ella es la verificada. Con una variante de limitador temprano, si la reproducción
 * informa que reproduce pero la posición no avanza durante [STALL_LIMIT_MS], el motor vuelve a la
 * variante verificada en la misma posición y deja `CADENCIA_RESPALDO` en el registro, para que una
 * variante nueva no deje al usuario con el visor congelado.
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
    /** Último proyecto compilado sin error; la recuperación de una congelación lo compila otra vez. */
    private var currentProject: Project? = null
    /** Variante de cadencia con la que se compiló [composition]. */
    private var activeCadence = CadenceStrategy.EFFECT
    /** Una variante de limitador temprano se congeló: el resto de la vida del motor usa la verificada. */
    private var cadenceFallback = false
    private val stall = StallWatch(STALL_LIMIT_MS)

    /** Variante de cadencia con la que se compiló el proyecto cargado; para las pruebas de la comparación A/B. */
    internal val cadenceInUse: CadenceStrategy get() = activeCadence

    /** El motor volvió a la variante verificada tras una congelación; la medición de esa variante no vale. */
    internal val cadenceFellBack: Boolean get() = cadenceFallback

    /** Reproductores de repuesto gastados desde el último salto, edición o preparación completa. */
    private var prepareRetries = 0

    private val prepareWatchdog = Runnable {
        val current = composition ?: return@Runnable
        // Sin superficie no se espera ningún cuadro.
        if (attached == null || player.playbackState != Player.STATE_BUFFERING || prepareRetries >= PREPARE_RETRIES) {
            return@Runnable
        }
        prepareRetries++
        Log.w(TAG, "El reproductor sigue en BUFFERING tras $PREPARE_LIMIT_MS ms; se crea otro (intento $prepareRetries)")
        recreateAt(current, _state.value.positionUs)
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
            stall.reset()
            handler.removeCallbacks(positionTicker)
            if (isPlaying) handler.post(positionTicker) else publishPosition()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            handler.removeCallbacks(prepareWatchdog)
            if (multiSequence && playbackState == Player.STATE_BUFFERING) handler.postDelayed(prepareWatchdog, PREPARE_LIMIT_MS)
            if (playbackState == Player.STATE_READY) prepareRetries = 0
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
            if (player.isPlaying && activeCadence.usesEarlyLimiter &&
                stall.isStalled(player.currentPosition, SystemClock.elapsedRealtime())
            ) {
                fallBackToVerifiedCadence(bounds().clamp(player.currentPosition * 1000))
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
        handler.removeCallbacks(prepareWatchdog)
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
        prepareRetries = 0
        frameUs = project.canvas.frameDurationUs
        // Sin clips en la pista principal no hay nada que reproducir, aunque haya textos (un
        // proyecto recién creado desde una plantilla, ADR-0019): el editor lo muestra vacío.
        if (project.mainTrack?.clips.isNullOrEmpty()) {
            player.stop()
            composition = null
            _state.update { PlaybackState() }
            return
        }
        val cadence = if (cadenceFallback) CadenceStrategy.EFFECT else CadenceStrategy.configured()
        val compiled = try {
            CompositionCompiler.compile(project, realtime = true, cadence = cadence)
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
        currentProject = project
        activeCadence = cadence
        stall.reset()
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

    /**
     * La reproducción se congeló con una variante de limitador temprano: se compila el proyecto con la
     * variante verificada y se reanuda en [positionUs].
     */
    private fun fallBackToVerifiedCadence(positionUs: Long) {
        val project = currentProject ?: return
        cadenceFallback = true
        Log.w(
            TAG,
            "CADENCIA_RESPALDO: sin avance de la posición durante $STALL_LIMIT_MS ms en ${positionUs / 1000} ms " +
                "con ${activeCadence.id}; se vuelve a ${CadenceStrategy.EFFECT.id}",
        )
        val compiled = try {
            CompositionCompiler.compile(project, realtime = true, cadence = CadenceStrategy.EFFECT)
        } catch (e: CompilationException) {
            _state.update { it.copy(error = e.message, isPlaying = false) }
            return
        }
        activeCadence = CadenceStrategy.EFFECT
        composition = compiled.composition
        replacePlayer(needsMultiSequence = compiled.videoSequenceCount > 1)
        try {
            player.setComposition(compiled.composition, positionUs.coerceIn(0, (_state.value.durationUs - 1).coerceAtLeast(0)) / 1000)
            player.prepare()
            player.playWhenReady = true
        } catch (e: RuntimeException) {
            Log.e(TAG, "El reproductor rechazó la composición al volver a la cadencia verificada", e)
            _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
        }
    }

    private fun recreateAt(current: Composition, positionUs: Long) {
        if (current !== composition) return
        val wasPlaying = isPlayingIntent()
        replacePlayer(multiSequence)
        restartCadence(current)
        try {
            player.setComposition(current, positionUs.coerceIn(0, (_state.value.durationUs - 1).coerceAtLeast(0)) / 1000)
            player.prepare()
            player.playWhenReady = wasPlaying
        } catch (e: RuntimeException) {
            Log.e(TAG, "El reproductor rechazó la composición al recuperarse", e)
            _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
        }
    }

    /** La composición se reutiliza en un reproductor nuevo: su control de cadencia empieza de cero. */
    private fun restartCadence(reused: Composition) =
        reused.effects.videoEffects.filterIsInstance<CadenceEffect>().forEach { it.reset() }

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
        prepareRetries = 0
        stall.reset()
        val clamped = positionUs.coerceIn(0, (_state.value.durationUs - 1).coerceAtLeast(0))
        val current = composition
        if (multiSequence && current != null) {
            if (!scrubbing) {
                val started = SystemClock.elapsedRealtime()
                val wasPlaying = isPlayingIntent()
                replacePlayer(needsMultiSequence = true)
                restartCadence(current)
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
        handler.removeCallbacks(prepareWatchdog)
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
        /** Muy por encima de lo que tarda en prepararse (menos de 1 s en el S23 con los videos de prueba). */
        const val PREPARE_LIMIT_MS = 3_000L
        const val PREPARE_RETRIES = 2
        /** Tiempo con la posición fija y el reproductor reproduciendo que se toma por congelación; el peor corte medido pausa unos 0,4 s. */
        const val STALL_LIMIT_MS = 2_500L
        const val DEFAULT_FRAME_US = 33_333L
        const val TAG = "FotogramiaPreview"
    }
}
