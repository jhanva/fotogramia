package dev.fotogramia.feature.editor

import android.net.Uri
import android.view.SurfaceView
import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import dev.fotogramia.core.common.AppDispatchers
import dev.fotogramia.core.media.MediaAccess
import dev.fotogramia.core.media.MediaProbe
import dev.fotogramia.core.media.ProbedMedia
import dev.fotogramia.core.storage.ProjectStore
import dev.fotogramia.core.storage.TemplateStore
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Background
import dev.fotogramia.engine.model.CanvasPreset
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.TextAnimationType
import dev.fotogramia.engine.model.TextTemplates
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.NewProject
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TransitionType
import dev.fotogramia.engine.model.edit.MainTrack
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.playback.PlaybackState
import dev.fotogramia.engine.playback.PreviewEngine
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

/** Dobles de prueba: solo existen en las pruebas, nunca en producción. */
private class FakePreview : PreviewEngine {
    val projects = mutableListOf<Project>()
    override val state = MutableStateFlow(PlaybackState())
    override fun setProject(project: Project) {
        projects += project
        state.update { it.copy(durationUs = project.durationUs) }
    }
    override fun attach(surfaceView: SurfaceView) = Unit
    override fun detach(surfaceView: SurfaceView) = Unit
    override fun play() = state.update { it.copy(isPlaying = true) }
    override fun pause() = state.update { it.copy(isPlaying = false) }
    val seeks = mutableListOf<Pair<Long, Boolean>>()
    override fun seekTo(positionUs: Long, scrubbing: Boolean) {
        seeks += positionUs to scrubbing
        state.update { it.copy(positionUs = positionUs) }
    }
    override fun release() = Unit
}

private class FakeAccess(var missing: Set<String> = emptySet()) : MediaAccess {
    override fun persistReadPermission(uri: Uri) = true
    override suspend fun isAvailable(uri: Uri) = true
    override suspend fun missing(media: List<MediaRef>) = missing.intersect(media.map { it.id }.toSet())
}

private class UnusedProbe : MediaProbe {
    override suspend fun probe(uri: Uri, id: String): ProbedMedia = error("No se usa en estas pruebas")
    override suspend fun probeFrameRate(media: dev.fotogramia.engine.model.MediaRef): dev.fotogramia.engine.model.MeasuredFrameRate? = error("No se usa en estas pruebas")
}

