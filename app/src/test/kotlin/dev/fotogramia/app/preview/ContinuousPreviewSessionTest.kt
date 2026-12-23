package dev.fotogramia.app.preview

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Project
import dev.fotogramia.feature.editor.PrerenderScope
import dev.fotogramia.feature.editor.PrerenderState
import dev.fotogramia.feature.editor.PreviewMode
import dev.fotogramia.feature.editor.PreviewResolution
import dev.fotogramia.feature.editor.PreviewSegment
import dev.fotogramia.feature.editor.PreviewSegmentStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test

/**
 * Sesión con un derivado continuo (un solo clip que cubre varios cortes del original) y con
 * trabajo que responde tarde, cuando el proyecto ya cambió.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ContinuousPreviewSessionTest {

    /** Prerender falso con puntos de control para lo que ocurre mientras el motor trabaja. */
    private class SlowPrerender(val base: FakePrerender = FakePrerender()) : PrerenderBackend by base {
        /** Se ejecuta dentro de `acquire`, antes de devolver: lo que llega al hilo principal entre tanto. */
        var duringAcquire: (() -> Unit)? = null

        /** Simula un render que no atiende la cancelación y responde cuando se completa. */
        var lateRender: CompletableDeferred<PrerenderUserFailure?>? = null
        val progress = mutableListOf<(RenderProgress) -> Unit>()

        override fun acquire(project: Project, range: TimeRange): DerivedPreview? {
            duringAcquire?.also { duringAcquire = null }?.invoke()
            return base.acquire(project, range)
        }

        override suspend fun render(project: Project, range: TimeRange?, onProgress: (RenderProgress) -> Unit): DerivedPreview {
            progress += onProgress
            val late = lateRender ?: return base.render(project, range, onProgress)
            lateRender = null
            return withContext(NonCancellable) {
                late.await()?.let { throw it }
                base.render(project, range, onProgress)
            }
        }
    }

    private class Harness(private val test: TestScope) {
        val inner = FakeInner()
        val slow = SlowPrerender()
        val registry = PreviewRegistry()
        val original = project()
        val edited = project(tag = "b")
        private val main = StandardTestDispatcher(test.testScheduler)
        private val io = StandardTestDispatcher(test.testScheduler)
        private val env = object : PreviewEnvironment by FakeEnv() {
            override fun prerenderBackend(spec: PrerenderSpec): PrerenderBackend = slow
        }
        val session = registry.open(PROJECT_ID) { slots ->
            createSession(
                projectId = PROJECT_ID,
                inner = inner,
                env = env,
                slots = slots,
                scope = CoroutineScope(SupervisorJob() + main),
                io = io,
                clock = { 0L },
                log = { _, _ -> },
            )
        }

        val perf get() = registry.state(PROJECT_ID).value

        fun settle() = test.advanceUntilIdle()

        fun open(vararg ready: Int): Harness {
            slow.base.ready += ready.toList()
            session.setProject(original)
            settle()
            return this
        }
    }

    @Test
    fun unSoloClipCubreVariosCortesYLaPosicionSeTraduceAlEntrarYAlSalirHaciaAtras() = runTest {
        val h = Harness(this).open(1, 2)
        h.inner.position(7_000_000)
        runCurrent()
        h.session.play()
        h.settle()

        val derived = h.slow.base.derived.single()
        assertThat(h.original.tracks.single().clips).hasSize(3)
        assertThat(derived.project.tracks.single().clips).hasSize(1)
        assertThat(derived.coverage).isEqualTo(TimeRange(5_000_000, 15_000_000))
        assertThat(h.inner.projects.last()).isSameInstanceAs(derived.project)
        assertThat(h.inner.seeks.last().first).isEqualTo(2_000_000)
        assertThat(h.session.state.value.positionUs).isEqualTo(7_000_000)
        assertThat(h.session.state.value.durationUs).isEqualTo(15_000_000)

        // Cruzar el corte interno (10 s) y tocar el borde inicial no recarga el reproductor.
        val loads = h.inner.projects.size
        h.session.seekTo(11_000_000, scrubbing = true)
        assertThat(h.inner.seeks.last()).isEqualTo(6_000_000L to true)
        h.session.seekTo(5_000_000, scrubbing = false)
        assertThat(h.inner.seeks.last().first).isEqualTo(0)
        assertThat(h.inner.projects).hasSize(loads)
        assertThat(derived.closed).isEqualTo(0)

        // Un microsegundo antes de la cobertura ya es el original, sin perder la intención.
        h.session.seekTo(4_999_999, scrubbing = false)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.original)
        assertThat(h.inner.seeks.last().first).isEqualTo(4_999_999)
        assertThat(h.session.state.value.positionUs).isEqualTo(4_999_999)
        assertThat(h.session.state.value.isPlaying).isTrue()
        assertThat(derived.closed).isEqualTo(1)
        h.session.release()
    }

    @Test
    fun unaEdicionMientrasSeAbreElDerivadoLoDescartaYReproduceLoEditado() = runTest {
        val h = Harness(this).open(0, 1, 2)
        h.inner.position(7_000_000)
        runCurrent()
        h.slow.duringAcquire = { h.session.setProject(h.edited) }
        h.session.play()
        h.settle()

        val stale = h.slow.base.derived.single()
        assertThat(stale.closed).isEqualTo(1)
        assertThat(h.inner.projects).doesNotContain(stale.project)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.edited)
        assertThat(h.inner.plays).isEqualTo(1)
        assertThat(h.session.state.value.positionUs).isEqualTo(7_000_000)
        assertThat(h.session.state.value.isPlaying).isTrue()
        h.session.release()
    }

    @Test
    fun unErrorTardioAlAbrirNoVetaElTramoDelProyectoEditado() = runTest {
        val h = Harness(this).open(0, 1, 2)
        h.slow.base.failAcquire = true
        h.slow.duringAcquire = { h.session.setProject(h.edited) }
        h.session.play()
        h.settle()
        assertThat(h.slow.base.acquireCalls).isEqualTo(1)

        h.slow.base.failAcquire = false
        h.session.pause()
        h.session.play()
        h.settle()
        assertThat(h.slow.base.acquireCalls).isEqualTo(2)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.slow.base.derived.single().project)
        h.session.release()
    }

    @Test
    fun unRenderQueTerminaDespuesDeEditarSeCierraSinCargarse() = runTest {
        val h = Harness(this).open()
        val late = CompletableDeferred<PrerenderUserFailure?>()
        h.slow.lateRender = late
        h.session.prerender(h.original, PrerenderScope.Whole)
        runCurrent()
        h.session.setProject(h.edited)
        runCurrent()
        val interrupted = h.perf.prerender
        assertThat(interrupted).isInstanceOf(PrerenderState.Failed::class.java)

        late.complete(null)
        h.settle()
        val stale = h.slow.base.derived.single()
        assertThat(stale.closed).isEqualTo(1)
        assertThat(h.inner.projects).doesNotContain(stale.project)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.edited)
        assertThat(h.perf.prerender).isEqualTo(interrupted)
        h.session.release()
    }

    @Test
    fun elProgresoYElErrorDeUnRenderObsoletoNoPisanAlNuevo() = runTest {
        val h = Harness(this).open()
        val late = CompletableDeferred<PrerenderUserFailure?>()
        h.slow.lateRender = late
        h.session.prerender(h.original, PrerenderScope.Whole)
        runCurrent()
        h.session.setProject(h.edited)
        runCurrent()

        h.slow.base.gate = CompletableDeferred()
        h.session.prerender(h.edited, PrerenderScope.Whole)
        h.settle()
        val running = h.perf.prerender
        assertThat(running).isInstanceOf(PrerenderState.Running::class.java)

        h.slow.progress.first()(RenderProgress(3, 3, 100))
        late.complete(PrerenderUserFailure("fallo viejo"))
        h.settle()
        assertThat(h.perf.prerender).isEqualTo(running)
        assertThat(h.perf.segments).containsExactly(PreviewSegment(5_000_000, 10_000_000, PreviewSegmentStatus.PROCESSING))

        h.slow.base.gate!!.complete(Unit)
        h.settle()
        assertThat(h.perf.prerender).isEqualTo(PrerenderState.Idle)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.slow.base.derived.single().project)
        h.session.release()
    }

    @Test
    fun cambiarElPerfilMientrasSeAbreElDerivadoLoDescartaYReproduceConElNuevo() = runTest {
        val h = Harness(this).open(0, 1, 2)
        h.inner.position(7_000_000)
        runCurrent()
        h.slow.duringAcquire = { h.session.setMode(PreviewMode.PERFORMANCE) }
        h.session.play()
        runCurrent()

        val stale = h.slow.base.derived.single()
        assertThat(stale.closed).isEqualTo(1)
        assertThat(h.inner.projects).doesNotContain(stale.project)
        assertThat(h.inner.projects.last().media.single().uri).isEqualTo("content://media/a#p720")
        assertThat(h.perf.activeResolution).isEqualTo(PreviewResolution.P720)
        assertThat(h.inner.plays).isEqualTo(1)
        assertThat(h.session.state.value.positionUs).isEqualTo(7_000_000)
        assertThat(h.session.state.value.isPlaying).isTrue()
        h.settle()
        assertThat(h.slow.base.acquireCalls).isEqualTo(1)
        h.session.release()
    }

    @Test
    fun pausaSeguidaDePlayMientrasSeAbreElDerivadoReproduceSoloLaAperturaNueva() = runTest {
        val h = Harness(this).open(0, 1, 2)
        h.inner.position(7_000_000)
        runCurrent()
        h.slow.duringAcquire = {
            h.session.pause()
            h.session.play()
        }
        h.session.play()
        runCurrent()

        assertThat(h.slow.base.derived).hasSize(2)
        val (stale, current) = h.slow.base.derived
        assertThat(stale.closed).isEqualTo(1)
        assertThat(current.closed).isEqualTo(0)
        assertThat(h.inner.projects.none { it === stale.project }).isTrue()
        assertThat(h.inner.projects.last()).isSameInstanceAs(current.project)
        assertThat(h.inner.pauses).isEqualTo(1)
        assertThat(h.inner.plays).isEqualTo(1)
        assertThat(h.session.state.value.positionUs).isEqualTo(7_000_000)
        assertThat(h.session.state.value.isPlaying).isTrue()
        h.session.release()
        assertThat(current.closed).isEqualTo(1)
    }

    @Test
    fun editarJustoDespuesDePlayAntesDeArrancarReproduceLoEditado() = runTest {
        val h = Harness(this).open(0, 1, 2)
        h.inner.position(7_000_000)
        runCurrent()
        h.session.play()
        // Sin ceder el hilo: la apertura está lanzada pero todavía no ha corrido.
        h.session.setProject(h.edited)
        assertThat(h.inner.plays).isEqualTo(0)
        runCurrent()

        assertThat(h.slow.base.acquireCalls).isEqualTo(0)
        assertThat(h.inner.projects.last()).isSameInstanceAs(h.edited)
        assertThat(h.inner.plays).isEqualTo(1)
        assertThat(h.session.state.value.positionUs).isEqualTo(7_000_000)
        assertThat(h.session.state.value.isPlaying).isTrue()

        // La espera de la apertura cancelada no queda puesta: si el reproductor para, se refleja.
        h.inner.pause()
        runCurrent()
        assertThat(h.session.state.value.isPlaying).isFalse()
        h.session.release()
    }
}
