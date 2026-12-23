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
import dev.fotogramia.core.media.ProbedMedia
import dev.fotogramia.core.storage.ProjectStore
import dev.fotogramia.core.storage.TemplateStore
import dev.fotogramia.engine.model.CanvasPreset
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.NewProject
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.SpokenWord
import dev.fotogramia.engine.playback.PlaybackState
import dev.fotogramia.engine.playback.PreviewEngine
import java.io.File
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
private class ClampingPreview : PreviewEngine {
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

private class AvailableAccess : MediaAccess {
    override fun persistReadPermission(uri: Uri) = true
    override suspend fun isAvailable(uri: Uri) = true
    override suspend fun missing(media: List<MediaRef>) = emptySet<String>()
}

private class NoProbe : MediaProbe {
    override suspend fun probe(uri: Uri, id: String): ProbedMedia = error("No se usa en estas pruebas")
    override suspend fun probeFrameRate(media: dev.fotogramia.engine.model.MediaRef): dev.fotogramia.engine.model.MeasuredFrameRate? = error("No se usa en estas pruebas")
}

private class NoDerivatives : MediaDerivatives {
    override suspend fun extractFrame(media: MediaRef, sourceUs: Long, output: File): Pair<Int, Int> = error("No se usa en estas pruebas")
    override suspend fun buildReversed(media: MediaRef, output: File, onProgress: (Int) -> Unit) = error("No se usa en estas pruebas")
    override suspend fun copyText(uri: String, output: File): String = error("No se usa en estas pruebas")
    override suspend fun writeText(uri: String, text: String) = error("No se usa en estas pruebas")
}

private class NoIntelligence : MediaIntelligence {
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

/** Posición del cabezal tras borrar un clip, y su comportamiento con deshacer y rehacer. */
@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelDeleteTest {

    @get:Rule val folder = TemporaryFolder()
    private val dispatcher = StandardTestDispatcher()
    private val preview = ClampingPreview()
    private lateinit var store: ProjectStore
    private lateinit var templates: TemplateStore
    private var counter = 0

    private val video = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 10_000_000, hasAudio = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        store = ProjectStore(folder.root)
        templates = TemplateStore(folder.newFolder("templates"))
        // Tres clips seguidos: a 0-4 s, b 4-10 s, c 10-13 s.
        val base = NewProject.create("p", "Prueba", CanvasPreset.VERTICAL)
        val clips = listOf(
            Clip("a", "v", 0, 0, 4_000_000),
            Clip("b", "v", 4_000_000, 4_000_000, 6_000_000),
            Clip("c", "v", 10_000_000, 0, 3_000_000),
        )
        store.save(base.copy(media = listOf(video), tracks = listOf(base.tracks.single().copy(clips = clips))))
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = EditorViewModel(
        SavedStateHandle(mapOf(EditorViewModel.ARG_PROJECT_ID to "p")),
        store, templates, NoProbe(), AvailableAccess(), preview,
        AppDispatchers(dispatcher, dispatcher),
        NoDerivatives(),
        NoIntelligence(),
    ) { "n${++counter}" }

    private fun EditorViewModel.positionUs() = playback.value.positionUs

    @Test
    fun `borrar un clip intermedio deja el cabezal en la unión, desde cualquier posición`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.seekTo(12_000_000, scrubbing = false)
        vm.select("b")
        vm.deleteSelected()
        assertThat(vm.state.value.mainTrack!!.clips.map { it.id }).containsExactly("a", "c").inOrder()
        assertThat(vm.state.value.project!!.durationUs).isEqualTo(7_000_000)
        assertThat(vm.positionUs()).isEqualTo(4_000_000)
        assertThat(vm.state.value.selectedClipId).isNull()
    }

    @Test
    fun `borrar el primer clip deja el cabezal en cero`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.seekTo(9_000_000, scrubbing = false)
        vm.select("a")
        vm.deleteSelected()
        assertThat(vm.positionUs()).isEqualTo(0)
    }