@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelTest {

    @get:Rule val folder = TemporaryFolder()
    private val dispatcher = StandardTestDispatcher()
    private lateinit var store: ProjectStore
    private lateinit var templates: TemplateStore
    private val preview = FakePreview()
    private val access = FakeAccess()
    private var counter = 0

    private val video = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 10_000_000, hasAudio = true)
    private val image = MediaRef("i", "content://i", MediaKind.IMAGE, durationUs = 0)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        store = ProjectStore(folder.root)
        templates = TemplateStore(folder.newFolder("templates"))
        val base = NewProject.create("p", "Prueba", CanvasPreset.VERTICAL)
        val clips = listOf(
            Clip("a", "v", 0, 0, 10_000_000),
            Clip("b", "i", 10_000_000, 0, 3_000_000),
        )
        store.save(base.copy(media = listOf(video, image), tracks = listOf(base.tracks.single().copy(clips = clips))))
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = EditorViewModel(
        SavedStateHandle(mapOf(EditorViewModel.ARG_PROJECT_ID to "p")),
        store, templates, UnusedProbe(), access, preview,
        AppDispatchers(dispatcher, dispatcher),
        UnusedDerivatives(),
        UnusedIntelligence(),
    ) { "n${++counter}" }

    @Test
    fun `al abrir carga el proyecto y lo envía a la previsualización`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        assertThat(vm.state.value.project?.name).isEqualTo("Prueba")
        assertThat(preview.projects.last().durationUs).isEqualTo(13_000_000)
        assertThat(vm.state.value.canUndo).isFalse()
    }

    @Test
    fun `dividir en el cabezal, deshacer y rehacer, con autoguardado`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.seekTo(4_000_000, scrubbing = false)
        vm.splitAtPlayhead()
        advanceUntilIdle()
        assertThat(vm.state.value.mainTrack!!.clips.map { it.id }).containsExactly("a", "n1", "b").inOrder()
        assertThat(store.load("p").project.tracks.single().clips).hasSize(3)
        assertThat(vm.state.value.undoLabel).isEqualTo("Dividir")

        vm.undo()
        advanceUntilIdle()
        assertThat(vm.state.value.mainTrack!!.clips).hasSize(2)
        assertThat(store.load("p").project.tracks.single().clips).hasSize(2)

        vm.redo()
        advanceUntilIdle()
        assertThat(vm.state.value.mainTrack!!.clips).hasSize(3)
    }

    @Test
    fun `borrar y duplicar actúan sobre la selección`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.select("b")
        vm.duplicateSelected()
        assertThat(vm.state.value.selectedClipId).isEqualTo("n1")
        assertThat(vm.state.value.project!!.durationUs).isEqualTo(16_000_000)
        vm.deleteSelected()
        assertThat(vm.state.value.selectedClipId).isNull()
        assertThat(vm.state.value.project!!.durationUs).isEqualTo(13_000_000)
    }

    @Test
    fun `la transición usa la duración por defecto y el primer clip la rechaza`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.select("a")
        vm.setTransition(TransitionType.CROSSFADE)
        assertThat(vm.state.value.message).isEqualTo("El primer clip no admite transición de entrada")
        vm.consumeMessage()
        vm.select("b")
        vm.setTransition(TransitionType.CROSSFADE)
        assertThat(vm.state.value.selectedClip!!.transitionIn!!.durationUs).isEqualTo(EditorViewModel.DEFAULT_TRANSITION_US)
        assertThat(vm.state.value.project!!.durationUs).isEqualTo(12_500_000)
    }

    @Test
    fun `la duración de la transición se elige y se limita a lo que cabe`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.select("a")
        assertThat(vm.state.value.transitionMaxUs).isNull()
        vm.select("b")
        val max = 3_000_000 - MainTrack.MIN_CLIP_DURATION_US
        assertThat(vm.state.value.transitionMaxUs).isEqualTo(max)
        vm.setTransition(TransitionType.WIPE_LEFT, 1_000_000)
        assertThat(vm.state.value.selectedClip!!.transitionIn).isEqualTo(Transition(TransitionType.WIPE_LEFT, 1_000_000))
        vm.setTransition(TransitionType.CROSSFADE, 9_000_000)
        assertThat(vm.state.value.selectedClip!!.transitionIn!!.durationUs).isEqualTo(max)
    }

    @Test
    fun `al cambiar el tamaño del visor en pausa se vuelve a dibujar el cuadro actual`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.seekTo(2_000_000, scrubbing = false)
        preview.seeks.clear()
        vm.redrawAfterResize()
        assertThat(preview.seeks).containsExactly(2_000_000L to false)
        vm.togglePlayback()
        preview.seeks.clear()
        vm.redrawAfterResize()
        assertThat(preview.seeks).isEmpty()
    }

    @Test
    fun `un error de edición se muestra como mensaje sin cambiar el historial`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.seekTo(10_000, scrubbing = false)
        vm.splitAtPlayhead()
        assertThat(vm.state.value.message).isEqualTo("El punto de corte está demasiado cerca de un extremo")
        assertThat(vm.state.value.canUndo).isFalse()
    }

    @Test
    fun `con medios faltantes no se compila la previsualización`() = runTest(dispatcher) {
        access.missing = setOf("v")
        val vm = viewModel()
        advanceUntilIdle()
        assertThat(vm.state.value.missingMediaIds).containsExactly("v")
        assertThat(preview.projects).isEmpty()
    }

    // --- Orden visual y gestión de pistas (ADR-0027) ---

    @Test
    fun `la timeline muestra texto y superposiciones sobre la principal y el audio debajo`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        val audio = vm.addTrack(TrackKind.AUDIO)!!
        val overlay = vm.addTrack(TrackKind.VIDEO)!!
        val text = vm.addTrack(TrackKind.TEXT)!!
        val state = vm.state.value
        assertThat(state.timelineTracks.map { it.id }).containsExactly(text, overlay, "main", audio).inOrder()
        assertThat(state.layerTracks.map { it.id }).containsExactly(text, overlay, audio).inOrder()
        // El documento no se reordena: la principal sigue siendo la primera de video.
        assertThat(state.project!!.tracks.map { it.id }).containsExactly("main", audio, overlay, text).inOrder()
        assertThat(state.mainTrack?.id).isEqualTo("main")
    }

    @Test
    fun `crear, renombrar, reordenar, bloquear y eliminar pistas se deshace paso a paso`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        val first = vm.addTrack(TrackKind.TEXT)!!
        val second = vm.addTrack(TrackKind.TEXT)!!
        assertThat(vm.state.value.timelineTracks.take(2).map { it.id }).containsExactly(second, first).inOrder()
        vm.moveTrack(first, -1)
        assertThat(vm.state.value.timelineTracks.take(2).map { it.id }).containsExactly(first, second).inOrder()
        assertThat(vm.state.value.undoLabel).isEqualTo("Subir pista")
        vm.renameTrack(first, "  Rótulos ")
        assertThat(vm.state.value.timelineTracks.first().name).isEqualTo("Rótulos")
        vm.toggleTrackLocked(first)
        assertThat(vm.state.value.timelineTracks.first().locked).isTrue()
        vm.toggleTrackLocked(first)
        vm.deleteTrack(second)
        assertThat(vm.state.value.project!!.tracks.map { it.id }).doesNotContain(second)
        assertThat(vm.state.value.undoLabel).isEqualTo("Eliminar pista")

        listOf("Eliminar pista", "Desbloquear pista", "Bloquear pista", "Renombrar pista", "Subir pista").forEach { label ->
            assertThat(vm.state.value.undoLabel).isEqualTo(label)
            vm.undo()
        }
        assertThat(vm.state.value.timelineTracks.take(2).map { it.id }).containsExactly(second, first).inOrder()
        vm.redo()
        assertThat(vm.state.value.timelineTracks.take(2).map { it.id }).containsExactly(first, second).inOrder()
    }

    @Test
    fun `las pistas creadas a mano se guardan vacias y se reabren`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        val id = vm.addTrack(TrackKind.VIDEO)!!
        vm.renameTrack(id, "Logo")
        advanceUntilIdle()
        val saved = store.load("p").project
        assertThat(saved.tracks.first { it.id == id }.let { it.name to it.manual }).isEqualTo("Logo" to true)
        assertThat(saved.mainTrack?.id).isEqualTo("main")
    }

    @Test
    fun `una pista bloqueada no admite mover clips y avisa`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.addText()
        val clip = vm.state.value.selectedClip!!
        val track = vm.state.value.selectedTrack!!
        vm.toggleTrackLocked(track.id)
        vm.moveInTime(clip.id, 1_000_000, null)
        assertThat(vm.state.value.message).isEqualTo("La pista está bloqueada")
        assertThat(vm.state.value.selectedClip?.timelineStartUs).isEqualTo(clip.timelineStartUs)
        vm.toggleTrackLocked(track.id)
        vm.moveInTime(clip.id, 1_000_000, null)
        assertThat(vm.state.value.selectedClip?.timelineStartUs).isEqualTo(1_000_000)
    }

    @Test
    fun `eliminar rechaza pistas con clips y la principal`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.addText()
        val track = vm.state.value.selectedTrack!!
        vm.deleteTrack(track.id)
        assertThat(vm.state.value.message).isEqualTo("Solo se eliminan pistas vacías")
        assertThat(vm.state.value.project!!.tracks.map { it.id }).contains(track.id)
        vm.deleteTrack("main")
        assertThat(vm.state.value.message).isEqualTo("La pista principal no se elimina")
    }

    @Test
    fun `el clip de texto sigue seleccionado al reordenar su pista`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.addText()
        val clipId = vm.state.value.selectedClipId
        val track = vm.state.value.selectedTrack!!
        vm.addTrack(TrackKind.TEXT)
        vm.moveTrack(track.id, -1)
        assertThat(vm.state.value.selectedClipId).isEqualTo(clipId)
        assertThat(vm.state.value.timelineTracks.first().id).isEqualTo(track.id)
    }

    @Test
    fun `silenciar la pista principal es deshacible`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.toggleMainTrackMuted()
        assertThat(vm.state.value.mainTrack!!.muted).isTrue()
        vm.undo()
        assertThat(vm.state.value.mainTrack!!.muted).isFalse()
    }

    @Test
    fun `texto nuevo en el cabezal, seleccionado y editable`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.seekTo(2_000_000, scrubbing = false)
        assertThat(vm.addText()).isTrue()
        val state = vm.state.value
        assertThat(state.selectedTrack?.kind).isEqualTo(TrackKind.TEXT)
        assertThat(state.selectedClip?.timelineStartUs).isEqualTo(2_000_000)
        assertThat(state.layerTracks.map { it.kind }).containsExactly(TrackKind.TEXT)
        vm.setText(TextSpec("Hola", bold = true))
        assertThat(vm.state.value.selectedClip?.text?.content).isEqualTo("Hola")
        assertThat(vm.state.value.undoLabel).isEqualTo("Editar texto")
    }

    @Test
    fun `plantilla de texto y guardar el proyecto como plantilla sin medios`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.addText()
        vm.setText(TextSpec("Hola"))
        vm.applyTextTemplate(TextTemplates.byId("rotulo")!!)
        val clip = vm.state.value.selectedClip!!
        assertThat(clip.text!!.content).isEqualTo("Hola")
        assertThat(clip.text!!.animationIn?.type).isEqualTo(TextAnimationType.SLIDE)
        assertThat(clip.transform.offsetY.constant).isEqualTo(-0.3f)
        assertThat(vm.state.value.undoLabel).isEqualTo("Plantilla de texto")
        vm.saveAsTemplate("  Rótulos ")
        advanceUntilIdle()
        val saved = templates.list().single()
        assertThat(saved.name).isEqualTo("Rótulos")
        assertThat(saved.textClipCount).isEqualTo(1)
        assertThat(templates.load(saved.id).media).isEmpty()
        assertThat(vm.state.value.message).isEqualTo("Plantilla \"Rótulos\" guardada")
    }

    @Test
    fun `transformar y audio del clip seleccionado`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.select("a")
        vm.setTransform(ClipTransform(scale = AnimatedValue.of(0.5f), flipHorizontal = true))
        vm.setClipAudio(AnimatedValue.of(0.5f), 1_000_000, 0)
        val clip = vm.state.value.selectedClip!!
        assertThat(clip.transform.flipHorizontal).isTrue()
        assertThat(clip.volume).isEqualTo(AnimatedValue.of(0.5f))
        assertThat(clip.fadeInUs).isEqualTo(1_000_000)
        assertThat(vm.state.value.transitionMaxUs).isNull()
    }

    @Test
    fun `separar audio deja el sonido anclado y seleccionado, y se deshace en un paso`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.select("a")
        vm.detachAudio()
        advanceUntilIdle()
        val project = vm.state.value.project!!
        val audio = vm.state.value.selectedClip!!
        assertThat(vm.state.value.selectedTrack!!.kind).isEqualTo(TrackKind.AUDIO)
        assertThat(audio.anchor?.clipId).isEqualTo("a")
        assertThat(project.clipHasSound(vm.state.value.mainTrack!!.clips.first { it.id == "a" })).isFalse()
        assertThat(vm.state.value.undoLabel).isEqualTo("Separar audio")
        assertThat(store.load("p").project.tracks).hasSize(2)

        // Mover el audio a mano deja un desfase; Resincronizar lo quita.
        vm.moveInTime(audio.id, 500_000, null)
        assertThat(vm.state.value.selectedClip!!.anchor?.offsetUs).isEqualTo(500_000)
        vm.resyncAnchor()
        assertThat(vm.state.value.selectedClip!!.timelineStartUs).isEqualTo(0)

        vm.undo()
        vm.undo()
        vm.undo()
        assertThat(vm.state.value.project!!.tracks).hasSize(1)
        assertThat(vm.state.value.project!!.clipHasSound(vm.state.value.mainTrack!!.clips.first())).isTrue()
    }

    @Test
    fun `quitar audio silencia el clip y otro toque lo devuelve`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.select("a")
        vm.toggleClipSound()
        assertThat(vm.state.value.selectedClip!!.volume.isZero).isTrue()
        vm.toggleClipSound()
        assertThat(vm.state.value.selectedClip!!.volume).isEqualTo(AnimatedValue.of(1f))
    }

    @Test
    fun `lienzo y fondo con deshacer`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.setCanvas(CanvasPreset.SQUARE)
        vm.setBackground(Background.Blur(30f))
        assertThat(vm.state.value.project!!.canvas.height).isEqualTo(1080)
        assertThat(vm.state.value.project!!.background).isEqualTo(Background.Blur(30f))
        vm.undo()
        assertThat(vm.state.value.project!!.background).isEqualTo(Background.DEFAULT)
    }

    @Test
    fun `pantalla dividida necesita dos clips de video bajo el cabezal`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.select("a")
        vm.applySplitScreen()
        assertThat(vm.state.value.message).isNotNull()
    }
}

