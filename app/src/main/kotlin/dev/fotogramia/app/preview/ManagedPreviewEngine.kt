package dev.fotogramia.app.preview

import android.view.SurfaceView
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.playback.PlaybackState
import dev.fotogramia.engine.playback.PreviewEngine
import dev.fotogramia.engine.timeline.PreviewKey
import dev.fotogramia.feature.editor.PrerenderScope
import dev.fotogramia.feature.editor.PrerenderState
import dev.fotogramia.feature.editor.PreviewCapabilities
import dev.fotogramia.feature.editor.PreviewMode
import dev.fotogramia.feature.editor.PreviewPerformanceState
import dev.fotogramia.feature.editor.PreviewResolution
import dev.fotogramia.feature.editor.PreviewSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Sesión de vista previa de un editor abierto: envuelve al motor de reproducción ([inner]) y decide,
 * con lo que el usuario eligió y lo que hay preparado, qué proyecto reproduce de verdad. Tiene el mismo
 * ciclo de vida que el editor (la crea el ViewModel y la libera `onCleared`) y es el único dueño de los
 * archivos derivados que usa.
 *
 * El proyecto original (el documento) es siempre la fuente: la sesión nunca lo modifica ni lo guarda, y
 * el export no pasa por aquí. Lo que recibe [inner] es una de tres fuentes:
 *  - **Original**: el documento tal cual, con los medios originales (el respaldo de todo lo demás);
 *  - **Proxy**: una copia en memoria con los clips de video leyendo proxies de menor resolución;
 *  - **Derivado**: el prerender, un proyecto de un clip plano por segmento ya renderizado.
 *
 * Quien observa esta clase (el editor) siempre ve la línea de tiempo del original: la posición y la
 * duración se traducen cuando la fuente es un derivado, y la intención de reproducir se conserva en
 * cada cambio de fuente.
 *
 * Reglas:
 *  - Una edición que cambia lo que se reproduce (`PreviewKey`) cancela el trabajo en curso, cierra el
 *    derivado y vuelve a los medios originales al instante; después se vuelve a preparar solo lo que haga
 *    falta (los proxies y segmentos ya hechos se reutilizan por su clave de contenido).
 *  - Se pasa a un derivado solo en puntos de decisión (al terminar un prerender y al pulsar Play con el
 *    cabezal en un tramo preparado), nunca mientras se arrastra el cabezal, para no recargar el
 *    reproductor sin necesidad. Al salir del tramo cubierto se vuelve al original en la misma posición.
 *  - Un error al reproducir un proxy o un derivado devuelve el original y no se reintenta lo que falló.
 *  - Todo el estado se toca en el hilo principal. Las llamadas bloqueantes a los motores van a [io].
 */
