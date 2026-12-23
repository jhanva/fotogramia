package dev.fotogramia.feature.editor

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Test

/** Capacidad de prueba: registra las llamadas y emite el estado que se le ponga. */
private class RecordingPerformance : PreviewPerformance {
    val flow = MutableStateFlow(PreviewPerformanceState())
    val calls = mutableListOf<String>()
    var prerenderedProject: Project? = null

    override fun state(projectId: String): StateFlow<PreviewPerformanceState> = flow

    override fun setMode(projectId: String, mode: PreviewMode) {
        calls += "modo:$projectId:$mode"
    }

    override fun setResolution(projectId: String, resolution: PreviewResolution) {
        calls += "resolución:$projectId:$resolution"
    }

    override fun prerender(project: Project, scope: PrerenderScope) {
        prerenderedProject = project
        calls += "prerender:${project.id}:$scope"
    }

    override fun cancelPrerender(projectId: String) {
        calls += "cancelar:$projectId"
    }

    override fun clearCache(projectId: String) {
        calls += "borrar:$projectId"
    }
}

class PreviewPerformanceContractTest {

    private fun project(id: String = "p1", clipEndUs: Long = 4_000_000) = Project(
        id = id, name = "p", canvas = Canvas(1080, 1920),
        tracks = listOf(Track("main", TrackKind.VIDEO, listOf(Clip("a", "m", 0, 0, clipEndUs)))),
    )

    @Test
    fun `sin capacidades declaradas no hay nada que mostrar`() {
        val caps = PreviewCapabilities.NONE
        assertThat(caps.available).isFalse()
        assertThat(caps.hasPanel).isFalse()
        assertThat(PreviewPerformanceState().capabilities.available).isFalse()
    }

    @Test
    fun `un selector con una sola opcion no es una eleccion`() {
        val one = PreviewCapabilities(modes = setOf(PreviewMode.AUTO), resolutions = setOf(PreviewResolution.P720))
        assertThat(one.hasModes).isFalse()
        assertThat(one.hasResolutions).isFalse()
        assertThat(one.available).isFalse()
        val two = PreviewCapabilities(modes = setOf(PreviewMode.AUTO, PreviewMode.QUALITY))
        assertThat(two.hasModes).isTrue()
        assertThat(two.available).isTrue()
    }

    @Test
    fun `los indicadores de la linea de tiempo no abren panel`() {
        val caps = PreviewCapabilities(timelineStatus = true)
        assertThat(caps.available).isTrue()
        assertThat(caps.hasPanel).isFalse()
        val prerender = PreviewCapabilities(prerender = true)
        assertThat(prerender.hasPanel).isTrue()
        assertThat(PreviewCapabilities(clearCache = true).hasPanel).isTrue()
    }

    @Test
    fun `las acciones llevan el proyecto abierto a la capacidad`() {
        val capability = RecordingPerformance()
        val actions = PreviewPerformanceActions.bind(capability, "p1") { project("p1") }
        actions.setMode(PreviewMode.PERFORMANCE)
        actions.setResolution(PreviewResolution.P480)
        actions.cancelPrerender()
        actions.clearCache()
        assertThat(capability.calls).containsExactly(
            "modo:p1:PERFORMANCE", "resolución:p1:P480", "cancelar:p1", "borrar:p1",
        ).inOrder()
    }

    @Test
    fun `el prerender entrega la instantanea vigente y no la del momento de ligar`() {
        val capability = RecordingPerformance()
        var current = project(clipEndUs = 4_000_000)
        val actions = PreviewPerformanceActions.bind(capability, "p1") { current }
        current = project(clipEndUs = 9_000_000)
        actions.prerender(PrerenderScope.Range(1_000_000, 3_000_000))
        assertThat(capability.prerenderedProject?.durationUs).isEqualTo(9_000_000)
        assertThat(capability.calls).containsExactly("prerender:p1:Range(startUs=1000000, endUs=3000000)")
    }

    @Test
    fun `sin proyecto o con otro proyecto no se pide ningun prerender`() {
        val capability = RecordingPerformance()
        PreviewPerformanceActions.bind(capability, "p1") { null }.prerender(PrerenderScope.Whole)
        PreviewPerformanceActions.bind(capability, "p1") { project("otro") }.prerender(PrerenderScope.Whole)
        assertThat(capability.calls).isEmpty()
    }

    @Test
    fun `los tramos solo se pintan si el motor declara indicadores`() {
        val segments = listOf(PreviewSegment(0, 2_000_000, PreviewSegmentStatus.READY))
        val actions = PreviewPerformanceActions.bind(RecordingPerformance(), "p1") { null }
        val declared = PreviewPerformanceUi(
            PreviewPerformanceState(capabilities = PreviewCapabilities(timelineStatus = true), segments = segments), actions,
        )
        assertThat(declared.statusMap(4_000_000)?.segments).isEqualTo(segments)
        val undeclared = PreviewPerformanceUi(
            PreviewPerformanceState(capabilities = PreviewCapabilities(prerender = true), segments = segments), actions,
        )
        assertThat(undeclared.statusMap(4_000_000)).isNull()
        val empty = PreviewPerformanceUi(PreviewPerformanceState(capabilities = PreviewCapabilities(timelineStatus = true)), actions)
        assertThat(empty.statusMap(4_000_000)).isNull()
    }

    @Test
    fun `lectura de la cache segun lo que se sabe`() {
        assertThat(cacheReading(PreviewPerformanceState(cacheBytes = null))).isEqualTo("Caché: tamaño desconocido")
        assertThat(cacheReading(PreviewPerformanceState(cacheBytes = 0))).isEqualTo("Caché vacía")
        assertThat(cacheReading(PreviewPerformanceState(cacheBytes = 13_000_000))).isEqualTo("Caché: 12.4 MB")
        assertThat(cacheReading(PreviewPerformanceState(cacheBytes = 13_000_000, clearingCache = true))).isEqualTo("Borrando caché...")
    }

    @Test
    fun `el estado informa si hay un prerender en marcha`() {
        assertThat(PreviewPerformanceState().prerendering).isFalse()
        assertThat(PreviewPerformanceState(prerender = PrerenderState.Failed(PrerenderScope.Whole, "sin espacio")).prerendering).isFalse()
        assertThat(PreviewPerformanceState(prerender = PrerenderState.Running(PrerenderScope.Whole, null)).prerendering).isTrue()
    }
}
