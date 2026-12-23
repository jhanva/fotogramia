package dev.fotogramia.app.preview

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.feature.editor.PrerenderScope
import dev.fotogramia.feature.editor.PrerenderState
import dev.fotogramia.feature.editor.PreviewMode
import dev.fotogramia.feature.editor.PreviewPerformanceState
import dev.fotogramia.feature.editor.PreviewResolution
import dev.fotogramia.feature.editor.PreviewSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PreviewRegistryTest {

    private class Editor(test: TestScope, registry: PreviewRegistry, val projectId: String) {
        val inner = FakeInner()
        val env = FakeEnv()
        private val dispatcher = StandardTestDispatcher(test.testScheduler)
        val session: ManagedPreviewEngine = registry.open(projectId) { slots ->
            createSession(projectId, inner, env, slots, CoroutineScope(SupervisorJob() + dispatcher), dispatcher, { 0L }, { _, _ -> })
        }
    }

    @Test
    fun cadaProyectoTieneSuPropioEstadoYLasAccionesNoCruzan() = runTest {
        val registry = PreviewRegistry()
        val a = Editor(this, registry, "a")
        val b = Editor(this, registry, "b")
        registry.setMode("a", PreviewMode.QUALITY)
        registry.setResolution("b", PreviewResolution.P480)
        advanceUntilIdle()
        assertThat(registry.state("a").value.settings).isEqualTo(PreviewSettings(PreviewMode.QUALITY, PreviewResolution.ORIGINAL))
        assertThat(registry.state("b").value.settings).isEqualTo(PreviewSettings(PreviewMode.AUTO, PreviewResolution.P480))
        a.session.release()
        b.session.release()
    }

    @Test
    fun unaAccionSobreUnProyectoSinSesionNoHaceNada() = runTest {
        val registry = PreviewRegistry()
        registry.setMode("fantasma", PreviewMode.PERFORMANCE)
        registry.setResolution("fantasma", PreviewResolution.P720)
        registry.cancelPrerender("fantasma")
        registry.clearCache("fantasma")
        registry.prerender(project(id = "fantasma"), PrerenderScope.Whole)
        assertThat(registry.state("fantasma").value).isEqualTo(PreviewPerformanceState())
        assertThat(registry.openProjects).isEmpty()
    }

    @Test
    fun alLiberarSeOlvidaElEstadoYUnaSesionNuevaDelMismoProyectoNoLoPierde() = runTest {
        val registry = PreviewRegistry()
        val old = Editor(this, registry, "a")
        assertThat(registry.state("a").value.capabilities).isEqualTo(ManagedPreviewEngine.CAPABILITIES)

        // La sesión nueva se abre antes de que la vieja termine de liberarse (la navegación puede solaparlas).
        val replacement = Editor(this, registry, "a")
        assertThat(old.inner.released).isTrue()
        old.session.release()
        assertThat(registry.openProjects).containsExactly("a")
        assertThat(registry.state("a").value.capabilities).isEqualTo(ManagedPreviewEngine.CAPABILITIES)

        replacement.session.release()
        assertThat(registry.openProjects).isEmpty()
        assertThat(registry.state("a").value).isEqualTo(PreviewPerformanceState())
    }

    @Test
    fun lasEleccionesSobrevivenALaSesionPeroSoloParaEseProyecto() = runTest {
        val registry = PreviewRegistry()
        val first = Editor(this, registry, "a")
        first.session.setMode(PreviewMode.PERFORMANCE)
        first.session.setResolution(PreviewResolution.P1080)
        first.session.release()

        val again = Editor(this, registry, "a")
        val other = Editor(this, registry, "b")
        assertThat(registry.state("a").value.settings).isEqualTo(PreviewSettings(PreviewMode.PERFORMANCE, PreviewResolution.P1080))
        assertThat(registry.state("b").value.settings).isEqualTo(PreviewSettings())
        again.session.release()
        other.session.release()
    }

    @Test
    fun noSeRecuerdanMasProyectosDelLimite() = runTest {
        val registry = PreviewRegistry()
        repeat(PreviewRegistry.REMEMBERED_PROJECTS + 4) { index ->
            val editor = Editor(this, registry, "p$index")
            editor.session.setMode(PreviewMode.QUALITY)
            editor.session.release()
        }
        // Los más antiguos se olvidaron: vuelven a los valores por omisión.
        val oldest = Editor(this, registry, "p0")
        val newest = Editor(this, registry, "p${PreviewRegistry.REMEMBERED_PROJECTS + 3}")
        assertThat(registry.state("p0").value.settings).isEqualTo(PreviewSettings())
        assertThat(registry.state("p${PreviewRegistry.REMEMBERED_PROJECTS + 3}").value.settings.mode).isEqualTo(PreviewMode.QUALITY)
        oldest.session.release()
        newest.session.release()
    }

    @Test
    fun elPrerenderDeUnProyectoNoTocaElOtro() = runTest {
        val registry = PreviewRegistry()
        val a = Editor(this, registry, "a")
        val b = Editor(this, registry, "b")
        val projectA = project(id = "a")
        a.session.setProject(projectA)
        b.session.setProject(project(id = "b"))
        advanceUntilIdle()
        a.env.prerender.gate = CompletableDeferred()
        registry.prerender(projectA, PrerenderScope.Whole)
        runCurrent()
        assertThat(registry.state("a").value.prerender).isInstanceOf(PrerenderState.Running::class.java)
        assertThat(registry.state("b").value.prerender).isEqualTo(PrerenderState.Idle)
        assertThat(b.env.prerender.renders).isEqualTo(0)
        // Cancelar el de otro proyecto no detiene el de este.
        registry.cancelPrerender("b")
        runCurrent()
        assertThat(registry.state("a").value.prerender).isInstanceOf(PrerenderState.Running::class.java)
        registry.cancelPrerender("a")
        advanceUntilIdle()
        assertThat(registry.state("a").value.prerender).isEqualTo(PrerenderState.Idle)
        a.session.release()
        b.session.release()
    }

    @Test
    fun elNombreDeCarpetaDeUnProyectoEsEstableSeguroYDistintoPorProyecto() {
        val first = PrerenderFolders.nameOf("../../etc/passwd")
        assertThat(first).matches("[0-9a-f]{32}")
        assertThat(PrerenderFolders.nameOf("../../etc/passwd")).isEqualTo(first)
        assertThat(PrerenderFolders.nameOf("otro")).isNotEqualTo(first)
    }
}