/** Las pruebas de ViewModel no congelan ni invierten: esas rutas se prueban en el dispositivo. */
private class UnusedDerivatives : dev.fotogramia.core.media.MediaDerivatives {
    override suspend fun extractFrame(media: dev.fotogramia.engine.model.MediaRef, sourceUs: Long, output: java.io.File): Pair<Int, Int> =
        error("No se usa en estas pruebas")

    override suspend fun buildReversed(media: dev.fotogramia.engine.model.MediaRef, output: java.io.File, onProgress: (Int) -> Unit) =
        error("No se usa en estas pruebas")

    override suspend fun copyText(uri: String, output: java.io.File): String = error("No se usa en estas pruebas")

    override suspend fun writeText(uri: String, text: String) = error("No se usa en estas pruebas")
}

private class UnusedIntelligence : dev.fotogramia.core.media.MediaIntelligence {
    override suspend fun transcribe(
        media: dev.fotogramia.engine.model.MediaRef,
        sourceStartUs: Long,
        sourceEndUs: Long,
        language: String,
        onProgress: (Float) -> Unit,
    ): List<dev.fotogramia.engine.model.SpokenWord> = error("No se usa en estas pruebas")

    override suspend fun faceCenters(
        media: dev.fotogramia.engine.model.MediaRef,
        sourceTimesUs: List<Long>,
        onProgress: (Float) -> Unit,
    ): List<Float?> = error("No se usa en estas pruebas")

    override suspend fun upscale(
        media: dev.fotogramia.engine.model.MediaRef,
        output: java.io.File,
        onProgress: (Float) -> Unit,
    ): Pair<Int, Int> = error("No se usa en estas pruebas")
}