internal class ManagedPreviewEngine(
    private val projectId: String,
    private val inner: PreviewEngine,
    private val env: PreviewEnvironment,
    private val sink: MutableStateFlow<PreviewPerformanceState>,
    initialSettings: PreviewSettings,
    private val onSettingsChanged: (PreviewSettings) -> Unit,
    /** Corrutinas de la sesión en el hilo principal. No debe ser `Dispatchers.Main.immediate`: la reentrada vuelve a llamar a [inner] a medias. */
    private val sessionScope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long,
    private val log: (String, Throwable?) -> Unit,
    private val onReleased: () -> Unit,
) : PreviewEngine {

    private sealed interface Source {
        data object Original : Source

        class Proxied(val project: Project, val side: Int) : Source

        class Derived(val preview: DerivedPreview, val spec: PrerenderSpec) : Source
    }

    private data class ProxyMark(val key: Project, val side: Int)

    private class StatusSnapshot(val key: Project, val spec: PrerenderSpec, segments: List<SegmentView>) {
        /** Intervalos listos, con los segmentos contiguos ya unidos. */
        val ready: List<TimeRange> = buildList {
            for (segment in segments.filter { it.ready }.sortedBy { it.range.startUs }) {
                val last = lastOrNull()
                if (last != null && last.endUs == segment.range.startUs) {
                    this[lastIndex] = TimeRange(last.startUs, segment.range.endUs)
                } else {
                    add(segment.range)
                }
            }
        }
    }

    private val _state = MutableStateFlow(inner.state.value)
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private var original: Project? = null
    private var currentKey: Project? = null
    private var settings = initialSettings
    private var autoSide: Int? = null
    private var source: Source = Source.Original
    private var proxy: Source.Proxied? = null
    private var proxyDone: ProxyMark? = null
    private var proxyFailed: ProxyMark? = null
    private var proxyDeferred = false
    private var proxying = false
    private var proxyBackend: ProxyBackend? = null
    private var intentPlay = false
    private var hold = false
    private var released = false
    private var statusSnapshot: StatusSnapshot? = null
    private val badDerived = HashSet<TimeRange>()
    private val meter = LoadMeter()
    private var meterVersion = 0

    private var prerenderState: PrerenderState = PrerenderState.Idle
    private var renderTargets: List<TimeRange> = emptyList()
    private var renderDone = 0
    private var runToken: Any? = null
    private var runSpec: PrerenderSpec? = null

    private var cacheBytes: Long? = null
    private var clearing = false

    private var statusJob: Job? = null
    private var proxyJob: Job? = null
    private var prerenderJob: Job? = null
    private var derivedJob: Job? = null
    private var holdJob: Job? = null
    private var cacheJob: Job? = null

    init {
        sessionScope.launch { inner.state.collect { onInnerState(it) } }
        pushState()
        refreshCacheBytes()
    }

    // --- PreviewEngine ---

    override fun setProject(project: Project) {
        if (released) return
        val key = PreviewKey.of(project)
        original = project
        if (key == currentKey) {
            // Solo cambió algo que no entra en la composición (nombre, bloqueo): el motor lo ignora igual.
            if (source is Source.Original) inner.setProject(project)
            publish()
            return
        }
        onContentChanged(project, key)
    }

    override fun attach(surfaceView: SurfaceView) = inner.attach(surfaceView)

    override fun detach(surfaceView: SurfaceView) = inner.detach(surfaceView)

    override fun play() {
        if (released) return
        intentPlay = true
        if (proxyDeferred) {
            proxyDeferred = false
            scheduleProxy(0)
        }
        val orig = original
        if (orig != null && source !is Source.Derived && derivedJob?.isActive != true) {
            val interval = readyIntervalAt(playStartUs(orig))
            if (interval != null && interval !in badDerived) {
                startDerivedThenPlay(interval)
                return
            }
        }
        inner.play()
    }

    override fun pause() {
        intentPlay = false
        hold = false
        holdJob?.cancel()
        derivedJob?.cancel()
        inner.pause()
        publish()
    }

    override fun seekTo(positionUs: Long, scrubbing: Boolean) {
        if (released) return
        val src = source
        if (src is Source.Derived) {
            val target = src.preview.toPreviewUs(positionUs)
            if (target != null) {
                inner.seekTo(target, scrubbing)
            } else {
                // Fuera de lo cubierto por el derivado: se sigue en el original, en esa posición.
                leaveDerived(positionUs)
            }
        } else {
            inner.seekTo(positionUs, scrubbing)
        }
        publish()
    }

    override fun release() {
        if (released) return
        released = true
        runToken = null
        sessionScope.cancel()
        inner.release()
        // Con el reproductor ya liberado nadie lee los archivos: se sueltan las reservas.
        (source as? Source.Derived)?.preview?.close()
        source = Source.Original
        proxyBackend?.release()
        onReleased()
    }

    // --- Acciones del panel (las enruta PreviewPerformanceHub) ---

    fun setMode(mode: PreviewMode) = changeSettings(settings.copy(mode = mode))

    fun setResolution(resolution: PreviewResolution) = changeSettings(settings.copy(resolution = resolution))

    fun prerender(project: Project, request: PrerenderScope) {
        if (released || clearing || prerenderJob?.isActive == true || project.id != projectId) return
        // La instantánea puede traer ediciones que aún no llegaron por setProject: se adopta como vigente
        // para que esa llegada (igual a ella) no cancele este prerender.
        if (PreviewKey.of(project) != currentKey) setProject(project)
        val duration = project.durationUs
        val range = when (request) {
            PrerenderScope.Whole -> null
            is PrerenderScope.Range -> {
                if (request.startUs >= duration) {
                    prerenderState = PrerenderState.Failed(request, "El tramo queda fuera del proyecto.")
                    pushState()
                    return
                }
                TimeRange(request.startUs, minOf(request.endUs, duration))
            }
        }
        val spec = plan().prerender
        val key = currentKey ?: return
        val backend = env.prerenderBackend(spec)
        val token = Any()
        runToken = token
        runSpec = spec
        renderTargets = emptyList()
        renderDone = 0
        prerenderState = PrerenderState.Running(request, 0f)
        pushState()
        prerenderJob = sessionScope.launch {
            try {
                val missing = withContext(io) { backend.segments(project) }
                    .filter { !it.ready && (range == null || it.range.intersects(range)) }
                    .map { it.range }
                if (runToken !== token) return@launch
                renderTargets = missing
                pushState()
                val produced = backend.render(project, range) { progress ->
                    sessionScope.launch {
                        if (runToken === token) {
                            renderDone = progress.segmentsDone
                            prerenderState = PrerenderState.Running(request, (progress.percent / 100f).coerceIn(0f, 1f))
                            pushState()
                        }
                    }
                }
                finishPrerender(token, produced, key, spec)
            } catch (e: CancellationException) {
                throw e
            } catch (e: PrerenderUserFailure) {
                failPrerender(token, request, e.message ?: "Falló la preparación.")
            } catch (e: Exception) {
                log("Error inesperado al prerenderizar", e)
                failPrerender(token, request, "Error inesperado al preparar la vista previa.")
            }
        }
    }

    fun cancelPrerender() {
        if (prerenderJob?.isActive != true) return
        interruptPrerender(message = null)
    }

    fun clearCache() {
        if (released || clearing || prerenderJob?.isActive == true) return
        clearing = true
        pushState()
        sessionScope.launch {
            try {
                // Nadie debe leer los archivos que se van a borrar: el reproductor vuelve a los originales.
                val anchor = mapped(inner.state.value)
                derivedJob?.cancel()
                proxyJob?.cancel()
                proxying = false
                val wasDerived = source as? Source.Derived
                if (wasDerived != null || source is Source.Proxied) {
                    source = Source.Original
                    original?.let { inner.setProject(it) }
                    if (wasDerived != null) inner.seekTo(anchor)
                    wasDerived?.preview?.close()
                    holdIfIntent()
                }
                proxy = null
                proxyDone = null
                proxyFailed = null
                badDerived.clear()
                statusSnapshot = null
                meter.reset()
                proxyBackend?.release()
                val proxies = proxyBackend ?: env.proxyBackend().also { proxyBackend = it }
                withContext(io) { env.prerenderStore.clear() }
                proxies.clear()
                // Los proxies se vuelven a preparar al reproducir o editar, no al instante: el usuario acaba de vaciar la caché.
                proxyDeferred = plan().proxySide != null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("No se pudo vaciar la caché de la vista previa", e)
            } finally {
                clearing = false
                refreshCacheBytes()
                scheduleStatus(0)
                publish()
                pushState()
            }
        }
    }

    // --- Cambios de contenido y de configuración ---

    private fun onContentChanged(project: Project, key: Project) {
        val anchor = mapped(inner.state.value)
        val wasDerived = source as? Source.Derived
        interruptPrerender("Se interrumpió porque el proyecto cambió. Lo ya preparado se conserva.")
        derivedJob?.cancel()
        proxyJob?.cancel()
        proxying = false
        statusJob?.cancel()
        currentKey = key
        meter.reset()
        statusSnapshot = null
        proxy = null
        proxyDone = null
        proxyFailed = null
        proxyDeferred = false
        badDerived.clear()
        source = Source.Original
        inner.setProject(project)
        if (wasDerived != null) {
            inner.seekTo(anchor)
            wasDerived.preview.close()
            holdIfIntent()
        }
        scheduleStatus()
        scheduleProxy()
        publish()
        pushState()
    }

    private fun changeSettings(new: PreviewSettings) {
        if (released || new == settings) return
        val oldPlan = plan()
        settings = new
        autoSide = null
        proxyDeferred = false
        proxyFailed = null
        onSettingsChanged(new)
        val newPlan = plan()
        if (newPlan.prerender != oldPlan.prerender) {
            interruptPrerender("Se interrumpió porque cambió la configuración de la vista previa.")
            // Lo que se esté abriendo es del perfil anterior: ni se carga ni su fallo cuenta para el nuevo.
            derivedJob?.cancel()
            badDerived.clear()
            statusSnapshot = null
            (source as? Source.Derived)?.takeIf { it.spec != newPlan.prerender }?.let { leaveDerived(mapped(inner.state.value)) }
            scheduleStatus(0)
        }
        if (newPlan.proxySide != oldPlan.proxySide) meter.reset()
        scheduleProxy(0)
        publish()
        pushState()
    }

    private fun plan(): PreviewPlan = PreviewPlanner.plan(settings, autoSide)

    // --- Proxies ---

    private fun scheduleProxy(delayMs: Long = PROXY_DEBOUNCE_MS) {
        proxyJob?.cancel()
        proxyJob = null
        proxying = false
        val project = original ?: return
        val key = currentKey ?: return
        val side = plan().proxySide
        if (side == null) {
            dropProxy()
            pushState()
            return
        }
        val mark = ProxyMark(key, side)
        if (proxyDone == mark || proxyFailed == mark || proxyDeferred) {
            pushState()
            return
        }
        proxyJob = sessionScope.launch {
            val self = currentCoroutineContext()[Job]
            delay(delayMs)
            proxying = true
            pushState()
            try {
                val backend = proxyBackend ?: env.proxyBackend().also { proxyBackend = it }
                val result = backend.prepare(project, side)
                if (key == currentKey && side == plan().proxySide) {
                    proxyDone = mark
                    if (result === project) {
                        // Ningún medio es más grande que el proxy: se sigue con los originales.
                        dropProxy()
                    } else {
                        applyProxy(Source.Proxied(result, side))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("No se pudieron preparar los proxies; se usan los originales", e)
                proxyFailed = mark
            } finally {
                if (proxyJob === self) proxying = false
                refreshCacheBytes()
                pushState()
            }
        }
    }

    private fun applyProxy(ready: Source.Proxied) {
        proxy = ready
        if (source is Source.Original || source is Source.Proxied) {
            source = ready
            inner.setProject(ready.project)
            holdIfIntent()
            publish()
        }
    }

    /** Vuelve a los medios originales (sin proxy) si se estaban leyendo proxies. */
    private fun dropProxy() {
        proxy = null
        val orig = original ?: return
        if (source is Source.Proxied) {
            source = Source.Original
            inner.setProject(orig)
            holdIfIntent()
            publish()
        }
    }

    // --- Prerender ---

    private fun scheduleStatus(delayMs: Long = STATUS_DEBOUNCE_MS) {
        statusJob?.cancel()
        val project = original ?: return
        val key = currentKey ?: return
        val spec = plan().prerender
        val backend = env.prerenderBackend(spec)
        statusJob = sessionScope.launch {
            delay(delayMs)
            val segments = try {
                withContext(io) { backend.segments(project) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("No se pudo consultar el estado del prerender", e)
                emptyList()
            }
            if (key == currentKey && spec == plan().prerender) {
                statusSnapshot = StatusSnapshot(key, spec, segments)
                pushState()
            }
        }
    }

    private fun validSnapshot(): StatusSnapshot? = statusSnapshot?.takeIf { it.key == currentKey && it.spec == plan().prerender }

    private fun readyIntervalAt(positionUs: Long): TimeRange? = validSnapshot()?.ready?.firstOrNull { positionUs in it }

    private fun finishPrerender(token: Any, produced: DerivedPreview, key: Project, spec: PrerenderSpec) {
        if (runToken !== token) {
            produced.close()
            return
        }
        runToken = null
        prerenderState = PrerenderState.Idle
        renderTargets = emptyList()
        renderDone = 0
        scheduleStatus(0)
        refreshCacheBytes()
        val stale = key != currentKey || spec != plan().prerender
        if (stale || original == null) {
            produced.close()
        } else if (mapped(inner.state.value) in produced.coverage) {
            swapToDerived(produced, spec)
        } else {
            produced.close()
        }
        pushState()
    }

    private fun failPrerender(token: Any, request: PrerenderScope, message: String) {
        if (runToken !== token) return
        runToken = null
        prerenderState = PrerenderState.Failed(request, message)
        renderTargets = emptyList()
        renderDone = 0
        scheduleStatus(0)
        refreshCacheBytes()
        pushState()
    }

    /** Detiene el prerender en curso; los segmentos terminados siguen en la caché. Con [message] queda como fallo explicado. */
    private fun interruptPrerender(message: String?) {
        val job = prerenderJob ?: return
        if (!job.isActive) return
        val request = (prerenderState as? PrerenderState.Running)?.scope
        runToken = null
        job.cancel()
        prerenderState = if (message != null && request != null) PrerenderState.Failed(request, message) else PrerenderState.Idle
        renderTargets = emptyList()
        renderDone = 0
        scheduleStatus(0)
        refreshCacheBytes()
        pushState()
    }

    // --- Cambio de fuente ---

    private fun playStartUs(orig: Project): Long {
        val position = mapped(inner.state.value)
        // Al final del proyecto, Play empieza de cero.
        return if (orig.durationUs > 0 && position >= lastFrameUs(orig.durationUs, orig.canvas.frameDurationUs)) 0L else position
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun startDerivedThenPlay(interval: TimeRange) {
        val project = original ?: return inner.play()
        val key = currentKey
        val spec = plan().prerender
        val backend = env.prerenderBackend(spec)
        hold = true
        publish()
        // ATOMIC: una cancelación antes de arrancar (editar justo tras Play) debe pasar igual por el `finally`.
        derivedJob = sessionScope.launch(start = CoroutineStart.ATOMIC) {
            val self = currentCoroutineContext()[Job]
            var acquired: DerivedPreview? = null
            var swapped = false
            try {
                try {
                    withContext(io) { acquired = backend.acquire(project, interval) }
                } catch (e: CancellationException) {
                    acquired?.close()
                    throw e
                } catch (e: Exception) {
                    // withContext entrega el fallo aunque la apertura ya esté cancelada: no debe vetar nada.
                    currentCoroutineContext().ensureActive()
                    log("No se pudo abrir el prerender; se reproduce el original", e)
                    badDerived += interval
                }
                val preview = acquired
                if (preview != null && intentPlay && !released && key == currentKey && source !is Source.Derived && spec == plan().prerender) {
                    acquired = null
                    swapped = swapToDerived(preview, spec)
                } else {
                    acquired?.close()
                }
            } finally {
                // Una apertura reemplazada por otra no toca la espera ni la reproducción de la nueva.
                if (derivedJob === self) {
                    // Si hubo cambio de fuente, el reproductor aún se está recargando: la espera la cierra holdIfIntent.
                    if (!swapped) {
                        hold = false
                        holdJob?.cancel()
                    }
                    // El cambio de fuente no debe perder la intención de reproducir; Pausa la cancela antes.
                    if (intentPlay && !released) inner.play()
                    publish()
                }
            }
        }
    }

    /** Carga el derivado en el reproductor en la misma posición del original. Cierra [preview] si no puede. */
    private fun swapToDerived(preview: DerivedPreview, spec: PrerenderSpec): Boolean {
        if (original == null) {
            preview.close()
            return false
        }
        val target = preview.toPreviewUs(mapped(inner.state.value))
        if (target == null) {
            preview.close()
            return false
        }
        val old = (source as? Source.Derived)?.preview
        source = Source.Derived(preview, spec)
        inner.setProject(preview.project)
        inner.seekTo(target)
        old?.close()
        holdIfIntent()
        publish()
        pushState()
        return true
    }

    /** Sale del derivado hacia lo que se reproducía antes (proxy vigente u original), en [anchorUs] del original. */
    private fun leaveDerived(anchorUs: Long) {
        val old = source as? Source.Derived ?: return
        val orig = original ?: return
        val live = proxy?.takeIf { it.side == plan().proxySide }
        source = live ?: Source.Original
        inner.setProject(live?.project ?: orig)
        inner.seekTo(anchorUs)
        old.preview.close()
        holdIfIntent()
        publish()
        pushState()
    }

    /** Mantiene visible la intención de reproducir mientras el reproductor se recarga con otra fuente. */
    private fun holdIfIntent() {
        if (!intentPlay) return
        hold = true
        holdJob?.cancel()
        holdJob = sessionScope.launch {
            delay(HOLD_MS)
            hold = false
            publish()
        }
    }

    private fun fallBack(src: Source) {
        val orig = original ?: return
        when (src) {
            is Source.Derived -> {
                log("El prerender no se pudo reproducir; se vuelve al original", null)
                badDerived += src.preview.coverage
                leaveDerived(mapped(inner.state.value))
            }
            is Source.Proxied -> {
                log("Los proxies no se pudieron reproducir; se vuelve a los originales", null)
                currentKey?.let { proxyFailed = ProxyMark(it, src.side) }
                proxy = null
                proxyDone = null
                source = Source.Original
                inner.setProject(orig)
                holdIfIntent()
                publish()
                pushState()
            }
            Source.Original -> Unit
        }
    }

    // --- Observación del reproductor ---

    private fun onInnerState(s: PlaybackState) {
        if (released) return
        val src = source
        if (s.error != null && src !is Source.Original) {
            fallBack(src)
            return
        }
        if (s.isPlaying && hold) {
            hold = false
            holdJob?.cancel()
        }
        val orig = original
        if (orig != null && !s.isPlaying && s.isReady && !hold && derivedJob?.isActive != true && endReached(s, src, orig)) {
            if (src is Source.Derived && src.preview.coverage.endUs < orig.durationUs) {
                if (intentPlay) {
                    // Se acabó el tramo prerenderizado, no el proyecto: se sigue en el original.
                    leaveDerived(src.preview.coverage.endUs)
                    inner.play()
                    return
                }
            } else {
                intentPlay = false
            }
        }
        meter.onSample(clock(), mapped(s), s.isPlaying && s.isReady, src !is Source.Derived)
        if (meter.version != meterVersion) {
            meterVersion = meter.version
            pushState()
        }
        if (settings.mode == PreviewMode.AUTO && src !is Source.Derived && meter.shouldStepDown(clock())) autoStepDown()
        publish()
    }

    private fun endReached(s: PlaybackState, src: Source, orig: Project): Boolean {
        val frame = orig.canvas.frameDurationUs
        return when (src) {
            is Source.Derived -> s.positionUs >= src.preview.durationUs - 2 * frame
            else -> s.durationUs > 0 && s.positionUs >= lastFrameUs(s.durationUs, frame)
        }
    }

    /** El dispositivo no sostuvo la reproducción en varios tramos: el modo Automático baja un escalón de proxy. */
    private fun autoStepDown() {
        val next = PreviewPlanner.stepDown(plan().proxySide, settings.resolution.shortSidePx)
        meter.markStepped(clock())
        if (next == null) return
        log("Modo automático: se baja la vista previa a ${next}p por falta de fluidez medida", null)
        autoSide = next
        scheduleProxy(0)
        pushState()
    }

    // --- Estado publicado ---

    /** Posición en la línea de tiempo del original que corresponde a [s], que está en la de la fuente actual. */
    private fun mapped(s: PlaybackState): Long {
        val src = source
        return if (src is Source.Derived) src.preview.toOriginalUs(s.positionUs) else s.positionUs
    }

    /** Estado de reproducción en la línea de tiempo del original. */
    private fun publish() {
        if (released) return
        val s = inner.state.value
        val src = source
        val orig = original
        var position = s.positionUs
        var duration = s.durationUs
        if (src is Source.Derived && orig != null) {
            duration = orig.durationUs
            position = src.preview.toOriginalUs(s.positionUs)
            // El derivado dura, a lo sumo, un poco menos que el original: al terminar el cabezal queda en el último cuadro.
            if (src.preview.coverage.endUs >= orig.durationUs && !s.isPlaying && s.isReady && endReached(s, src, orig)) {
                position = lastFrameUs(orig.durationUs, orig.canvas.frameDurationUs)
            }
        }
        _state.value = s.copy(
            positionUs = position,
            durationUs = duration,
            isPlaying = s.isPlaying || hold,
            // Un error de un proxy o de un derivado se resuelve volviendo al original: no se muestra.
            error = s.error.takeIf { src is Source.Original },
        )
    }

    private fun activeResolution(): PreviewResolution? = when (val src = source) {
        is Source.Derived -> PreviewPlanner.resolutionOf(src.spec.shortSide)
        is Source.Proxied -> PreviewPlanner.resolutionOf(src.side)
        Source.Original -> PreviewResolution.ORIGINAL
    }

    private fun pushState() {
        if (released) return
        val orig = original
        val plan = plan()
        val processing = buildList {
            if (prerenderState is PrerenderState.Running) renderTargets.getOrNull(renderDone)?.let { add(it) }
            val side = plan.proxySide
            if (proxying && orig != null && side != null) addAll(PreviewPlanner.proxyClipRanges(orig, side))
        }
        sink.value = PreviewPerformanceState(
            capabilities = CAPABILITIES,
            settings = settings,
            activeResolution = activeResolution(),
            prerender = prerenderState,
            cacheBytes = cacheBytes,
            clearingCache = clearing,
            segments = StatusComposer.compose(
                durationUs = orig?.durationUs ?: 0L,
                ready = validSnapshot()?.ready.orEmpty(),
                processing = processing,
                insufficient = meter.insufficient(),
            ),
        )
    }

    private fun refreshCacheBytes() {
        if (released) return
        cacheJob?.cancel()
        cacheJob = sessionScope.launch {
            val bytes = try {
                withContext(io) {
                    val proxies = env.proxyCacheBytes()
                    if (proxies == null) null else env.prerenderStore.usageBytes() + proxies
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            cacheBytes = bytes
            pushState()
        }
    }

    companion object {
        /** Lo que esta integración hace de verdad: cada capacidad tiene su control y su efecto. */
        val CAPABILITIES = PreviewCapabilities(
            modes = PreviewMode.entries.toSet(),
            resolutions = PreviewResolution.entries.toSet(),
            prerender = true,
            clearCache = true,
            timelineStatus = true,
        )

        private const val STATUS_DEBOUNCE_MS = 300L
        private const val PROXY_DEBOUNCE_MS = 800L
        private const val HOLD_MS = 3_000L

        /** Posición del último cuadro (milisegundos enteros, como la publica el reproductor). */
        fun lastFrameUs(durationUs: Long, frameUs: Long): Long =
            ((durationUs - frameUs.coerceAtLeast(1)).coerceAtLeast(0) / 1000) * 1000
    }
}