    @Test
    fun `borrar el último clip deja el cabezal en el final, limitado a la nueva duración`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.seekTo(12_000_000, scrubbing = false)
        vm.select("c")
        vm.deleteSelected()
        val durationUs = vm.state.value.project!!.durationUs
        assertThat(durationUs).isEqualTo(10_000_000)
        // El reproductor no pasa de su último instante: no hay posición por encima de la duración.
        assertThat(vm.positionUs()).isEqualTo(durationUs - 1)
        assertThat(vm.positionUs()).isAtMost(durationUs)
    }

    @Test
    fun `borrar el único clip que queda deja el cabezal en cero y el proyecto vacío`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.seekTo(12_000_000, scrubbing = false)
        listOf("c", "b", "a").forEach {
            vm.select(it)
            vm.deleteSelected()
        }
        assertThat(vm.state.value.mainTrack!!.clips).isEmpty()
        assertThat(vm.state.value.project!!.durationUs).isEqualTo(0)
        assertThat(vm.positionUs()).isEqualTo(0)
    }

    @Test
    fun `sin selección borrar no mueve el cabezal ni toca el historial`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.seekTo(5_000_000, scrubbing = false)
        preview.seeks.clear()
        vm.deleteSelected()
        assertThat(preview.seeks).isEmpty()
        assertThat(vm.positionUs()).isEqualTo(5_000_000)
        assertThat(vm.state.value.canUndo).isFalse()
    }

    @Test
    fun `con el cabezal ya en la unión no se repite el salto`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.seekTo(4_000_000, scrubbing = false)
        preview.seeks.clear()
        vm.select("b")
        vm.deleteSelected()
        assertThat(preview.seeks).isEmpty()
        assertThat(vm.positionUs()).isEqualTo(4_000_000)
    }

    @Test
    fun `el salto del borrado es definitivo, no un arrastre`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.seekTo(12_000_000, scrubbing = false)
        vm.select("b")
        vm.deleteSelected()
        assertThat(preview.seeks.last()).isEqualTo(4_000_000)
    }

    @Test
    fun `deshacer devuelve el clip en la unión donde está el cabezal y rehacer conserva la posición válida`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.seekTo(12_000_000, scrubbing = false)
        vm.select("b")
        vm.deleteSelected()
        assertThat(vm.positionUs()).isEqualTo(4_000_000)

        vm.undo()
        advanceUntilIdle()
        assertThat(vm.state.value.mainTrack!!.clips.map { it.id }).containsExactly("a", "b", "c").inOrder()
        assertThat(vm.state.value.mainTrack!!.clips[1].timelineStartUs).isEqualTo(4_000_000)
        assertThat(vm.positionUs()).isEqualTo(4_000_000)

        vm.redo()
        advanceUntilIdle()
        assertThat(vm.state.value.mainTrack!!.clips.map { it.id }).containsExactly("a", "c").inOrder()
        assertThat(vm.positionUs()).isEqualTo(4_000_000)
    }

    @Test
    fun `rehacer un borrado con el cabezal más allá del nuevo final lo limita a la duración`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.select("b")
        vm.deleteSelected()
        vm.undo()
        advanceUntilIdle()
        vm.seekTo(12_500_000, scrubbing = false)
        vm.redo()
        advanceUntilIdle()
        val durationUs = vm.state.value.project!!.durationUs
        assertThat(durationUs).isEqualTo(7_000_000)
        assertThat(vm.positionUs()).isAtMost(durationUs)
    }

    @Test
    fun `el borrado queda en un solo paso de deshacer y se guarda`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.select("b")
        vm.deleteSelected()
        advanceUntilIdle()
        assertThat(vm.state.value.undoLabel).isEqualTo("Borrar")
        assertThat(store.load("p").project.tracks.single().clips.map { it.id }).containsExactly("a", "c").inOrder()
        vm.undo()
        advanceUntilIdle()
        assertThat(vm.state.value.canUndo).isFalse()
        assertThat(store.load("p").project.tracks.single().clips).hasSize(3)
    }
}
