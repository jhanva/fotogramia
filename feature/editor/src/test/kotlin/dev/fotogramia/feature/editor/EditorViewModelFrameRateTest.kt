package dev.fotogramia.feature.editor

import android.net.Uri
import android.view.SurfaceView
import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import dev.fotogramia.core.common.AppDispatchers
import dev.fotogramia.core.media.MediaAccess
import dev.fotogramia.core.media.MediaDerivatives
import dev.fotogramia.core.media.MediaIntelligence
import dev.fotogramia.core.media.MediaProbe
import dev.fotogramia.core.media.MediaProbeException
import dev.fotogramia.core.media.ProbedMedia
import dev.fotogramia.core.storage.ProjectStore
import dev.fotogramia.core.storage.TemplateStore
import dev.fotogramia.engine.model.CanvasPreset
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.FrameRates
import dev.fotogramia.engine.model.MeasuredFrameRate
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.NewProject
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.SpokenWord
import dev.fotogramia.engine.playback.PlaybackState
import dev.fotogramia.engine.playback.PreviewEngine
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Doble del reproductor que limita la posición como el real (`CompositionPreviewEngine`): tanto
 * al cargar un proyecto como al saltar, a `[0, duración - 1]`. Solo existe en pruebas.
 */
private class FrClampingPreview : PreviewEngine {
    override val state = MutableStateFlow(PlaybackState())
    val seeks = mutableListOf<Long>()

    private fun lastUs(durationUs: Long) = (durationUs - 1).coerceAtLeast(0)

    override fun setProject(project: Project) {
        state.update { it.copy(durationUs = project.durationUs, positionUs = it.positionUs.coerceIn(0, lastUs(project.durationUs))) }
    }

    override fun attach(surfaceView: SurfaceView) = Unit
    override fun detach(surfaceView: SurfaceView) = Unit
    override fun play() = state.update { it.copy(isPlaying = true) }
    override fun pause() = state.update { it.copy(isPlaying = false) }

    override fun seekTo(positionUs: Long, scrubbing: Boolean) {
        seeks += positionUs
        state.update { it.copy(positionUs = positionUs.coerceIn(0, lastUs(it.durationUs))) }
    }

    override fun release() = Unit
}

private class FrAvailableAccess : MediaAccess {
    override fun persistReadPermission(uri: Uri) = true
    override suspend fun isAvailable(uri: Uri) = true
    override suspend fun missing(media: List<MediaRef>) = emptySet<String>()
}

/** Doble de la medición: devuelve [rates] por medio, puede esperar a [gate] y fallar con [failing]. */
private class FrProbe(
    val rates: Map<String, MeasuredFrameRate?> = emptyMap(),
    val gate: CompletableDeferred<Unit>? = null,
    val failing: MutableSet<String> = mutableSetOf(),
) : MediaProbe {
    val measured = mutableListOf<String>()

    override suspend fun probe(uri: Uri, id: String): ProbedMedia = error("No se usa en estas pruebas")

    override suspend fun probeFrameRate(media: MediaRef): MeasuredFrameRate? {
        measured += media.id
        gate?.await()
        if (media.id in failing) throw MediaProbeException("No se pudo leer el medio")
        return rates[media.id]
    }
}

private class FrNoDerivatives : MediaDerivatives {
    override suspend fun extractFrame(media: MediaRef, sourceUs: Long, output: File): Pair<Int, Int> = error("No se usa en estas pruebas")
    override suspend fun buildReversed(media: MediaRef, output: File, onProgress: (Int) -> Unit) = error("No se usa en estas pruebas")
    override suspend fun copyText(uri: String, output: File): String = error("No se usa en estas pruebas")
    override suspend fun writeText(uri: String, text: String) = error("No se usa en estas pruebas")
}

private class FrNoIntelligence : MediaIntelligence {
    override suspend fun transcribe(
        media: MediaRef,
        sourceStartUs: Long,
        sourceEndUs: Long,
        language: String,
        onProgress: (Float) -> Unit,
    ): List<SpokenWord> = error("No se usa en estas pruebas")

    override suspend fun faceCenters(media: MediaRef, sourceTimesUs: List<Long>, onProgress: (Float) -> Unit): List<Float?> =
        error("No se usa en estas pruebas")

    override suspend fun upscale(media: MediaRef, output: File, onProgress: (Float) -> Unit): Pair<Int, Int> =
        error("No se usa en estas pruebas")
}

