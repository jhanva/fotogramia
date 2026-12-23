package dev.fotogramia.app.preview

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Project
import dev.fotogramia.feature.editor.PrerenderScope
import dev.fotogramia.feature.editor.PrerenderState
import dev.fotogramia.feature.editor.PreviewMode
import dev.fotogramia.feature.editor.PreviewPerformanceState
import dev.fotogramia.feature.editor.PreviewResolution
import dev.fotogramia.feature.editor.PreviewSegment
import dev.fotogramia.feature.editor.PreviewSegmentStatus
import dev.fotogramia.feature.editor.PreviewSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ManagedPreviewEngineTest {

    private class Harness(private val test: TestScope, settings: PreviewSettings = PreviewSettings(), val env: FakeEnv = FakeEnv()) {
        val inner = FakeInner()
        val registry = PreviewRegistry()
        var now = 0L
        val logs = mutableListOf<String>()
        val original: Project = project()
        val edited: Project = project(tag = "b")
        private val dispatcher = StandardTestDispatcher(test.testScheduler)
        val session: ManagedPreviewEngine

        init {
            // Recordar la elección previa del proyecto es lo que hace el registro entre sesiones.
            if (settings != PreviewSettings()) {
                registry.open(PROJECT_ID) { slots -> slots.onSettingsChanged(settings); build(slots) }.release()
            }
            session = registry.open(PROJECT_ID) { slots -> build(slots) }
        }

        private fun build(slots: PreviewRegistry.Slots) = createSession(
            projectId = PROJECT_ID,
            inner = inner,
            env = env,
            slots = slots,
            scope = CoroutineScope(SupervisorJob() + dispatcher),
            io = dispatcher,
            clock = { now },
            log = { message, _ -> logs += message },
        )

        val perf: PreviewPerformanceState get() = registry.state(PROJECT_ID).value
        val proxy get() = env.proxy
        val prerender get() = env.prerender

        fun settle() = test.advanceUntilIdle()

        /** Carga el original y deja que se calcule el estado del prerender. */
        fun open(): Harness {
            session.setProject(original)
            settle()
            return this
        }
    }

    // --- Reproducción sin derivados ---

    @Test
    fun elOriginalSeCargaTalCualYLaPosicionNoSeTraduce() = runTest {
        val h = Harness(this).open()
        h.inner.position(2_000_000)
        runCurrent()
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.original)
        assertThat(h.session.state.value.positionUs).isEqualTo(2_000_000)
        assertThat(h.session.state.value.durationUs).isEqualTo(15_000_000)
        assertThat(h.perf.activeResolution).isEqualTo(PreviewResolution.ORIGINAL)
        assertThat(h.perf.capabilities).isEqualTo(ManagedPreviewEngine.CAPABILITIES)
        assertThat(h.proxy.started).isEqualTo(0)
        h.session.release()
    }

    @Test
    fun calidadConResolucionOriginalNuncaPreparaProxies() = runTest {
        val h = Harness(this).open()
        h.session.setMode(PreviewMode.QUALITY)
        h.settle()
        assertThat(h.proxy.started).isEqualTo(0)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.original)
        h.session.release()
    }

    @Test
    fun rendimientoCargaProxiesDe720ConservandoPosicionEIntencion() = runTest {
        val h = Harness(this).open()
        h.session.play()
        h.inner.position(3_000_000)
        runCurrent()
        h.session.setMode(PreviewMode.PERFORMANCE)
        h.settle()
        assertThat(h.proxy.prepared).containsExactly(720)
        assertThat(h.inner.projects.last().media.single().uri).endsWith("#p720")
        assertThat(h.perf.activeResolution).isEqualTo(PreviewResolution.P720)
        assertThat(h.session.state.value.positionUs).isEqualTo(3_000_000)
        assertThat(h.session.state.value.isPlaying).isTrue()
        assertThat(h.inner.pauses).isEqualTo(0)
        h.session.release()
    }

    @Test
    fun laResolucionElegidaPideProxiesDeEseLadoYOriginalVuelveALosMedios() = runTest {
        val h = Harness(this).open()
        h.session.setResolution(PreviewResolution.P480)
        h.settle()
        assertThat(h.proxy.prepared).containsExactly(480)
        assertThat(h.perf.activeResolution).isEqualTo(PreviewResolution.P480)
        h.session.setResolution(PreviewResolution.ORIGINAL)
        h.settle()
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.original)
        assertThat(h.perf.activeResolution).isEqualTo(PreviewResolution.ORIGINAL)
        h.session.release()
    }

    @Test
    fun siNingunMedioEsMasGrandeQueElProxySeSigueConLosOriginales() = runTest {
        val h = Harness(this).open()
        h.proxy.noop = true
        h.session.setResolution(PreviewResolution.P720)
        h.settle()
        assertThat(h.proxy.prepared).containsExactly(720)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.original)
        assertThat(h.perf.activeResolution).isEqualTo(PreviewResolution.ORIGINAL)
        h.session.release()
    }

    @Test
    fun unaEdicionCancelaLosProxiesEnCursoYNoSeCargaElViejo() = runTest {
        val h = Harness(this).open()
        h.proxy.gate = CompletableDeferred()
        h.session.setMode(PreviewMode.PERFORMANCE)
        advanceTimeBy(900)
        runCurrent()
        assertThat(h.proxy.started).isEqualTo(1)
        // Mientras se preparan, los clips de video figuran como procesando.
        assertThat(h.perf.segments).containsExactly(PreviewSegment(0, 15_000_000, PreviewSegmentStatus.PROCESSING))

        h.session.setProject(h.edited)
        assertThat(h.proxy.cancelled).isEqualTo(0) // la cancelación llega al reanudar la corrutina
        runCurrent()
        assertThat(h.proxy.cancelled).isEqualTo(1)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.edited)

        h.proxy.gate!!.complete(Unit)
        h.settle()
        assertThat(h.inner.projects.none { p -> p.media.any { it.uri.endsWith("a#p720") } }).isTrue()
        assertThat(h.inner.projects.last().media.single().uri).isEqualTo("content://media/b#p720")
        h.session.release()
    }

    @Test
    fun unFalloDelProxyDejaLosOriginalesYNoSeReintenta() = runTest {
        val h = Harness(this).open()
        h.proxy.failWith = IllegalStateException("sin espacio")
        h.session.setMode(PreviewMode.PERFORMANCE)
        h.settle()
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.original)
        assertThat(h.logs).isNotEmpty()
        h.session.pause()
        h.session.play() // jugar no reintenta lo que ya falló para este proyecto
        h.settle()
        assertThat(h.proxy.started).isEqualTo(1)
        h.session.release()
    }

    @Test
    fun unErrorDeReproduccionConProxyVuelveAlOriginalSinMostrarElError() = runTest {
        val h = Harness(this).open()
        h.session.setMode(PreviewMode.PERFORMANCE)
        h.settle()
        assertThat(h.inner.projects.last().media.single().uri).endsWith("#p720")
        h.inner.fail("DECODING_FAILED")
        runCurrent()
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.original)
        assertThat(h.session.state.value.error).isNull()
        assertThat(h.perf.activeResolution).isEqualTo(PreviewResolution.ORIGINAL)
        h.session.release()
    }

    @Test
    fun unErrorConElOriginalSiSeMuestra() = runTest {
        val h = Harness(this).open()
        h.inner.fail("DECODING_FAILED")
        runCurrent()
        assertThat(h.session.state.value.error).isEqualTo("DECODING_FAILED")
        h.session.release()
    }

    // --- Prerender ---

    @Test
    fun elEstadoDelPrerenderMarcaLosTramosListosYSeInvalidaAlEditar() = runTest {
        val h = Harness(this)
        h.prerender.ready += setOf(0, 1)
        h.open()
        assertThat(h.perf.segments).containsExactly(PreviewSegment(0, 10_000_000, PreviewSegmentStatus.READY))
        h.session.setProject(h.edited)
        // Hasta recalcular, lo anterior deja de informarse como preparado.
        assertThat(h.perf.segments).isEmpty()
        h.settle()
        assertThat(h.perf.segments).containsExactly(PreviewSegment(0, 10_000_000, PreviewSegmentStatus.READY))
        h.session.release()
    }

    @Test
    fun prerenderCompletoMuestraProgresoRealYCargaElDerivadoEnLaMismaPosicion() = runTest {
        val h = Harness(this).open()
        h.prerender.gate = CompletableDeferred()
        h.inner.position(6_000_000)
        runCurrent()
        h.session.prerender(h.original, PrerenderScope.Whole)
        runCurrent()
        val running = h.perf.prerender as PrerenderState.Running
        assertThat(running.scope).isEqualTo(PrerenderScope.Whole)
        assertThat(running.progress).isWithin(0.001f).of(0.33f)
        // Se está preparando el segundo tramo de los tres que faltan.
        assertThat(h.perf.segments).containsExactly(PreviewSegment(5_000_000, 10_000_000, PreviewSegmentStatus.PROCESSING))
        assertThat(h.perf.prerender).isInstanceOf(PrerenderState.Running::class.java)
        assertThat(h.perf.capabilities.prerender).isTrue()

        h.prerender.gate!!.complete(Unit)
        h.settle()
        assertThat(h.perf.prerender).isEqualTo(PrerenderState.Idle)
        val derived = h.prerender.derived.single()
        assertThat(h.inner.projects.last()).isSameInstanceAs(derived.project)
        assertThat(h.inner.seeks.last().first).isEqualTo(6_000_000)
        assertThat(h.session.state.value.positionUs).isEqualTo(6_000_000)
        assertThat(h.session.state.value.durationUs).isEqualTo(15_000_000)
        assertThat(h.perf.activeResolution).isEqualTo(PreviewResolution.ORIGINAL)
        assertThat(h.perf.segments).containsExactly(PreviewSegment(0, 15_000_000, PreviewSegmentStatus.READY))
        assertThat(derived.closed).isEqualTo(0)
        h.session.release()
        assertThat(derived.closed).isEqualTo(1)
    }

    @Test
    fun prerenderDeUnTramoUsaElPerfilDelModoYSoloCargaSiElCabezalEstaDentro() = runTest {
        val h = Harness(this, settings = PreviewSettings(PreviewMode.PERFORMANCE, PreviewResolution.ORIGINAL)).open()
        h.inner.position(1_000_000)
        runCurrent()
        h.session.prerender(h.original, PrerenderScope.Range(5_000_000, 9_000_000))
        h.settle()
        assertThat(h.env.specs.last()).isEqualTo(PrerenderSpec(shortSide = 720, high = false))
        // El cabezal estaba en el primer tramo: el derivado del segundo se suelta sin cargarlo.
        assertThat(h.prerender.derived.single().closed).isEqualTo(1)
        assertThat(h.inner.projects.last().id).isNotEqualTo("prerender-5000000")
        assertThat(h.perf.segments.any { it.status == PreviewSegmentStatus.READY && it.startUs == 5_000_000L }).isTrue()
        h.session.release()
    }

    @Test
    fun cancelarElPrerenderConservaLoHechoYNoCargaNada() = runTest {
        val h = Harness(this).open()
        h.prerender.gate = CompletableDeferred()
        h.session.prerender(h.original, PrerenderScope.Whole)
        runCurrent()
        assertThat(h.perf.prerender).isInstanceOf(PrerenderState.Running::class.java)
        h.session.cancelPrerender()
        runCurrent()
        assertThat(h.perf.prerender).isEqualTo(PrerenderState.Idle)
        assertThat(h.prerender.renderCancelled).isEqualTo(1)
        assertThat(h.prerender.derived).isEmpty()
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.original)
        h.session.release()
    }

    @Test
    fun unaEdicionInterrumpeElPrerenderConUnMensajeYVuelveAlOriginal() = runTest {
        val h = Harness(this).open()
        h.prerender.gate = CompletableDeferred()
        h.session.prerender(h.original, PrerenderScope.Whole)
        runCurrent()
        h.session.setProject(h.edited)
        runCurrent()
        val failed = h.perf.prerender as PrerenderState.Failed
        assertThat(failed.scope).isEqualTo(PrerenderScope.Whole)
        assertThat(failed.message).contains("proyecto cambió")
        assertThat(h.prerender.renderCancelled).isEqualTo(1)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.edited)
        // Un prerender nuevo sobre lo editado vuelve a empezar.
        h.prerender.gate = null
        h.session.prerender(h.edited, PrerenderScope.Whole)
        h.settle()
        assertThat(h.perf.prerender).isEqualTo(PrerenderState.Idle)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.prerender.derived.last().project)
        h.session.release()
    }

    @Test
    fun unFalloDelPrerenderQuedaExplicadoYElOriginalSigue() = runTest {
        val h = Harness(this).open()
        h.prerender.failure = PrerenderUserFailure("No cabe en la caché")
        h.session.prerender(h.original, PrerenderScope.Whole)
        h.settle()
        val failed = h.perf.prerender as PrerenderState.Failed
        assertThat(failed.message).isEqualTo("No cabe en la caché")
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.original)
        // Pedir otro lo reemplaza.
        h.prerender.failure = null
        h.session.prerender(h.original, PrerenderScope.Whole)
        h.settle()
        assertThat(h.perf.prerender).isEqualTo(PrerenderState.Idle)
        h.session.release()
    }

    @Test
    fun unPrerenderEnCursoNoAdmiteOtroNiBorrarLaCache() = runTest {
        val h = Harness(this).open()
        h.prerender.gate = CompletableDeferred()
        h.session.prerender(h.original, PrerenderScope.Whole)
        runCurrent()
        h.session.prerender(h.original, PrerenderScope.Whole)
        h.session.clearCache()
        runCurrent()
        assertThat(h.prerender.renders).isEqualTo(1)
        assertThat(h.env.store.clears).isEqualTo(0)
        assertThat(h.perf.clearingCache).isFalse()
        h.prerender.gate!!.complete(Unit)
        h.settle()
        h.session.release()
    }

    @Test
    fun cambiarLaResolucionInterrumpeElPrerenderPorqueElPerfilCambia() = runTest {
        val h = Harness(this).open()
        h.prerender.gate = CompletableDeferred()
        h.session.prerender(h.original, PrerenderScope.Whole)
        runCurrent()
        h.session.setResolution(PreviewResolution.P480)
        runCurrent()
        val failed = h.perf.prerender as PrerenderState.Failed
        assertThat(failed.message).contains("configuración")
        assertThat(h.prerender.renderCancelled).isEqualTo(1)
        h.prerender.gate!!.complete(Unit)
        h.settle()
        h.session.release()
    }

    // --- Play, derivados y fuente ---

    private fun Harness.withReadyPrerender(): Harness {
        prerender.ready += setOf(0, 1, 2)
        return open()
    }

    @Test
    fun alReproducirConElCabezalEnUnTramoListoSeCargaElDerivadoYSeReproduce() = runTest {
        val h = Harness(this).withReadyPrerender()
        h.session.play()
        assertThat(h.session.state.value.isPlaying).isTrue() // intención visible mientras se prepara el cambio
        h.settle()
        val derived = h.prerender.derived.single()
        assertThat(h.inner.projects.last()).isSameInstanceAs(derived.project)
        assertThat(h.inner.plays).isEqualTo(1)
        h.session.release()
    }

    @Test
    fun alReproducirSinTramoListoSeReproduceEnVivoAlInstante() = runTest {
        val h = Harness(this).open()
        h.session.play()
        assertThat(h.inner.plays).isEqualTo(1)
        assertThat(h.prerender.acquireCalls).isEqualTo(0)
        h.session.release()
    }

    @Test
    fun pausarMientrasSeAbreElDerivadoNoLoReproduce() = runTest {
        val h = Harness(this).withReadyPrerender()
        h.session.play()
        h.session.pause()
        h.settle()
        assertThat(h.inner.plays).isEqualTo(0)
        assertThat(h.session.state.value.isPlaying).isFalse()
        h.prerender.derived.forEach { assertThat(it.closed).isEqualTo(1) }
        h.session.release()
    }

    @Test
    fun alEditarConDerivadoActivoSeCierraYSeVuelveAlOriginalEnLaMismaPosicionSinPausar() = runTest {
        val h = Harness(this).withReadyPrerender()
        h.inner.dropsPlayingOnReload = true
        h.inner.position(7_000_000)
        runCurrent()
        h.session.play()
        h.settle()
        val derived = h.prerender.derived.single()
        h.inner.position(derived.toPreviewUs(8_000_000)!!)
        runCurrent()
        assertThat(h.session.state.value.positionUs).isEqualTo(8_000_000)

        h.session.setProject(h.edited)
        assertThat(derived.closed).isEqualTo(1)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.edited)
        assertThat(h.inner.seeks.last().first).isEqualTo(8_000_000)
        assertThat(h.inner.pauses).isEqualTo(0)
        assertThat(h.session.state.value.isPlaying).isTrue()
        h.session.release()
    }

    @Test
    fun alSaltarFueraDelTramoCubiertoSeVuelveAlOriginalEnEsaPosicion() = runTest {
        val h = Harness(this).open()
        h.inner.position(6_000_000)
        runCurrent()
        h.session.prerender(h.original, PrerenderScope.Range(5_000_000, 9_000_000))
        h.settle()
        val derived = h.prerender.derived.single()
        assertThat(h.inner.projects.last()).isSameInstanceAs(derived.project)
        assertThat(h.inner.seeks.last().first).isEqualTo(1_000_000)

        // Dentro del tramo: el salto se traduce al tiempo del derivado.
        h.session.seekTo(8_000_000, scrubbing = true)
        assertThat(h.inner.seeks.last()).isEqualTo(3_000_000L to true)
        assertThat(h.session.state.value.positionUs).isEqualTo(8_000_000)

        // Fuera del tramo: se descarga el derivado.
        h.session.seekTo(12_000_000, scrubbing = false)
        assertThat(derived.closed).isEqualTo(1)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.original)
        assertThat(h.inner.seeks.last().first).isEqualTo(12_000_000)
        assertThat(h.session.state.value.positionUs).isEqualTo(12_000_000)
        h.session.release()
    }

    @Test
    fun alTerminarElTramoPrerenderizadoSigueElOriginalReproduciendo() = runTest {
        val h = Harness(this).open()
        h.inner.position(6_000_000)
        runCurrent()
        h.session.prerender(h.original, PrerenderScope.Range(5_000_000, 9_000_000))
        h.settle()
        val derived = h.prerender.derived.single()
        h.session.play()
        assertThat(h.inner.plays).isEqualTo(1)

        h.inner.reachEnd() // el derivado dura 5 s y llegó a su fin
        runCurrent()
        assertThat(derived.closed).isEqualTo(1)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.original)
        assertThat(h.inner.seeks.last().first).isEqualTo(10_000_000)
        assertThat(h.inner.plays).isEqualTo(2)
        h.session.release()
    }

    @Test
    fun alTerminarElProyectoCompletoElDerivadoDejaElCabezalEnElUltimoCuadroYSinIntencion() = runTest {
        val h = Harness(this).withReadyPrerender()
        h.session.play()
        h.settle()
        h.inner.reachEnd()
        runCurrent()
        val state = h.session.state.value
        assertThat(state.isPlaying).isFalse()
        assertThat(state.positionUs).isEqualTo(ManagedPreviewEngine.lastFrameUs(15_000_000, 33_333))
        assertThat(h.inner.plays).isEqualTo(1)
        h.session.release()
    }

    @Test
    fun unErrorDelDerivadoVuelveAlOriginalYNoLoReintenta() = runTest {
        val h = Harness(this).withReadyPrerender()
        h.session.play()
        h.settle()
        val derived = h.prerender.derived.single()
        h.inner.fail("DECODING_FAILED")
        runCurrent()
        assertThat(derived.closed).isEqualTo(1)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.original)
        assertThat(h.session.state.value.error).isNull()
        val calls = h.prerender.acquireCalls
        h.session.pause()
        h.session.play()
        h.settle()
        assertThat(h.prerender.acquireCalls).isEqualTo(calls)
        h.session.release()
    }

    @Test
    fun siNoSePuedeAbrirElDerivadoSeReproduceElOriginal() = runTest {
        val h = Harness(this).withReadyPrerender()
        h.prerender.failAcquire = true
        h.session.play()
        h.settle()
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.original)
        assertThat(h.inner.plays).isEqualTo(1)
        assertThat(h.session.state.value.isPlaying).isTrue()
        h.session.release()
    }

    // --- Caché ---

    @Test
    fun borrarLaCacheSueltaLosDerivadosVuelveAlOriginalYAvisaElTamano() = runTest {
        val h = Harness(this).withReadyPrerender()
        assertThat(h.perf.cacheBytes).isEqualTo(150L)
        h.session.play()
        h.settle()
        val derived = h.prerender.derived.single()
        h.session.clearCache()
        assertThat(h.perf.clearingCache).isTrue()
        h.settle()
        assertThat(h.perf.clearingCache).isFalse()
        assertThat(derived.closed).isEqualTo(1)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.original)
        assertThat(h.env.store.clears).isEqualTo(1)
        assertThat(h.proxy.cleared).isEqualTo(1)
        assertThat(h.proxy.released).isEqualTo(0) // aún no se había creado ningún motor de proxies para soltar
        assertThat(h.perf.cacheBytes).isEqualTo(50L)
        h.session.release()
    }

    @Test
    fun despuesDeBorrarLaCacheLosProxiesSeVuelvenAPrepararAlReproducirNoAlInstante() = runTest {
        val h = Harness(this).open()
        h.session.setMode(PreviewMode.PERFORMANCE)
        h.settle()
        assertThat(h.proxy.prepared).hasSize(1)
        h.session.clearCache()
        h.settle()
        assertThat(h.proxy.released).isEqualTo(1)
        assertThat(h.proxy.cleared).isEqualTo(1)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.original)
        assertThat(h.proxy.prepared).hasSize(1)
        h.session.play()
        h.settle()
        assertThat(h.proxy.prepared).hasSize(2)
        assertThat(h.inner.projects.last().media.single().uri).endsWith("#p720")
        h.session.release()
    }

    @Test
    fun siElTamanoDeLosProxiesNoSePuedeMedirNoSeInventaElTotal() = runTest {
        val h = Harness(this, env = FakeEnv(proxyBytes = null)).open()
        assertThat(h.perf.cacheBytes).isNull()
        h.session.release()
    }

    // --- Ciclo de vida ---

    @Test
    fun liberarCierraElDerivadoSueltaLosProxiesYLiberaElReproductor() = runTest {
        val h = Harness(this).withReadyPrerender()
        h.session.setMode(PreviewMode.PERFORMANCE)
        h.settle()
        h.session.play()
        h.settle()
        val derived = h.prerender.derived.single()
        h.session.release()
        assertThat(h.inner.released).isTrue()
        assertThat(derived.closed).isEqualTo(1)
        assertThat(h.proxy.released).isEqualTo(1)
        assertThat(h.perf).isEqualTo(PreviewPerformanceState())
        // Después de liberar, nada actúa.
        h.session.play()
        h.session.setProject(h.edited)
        h.settle()
        assertThat(h.inner.plays).isEqualTo(1)
    }

    @Test
    fun liberarCancelaElPrerenderEnCursoSinDejarDerivados() = runTest {
        val h = Harness(this).open()
        h.prerender.gate = CompletableDeferred()
        h.session.prerender(h.original, PrerenderScope.Whole)
        runCurrent()
        h.session.release()
        runCurrent()
        assertThat(h.prerender.renderCancelled).isEqualTo(1)
        assertThat(h.prerender.derived).isEmpty()
    }

    // --- Modo automático ---

    @Test
    fun enAutomaticoLaFaltaDeFluidezMedidaBajaUnEscalonDeProxy() = runTest {
        val h = Harness(this).open()
        h.session.play()
        var position = 0L
        // Medio tiempo real: la posición avanza la mitad de lo que corre el reloj (7 s de reloj, un solo escalón).
        repeat(70) {
            h.now += 100
            position += 50_000
            h.inner.tick(position)
            runCurrent()
        }
        h.settle()
        assertThat(h.proxy.prepared).containsExactly(1080)
        assertThat(h.perf.activeResolution).isEqualTo(PreviewResolution.P1080)
        assertThat(h.perf.segments.any { it.status == PreviewSegmentStatus.INSUFFICIENT }).isTrue()
        h.session.release()
    }

    @Test
    fun siSigueSinSostenerseBajaPorEscalonesHastaElMasBajoYNoMas() = runTest {
        val h = Harness(this).open()
        h.session.play()
        var position = 0L
        repeat(400) {
            h.now += 100
            position += 20_000
            h.inner.tick(position)
            runCurrent()
        }
        h.settle()
        assertThat(h.proxy.prepared).containsExactly(1080, 720, 480).inOrder()
        assertThat(h.perf.activeResolution).isEqualTo(PreviewResolution.P480)
        h.session.release()
    }

    @Test
    fun enAutomaticoConTopeNoSeSubePorEncimaDelTope() = runTest {
        val h = Harness(this, settings = PreviewSettings(PreviewMode.AUTO, PreviewResolution.P720)).open()
        h.session.play()
        h.settle()
        // Con tope de 720 el punto de partida ya es el proxy de 720.
        assertThat(h.proxy.prepared).containsExactly(720)
        var position = 0L
        repeat(400) {
            h.now += 100
            position += 20_000
            h.inner.tick(position)
            runCurrent()
        }
        h.settle()
        assertThat(h.proxy.prepared).containsExactly(720, 480).inOrder()
        h.session.release()
    }

    @Test
    fun enRendimientoOCalidadLaMedicionNoCambiaLaResolucion() = runTest {
        val h = Harness(this).open()
        h.session.setMode(PreviewMode.QUALITY)
        h.session.play()
        var position = 0L
        repeat(120) {
            h.now += 100
            position += 50_000
            h.inner.tick(position)
            runCurrent()
        }
        h.settle()
        assertThat(h.proxy.started).isEqualTo(0)
        assertThat(h.perf.activeResolution).isEqualTo(PreviewResolution.ORIGINAL)
        h.session.release()
    }

    // --- Ajustes ---

    @Test
    fun lasEleccionesSeRecuerdanEntreSesionesDelMismoProyecto() = runTest {
        val h = Harness(this, settings = PreviewSettings(PreviewMode.QUALITY, PreviewResolution.P720))
        assertThat(h.perf.settings).isEqualTo(PreviewSettings(PreviewMode.QUALITY, PreviewResolution.P720))
        h.session.release()
    }
}
