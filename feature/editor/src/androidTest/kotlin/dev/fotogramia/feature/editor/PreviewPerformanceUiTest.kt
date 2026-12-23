package dev.fotogramia.feature.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fotogramia.core.designsystem.FotogramiaRoot
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.core.media.WaveformCache
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.playback.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Controles e indicadores del contrato de rendimiento de la vista previa dentro del editor: sin
 * capacidad no hay nada, con ella cada control llama a su acción y los indicadores salen del estado.
 */
@RunWith(AndroidJUnit4::class)
class PreviewPerformanceUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private val project = Project(
        id = "p", name = "Viaje", canvas = Canvas(1080, 1920),
        media = listOf(MediaRef("v", "file:///no-existe/video.mp4", MediaKind.VIDEO, 6_000_000, 1920, 1080, hasAudio = true)),
        tracks = listOf(
            Track("main", TrackKind.VIDEO, listOf(Clip("c1", "v", 0, 0, 3_000_000), Clip("c2", "v", 3_000_000, 3_000_000, 3_000_000))),
        ),
    )

    private val full = PreviewCapabilities(
        modes = PreviewMode.entries.toSet(),
        resolutions = PreviewResolution.entries.toSet(),
        prerender = true,
        clearCache = true,
        timelineStatus = true,
    )

    private val calls = mutableListOf<String>()
    private val actions = PreviewPerformanceActions(
        setMode = { calls += "modo:$it" },
        setResolution = { calls += "resolución:$it" },
        prerender = { calls += "prerender:$it" },
        cancelPrerender = { calls += "cancelar" },
        clearCache = { calls += "borrar" },
    )

    private fun show(performance: PreviewPerformanceUi?, selected: String? = null) {
        var state by mutableStateOf(EditorUiState(project = project, selectedClipId = selected))
        val playback = mutableStateOf(PlaybackState(durationUs = 6_000_000, isReady = true))
        rule.setContent {
            FotogramiaRoot {
                EditorScreen(
                    state = state,
                    playback = playback,
                    thumbnails = ThumbnailCache(context),
                    waveforms = WaveformCache(context),
                    onBack = {}, onExport = {}, onAddMedia = {}, onAddOverlay = {}, onAddAudio = {}, onRelink = {},
                    actions = noopActions(select = { state = state.copy(selectedClipId = it) }),
                    performance = performance,
                )
            }
        }
    }

    private fun ui(state: PreviewPerformanceState) = PreviewPerformanceUi(state, actions)

    @Test
    fun sinCapacidadNoSeMuestraNada() {
        show(performance = null)
        rule.onNodeWithContentDescription("Rendimiento de la vista previa").assertDoesNotExist()
        rule.onAllNodes(hasContentDescription("Vista previa:", substring = true)).assertCountEquals(0)
    }

    @Test
    fun cadaControlLlamaASuAccion() {
        show(ui(PreviewPerformanceState(capabilities = full, cacheBytes = 13_000_000)))
        rule.onNodeWithContentDescription("Rendimiento de la vista previa").performClick()
        rule.onNodeWithText("Calidad").performScrollTo().performClick()
        rule.onNodeWithText("720p").performScrollTo().performClick()
        rule.onNodeWithText("Preparar proyecto").performScrollTo().performClick()
        rule.onNodeWithText("Borrar caché").performScrollTo().performClick()
        assertEquals(listOf("modo:QUALITY", "resolución:P720", "prerender:${PrerenderScope.Whole}", "borrar"), calls)
    }

    @Test
    fun elTramoSoloSeOfreceConUnClipSeleccionado() {
        show(ui(PreviewPerformanceState(capabilities = full)), selected = "c2")
        rule.onNodeWithContentDescription("Rendimiento de la vista previa").performClick()
        rule.onNodeWithText("Preparar tramo del clip").performScrollTo().performClick()
        assertEquals(listOf("prerender:${PrerenderScope.Range(3_000_000, 6_000_000)}"), calls)
    }

    @Test
    fun conPrerenderEnMarchaSeVeElProgresoYSePuedeCancelar() {
        val running = PrerenderState.Running(PrerenderScope.Whole, 0.4f)
        show(ui(PreviewPerformanceState(capabilities = full, prerender = running)))
        rule.onNodeWithText("Preparando el proyecto 40 %").assertIsDisplayed()
        rule.onNodeWithText("Cancelar").performClick()
        assertEquals(listOf("cancelar"), calls)
    }

    @Test
    fun laLeyendaSaleDeLosTramosInformados() {
        val segments = listOf(
            PreviewSegment(0, 3_000_000, PreviewSegmentStatus.READY),
            PreviewSegment(3_000_000, 4_500_000, PreviewSegmentStatus.INSUFFICIENT),
        )
        show(ui(PreviewPerformanceState(capabilities = PreviewCapabilities(timelineStatus = true), segments = segments)))
        rule.onNode(hasContentDescription("Vista previa: preparado 3.0 s; rendimiento insuficiente 1.5 s, de 6.0 s de proyecto"))
            .assertIsDisplayed()
        // Sin capacidad de panel no hay botón en el visor.
        rule.onNodeWithContentDescription("Rendimiento de la vista previa").assertDoesNotExist()
        rule.onNode(hasText("Procesando", substring = true)).assertDoesNotExist()
    }
}
