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
import dev.fotogramia.engine.model.KaraokeStyle
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.NewProject
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.SpokenWord
import dev.fotogramia.engine.model.SubtitleBuilder
import dev.fotogramia.engine.model.SubtitleStyle
import dev.fotogramia.engine.model.SubtitleStyles
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.playback.PlaybackState
import dev.fotogramia.engine.playback.PreviewEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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
import java.io.File

/** Subtítulos en el editor: generar con un estilo y cambiarlo sin transcribir de nuevo. */
@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelSubtitlesTest {

    @get:Rule val folder = TemporaryFolder()
    private val dispatcher = StandardTestDispatcher()
    private val speech = SubtitleCountingSpeech()
    private var counter = 0

    private val video = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 10_000_000, hasAudio = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        val base = NewProject.create("p", "Prueba", CanvasPreset.VERTICAL)
        ProjectStore(folder.root).save(
            base.copy(media = listOf(video), tracks = listOf(base.tracks.single().copy(clips = listOf(Clip("a", "v", 0, 0, 10_000_000))))),
        )
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = EditorViewModel(
        SavedStateHandle(mapOf(EditorViewModel.ARG_PROJECT_ID to "p")),
        ProjectStore(folder.root), TemplateStore(folder.newFolder("templates")), SubtitleNoProbe(), SubtitleAllAvailable(), SubtitleQuietPreview(),
        AppDispatchers(dispatcher, dispatcher),
        SubtitleNoDerivatives(),
        speech,
    ) { "n${++counter}" }

    private fun Project.subtitles() = tracks.first { it.kind == TrackKind.TEXT }

    @Test
    fun `generar subtitulos usa el estilo elegido y guarda el tiempo de las palabras`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        val style = SubtitleStyles.byId("impacto")!!
        vm.generateSubtitles("es", style)
        advanceUntilIdle()
        val track = vm.state.value.project!!.subtitles()
        assertThat(track.clips.map { it.text!!.content }).containsExactly("Hola a", "todos los", "que miran").inOrder()
        val spec = track.clips.first().text!!
        assertThat(spec.karaoke!!.style).isEqualTo(KaraokeStyle.WORD)
        assertThat(spec.karaoke!!.highlightScale).isEqualTo(style.highlightScale)
        assertThat(spec.sizeFraction).isEqualTo(style.text.sizeFraction)
        assertThat(speech.calls).isEqualTo(1)
    }

    @Test
    fun `cambiar el estilo no transcribe de nuevo y conserva los tiempos`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.generateSubtitles("es", SubtitleStyle.DEFAULT)
        advanceUntilIdle()
        val before = vm.state.value.project!!.subtitles()
        val words = SubtitleBuilder.wordsOf(before)
        assertThat(words).isEqualTo(speech.words)

        vm.restyleSubtitles(SubtitleStyles.byId("pastilla")!!)
        advanceUntilIdle()
        val after = vm.state.value.project!!.subtitles()
        assertThat(speech.calls).isEqualTo(1)
        assertThat(SubtitleBuilder.wordsOf(after)).isEqualTo(words)
        assertThat(after.clips.first().text!!.karaoke!!.highlightBackground).isEqualTo(SubtitleStyles.byId("pastilla")!!.highlightBackground)
        assertThat(after.clips.map { it.text!!.content.lines().size }.max()).isEqualTo(1)
        assertThat(vm.state.value.undoLabel).isEqualTo("Agrupar subtítulos")

        vm.undo()
        advanceUntilIdle()
        assertThat(vm.state.value.project!!.subtitles()).isEqualTo(before)
    }

    @Test
    fun `con la pista bloqueada el estilo no cambia nada y avisa`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.generateSubtitles("es", SubtitleStyle.DEFAULT)
        advanceUntilIdle()
        val track = vm.state.value.project!!.subtitles()
        vm.toggleTrackLocked(track.id)
        val locked = vm.state.value.project!!
        val undoLabel = vm.state.value.undoLabel

        vm.restyleSubtitles(SubtitleStyles.byId("impacto")!!)
        advanceUntilIdle()
        assertThat(vm.state.value.project).isEqualTo(locked)
        assertThat(vm.state.value.message).isEqualTo("La pista está bloqueada")
        assertThat(vm.state.value.undoLabel).isEqualTo(undoLabel)

        // Desbloqueada, el mismo estilo se aplica sin transcribir otra vez.
        vm.toggleTrackLocked(track.id)
        vm.restyleSubtitles(SubtitleStyles.byId("impacto")!!)
        advanceUntilIdle()
        assertThat(vm.state.value.message).isEqualTo("Estilo de subtítulos aplicado")
        assertThat(vm.state.value.project!!.subtitles().clips.first().text!!.sizeFraction).isEqualTo(SubtitleStyles.byId("impacto")!!.text.sizeFraction)
        assertThat(speech.calls).isEqualTo(1)
    }

    @Test
    fun `sin subtitulos transcritos el estilo no toca los textos del usuario`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.addText()
        val title = vm.state.value.project!!.subtitles()
        vm.select(null)
        vm.restyleSubtitles(SubtitleStyles.byId("neon")!!)
        advanceUntilIdle()
        assertThat(vm.state.value.project!!.subtitles()).isEqualTo(title)
        assertThat(vm.state.value.message).isEqualTo("No hay subtítulos que cambiar")

        // Si el usuario elige ese texto a propósito, sí cambia de estilo, sin perder su contenido.
        vm.select(title.clips.single().id)
        vm.restyleSubtitles(SubtitleStyles.byId("neon")!!)
        advanceUntilIdle()
        val restyled = vm.state.value.project!!.subtitles().clips.single().text!!
        assertThat(restyled.content).isEqualTo(title.clips.single().text!!.content)
        assertThat(restyled.color).isEqualTo(SubtitleStyles.byId("neon")!!.text.color)
    }
}