/** Frecuencia de cuadros desde el editor: fija, automática, deshacer y sin cambios silenciosos. */
@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelFrameRateTest {

    @get:Rule val folder = TemporaryFolder()
    private val dispatcher = StandardTestDispatcher()
    private val preview = FrClampingPreview()
    private lateinit var store: ProjectStore
    private lateinit var templates: TemplateStore
    private var counter = 0

    // Video de 59,65 cuadros por segundo, como el de la fuente medida.
    private val video = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 10_000_000, hasAudio = true, frameRateNum = 1193, frameRateDen = 20)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        store = ProjectStore(folder.root)
        templates = TemplateStore(folder.newFolder("templates"))
        val base = NewProject.create("p", "Prueba", CanvasPreset.VERTICAL)
        val clips = listOf(Clip("a", "v", 0, 0, 4_000_000))
        store.save(base.copy(media = listOf(video), tracks = listOf(base.tracks.single().copy(clips = clips))))
        // Proyecto existente: dos videos importados antes de medir la frecuencia, ninguno medido.
        val old = NewProject.create("old", "Antiguo", CanvasPreset.VERTICAL)
        val oldClips = listOf(Clip("a", "u1", 0, 0, 4_000_000), Clip("b", "u2", 4_000_000, 0, 4_000_000))
        store.save(old.copy(media = listOf(unmeasured("u1"), unmeasured("u2")), tracks = listOf(old.tracks.single().copy(clips = oldClips))))
    }

    private fun unmeasured(id: String) = MediaRef(id, "content://$id", MediaKind.VIDEO, durationUs = 10_000_000, hasAudio = true)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(probe: FrProbe = FrProbe(), projectId: String = "p") = EditorViewModel(
        SavedStateHandle(mapOf(EditorViewModel.ARG_PROJECT_ID to projectId)),
        store, templates, probe, FrAvailableAccess(), preview,
        AppDispatchers(dispatcher, dispatcher),
        FrNoDerivatives(),
        FrNoIntelligence(),
    ) { "n${++counter}" }

    private fun EditorViewModel.canvas() = state.value.project!!.canvas

    @Test
    fun `un proyecto existente conserva sus 30 aunque el video sea de 59,65`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        assertThat(vm.canvas().frameRateNum).isEqualTo(30)
        assertThat(vm.canvas().frameRateAuto).isFalse()
        assertThat(vm.state.value.canUndo).isFalse()
    }

    @Test
    fun `elegir una frecuencia fija, el automatico y deshacer`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.setFrameRate(25)
        assertThat(vm.canvas().frameRateNum).isEqualTo(25)
        vm.setFrameRate(25) // sin cambio: no añade otro paso
        vm.setFrameRate(null)
        assertThat(vm.canvas().frameRateAuto).isTrue()
        assertThat(vm.canvas().frameRateNum).isEqualTo(FrameRates.nearestPreset(59.65))
        assertThat(vm.canvas().frameRateNum).isEqualTo(60)
        vm.setFrameRate(null)
        vm.undo()
        assertThat(vm.canvas().frameRateAuto).isFalse()
        assertThat(vm.canvas().frameRateNum).isEqualTo(25)
        vm.undo()
        assertThat(vm.canvas().frameRateNum).isEqualTo(30)
        assertThat(vm.state.value.canUndo).isFalse()
    }

    @Test
    fun `cambiar el formato no toca la frecuencia ni el modo`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.setFrameRate(null)
        vm.setCanvas(CanvasPreset.HORIZONTAL)
        assertThat(vm.canvas().width).isEqualTo(1920)
        assertThat(vm.canvas().frameRateNum).isEqualTo(60)
        assertThat(vm.canvas().frameRateAuto).isTrue()
    }

    // --- Medios existentes sin frecuencia medida ---

    private val sixty = MeasuredFrameRate(60, 1)

    @Test
    fun `abrir un proyecto existente no mide ni modifica el documento`() = runTest(dispatcher) {
        val probe = FrProbe(rates = mapOf("u1" to sixty))
        val vm = viewModel(probe, "old")
        advanceUntilIdle()
        assertThat(probe.measured).isEmpty()
        assertThat(vm.state.value.canUndo).isFalse()
        assertThat(vm.canvas().frameRateNum).isEqualTo(30)
        assertThat(vm.canvas().frameRateAuto).isFalse()
        assertThat(vm.state.value.project!!.media.none { it.frameRateKnown }).isTrue()
        assertThat(store.load("old").project.media.none { it.frameRateKnown }).isTrue()
    }

    @Test
    fun `el automatico mide en segundo plano, anota la frecuencia y deshace en un paso`() = runTest(dispatcher) {
        val probe = FrProbe(rates = mapOf("u1" to sixty, "u2" to MeasuredFrameRate(25, 1)))
        val vm = viewModel(probe, "old")
        advanceUntilIdle()
        vm.setFrameRate(null)
        // La medición no bloquea: hasta que corre el segundo plano nada cambia.
        assertThat(vm.canvas().frameRateAuto).isFalse()
        advanceUntilIdle()
        assertThat(probe.measured).containsExactly("u1", "u2")
        assertThat(vm.canvas().frameRateAuto).isTrue()
        assertThat(vm.canvas().frameRateNum).isEqualTo(60)
        assertThat(vm.state.value.project!!.media.map { it.frameRateNum }).containsExactly(60, 25).inOrder()
        assertThat(vm.state.value.message).isNull()
        vm.undo()
        assertThat(vm.canvas().frameRateAuto).isFalse()
        assertThat(vm.canvas().frameRateNum).isEqualTo(30)
        assertThat(vm.state.value.project!!.media.none { it.frameRateKnown }).isTrue()
        assertThat(vm.state.value.canUndo).isFalse()
    }

    @Test
    fun `la edicion hecha mientras se mide se conserva`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val vm = viewModel(FrProbe(rates = mapOf("u1" to sixty), gate = gate), "old")
        advanceUntilIdle()
        vm.setFrameRate(null)
        advanceUntilIdle() // la medición queda esperando
        vm.setCanvas(CanvasPreset.HORIZONTAL)
        assertThat(vm.canvas().width).isEqualTo(1920)
        gate.complete(Unit)
        advanceUntilIdle()
        assertThat(vm.canvas().width).isEqualTo(1920)
        assertThat(vm.canvas().frameRateAuto).isTrue()
        assertThat(vm.canvas().frameRateNum).isEqualTo(60)
        assertThat(vm.state.value.project!!.media.first { it.id == "u1" }.frameRateNum).isEqualTo(60)
    }

    @Test
    fun `elegir una frecuencia fija mientras se mide cancela el automatico`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val vm = viewModel(FrProbe(rates = mapOf("u1" to sixty), gate = gate), "old")
        advanceUntilIdle()
        vm.setFrameRate(null)
        advanceUntilIdle()
        vm.setFrameRate(24)
        gate.complete(Unit)
        advanceUntilIdle()
        assertThat(vm.canvas().frameRateNum).isEqualTo(24)
        assertThat(vm.canvas().frameRateAuto).isFalse()
        assertThat(vm.state.value.project!!.media.none { it.frameRateKnown }).isTrue()
    }

    @Test
    fun `si un medio no se puede medir el automatico se activa con los demas y avisa`() = runTest(dispatcher) {
        val probe = FrProbe(rates = mapOf("u2" to MeasuredFrameRate(50, 1)), failing = mutableSetOf("u1"))
        val vm = viewModel(probe, "old")
        advanceUntilIdle()
        vm.setFrameRate(null)
        advanceUntilIdle()
        assertThat(vm.canvas().frameRateAuto).isTrue()
        // Manda el primer video con medida conocida: el segundo.
        assertThat(vm.canvas().frameRateNum).isEqualTo(50)
        val media = vm.state.value.project!!.media.associateBy { it.id }
        assertThat(media.getValue("u1").frameRateKnown).isFalse()
        assertThat(media.getValue("u2").frameRateNum).isEqualTo(50)
        assertThat(vm.state.value.message).contains("un video")
    }

    @Test
    fun `si ninguno se puede medir el lienzo se queda como estaba y avisa`() = runTest(dispatcher) {
        val probe = FrProbe(failing = mutableSetOf("u1"), rates = mapOf("u2" to null))
        val vm = viewModel(probe, "old")
        advanceUntilIdle()
        vm.setFrameRate(null)
        advanceUntilIdle()
        assertThat(vm.canvas().frameRateAuto).isTrue()
        assertThat(vm.canvas().frameRateNum).isEqualTo(30)
        assertThat(vm.state.value.project!!.media.none { it.frameRateKnown }).isTrue()
        assertThat(vm.state.value.message).contains("2 videos")
    }

    @Test
    fun `con el automatico ya activo volver a elegirlo mide lo que quedo sin medida`() = runTest(dispatcher) {
        val probe = FrProbe(rates = mapOf("u1" to sixty, "u2" to sixty), failing = mutableSetOf("u1", "u2"))
        val vm = viewModel(probe, "old")
        advanceUntilIdle()
        vm.setFrameRate(null)
        advanceUntilIdle()
        assertThat(vm.canvas().frameRateAuto).isTrue()
        assertThat(vm.canvas().frameRateNum).isEqualTo(30)
        probe.failing.clear()
        vm.setFrameRate(null)
        advanceUntilIdle()
        assertThat(vm.canvas().frameRateNum).isEqualTo(60)
        assertThat(vm.state.value.project!!.media.all { it.frameRateKnown }).isTrue()
        // Con todo medido, elegirlo otra vez no mide ni cambia nada.
        val calls = probe.measured.size
        vm.setFrameRate(null)
        advanceUntilIdle()
        assertThat(probe.measured).hasSize(calls)
    }
}