private class SubtitleCountingSpeech : MediaIntelligence {
    var calls = 0
    val words = listOf(
        SpokenWord(1_000_000, 1_300_000, "Hola"),
        SpokenWord(1_400_000, 1_700_000, "a"),
        SpokenWord(1_800_000, 2_100_000, "todos"),
        SpokenWord(2_200_000, 2_500_000, "los"),
        SpokenWord(2_600_000, 2_900_000, "que"),
        SpokenWord(3_000_000, 3_300_000, "miran"),
    )

    override suspend fun transcribe(media: MediaRef, sourceStartUs: Long, sourceEndUs: Long, language: String, onProgress: (Float) -> Unit): List<SpokenWord> {
        calls++
        return words
    }

    override suspend fun faceCenters(media: MediaRef, sourceTimesUs: List<Long>, onProgress: (Float) -> Unit): List<Float?> = error("No se usa")

    override suspend fun upscale(media: MediaRef, output: File, onProgress: (Float) -> Unit): Pair<Int, Int> = error("No se usa")
}

private class SubtitleQuietPreview : PreviewEngine {
    override val state = MutableStateFlow(PlaybackState())
    override fun setProject(project: Project) = Unit
    override fun attach(surfaceView: SurfaceView) = Unit
    override fun detach(surfaceView: SurfaceView) = Unit
    override fun play() = Unit
    override fun pause() = Unit
    override fun seekTo(positionUs: Long, scrubbing: Boolean) = Unit
    override fun release() = Unit
}

private class SubtitleAllAvailable : MediaAccess {
    override fun persistReadPermission(uri: Uri) = true
    override suspend fun isAvailable(uri: Uri) = true
    override suspend fun missing(media: List<MediaRef>) = emptySet<String>()
}

private class SubtitleNoProbe : MediaProbe {
    override suspend fun probe(uri: Uri, id: String): ProbedMedia = error("No se usa")
    override suspend fun probeFrameRate(media: dev.fotogramia.engine.model.MediaRef): dev.fotogramia.engine.model.MeasuredFrameRate? = error("No se usa en estas pruebas")
}

private class SubtitleNoDerivatives : MediaDerivatives {
    override suspend fun extractFrame(media: MediaRef, sourceUs: Long, output: File): Pair<Int, Int> = error("No se usa")
    override suspend fun buildReversed(media: MediaRef, output: File, onProgress: (Int) -> Unit) = error("No se usa")
    override suspend fun copyText(uri: String, output: File): String = error("No se usa")
    override suspend fun writeText(uri: String, text: String) = error("No se usa")
}
