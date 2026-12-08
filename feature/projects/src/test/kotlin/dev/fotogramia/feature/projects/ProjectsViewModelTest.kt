package dev.fotogramia.feature.projects

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.core.common.AppDispatchers
import dev.fotogramia.core.storage.ProjectStore
import dev.fotogramia.core.storage.TemplateStore
import dev.fotogramia.engine.model.CanvasPreset
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.NewProject
import dev.fotogramia.engine.model.ProjectTemplates
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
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

@OptIn(ExperimentalCoroutinesApi::class)
class ProjectsViewModelTest {

    @get:Rule val folder = TemporaryFolder()
    private val dispatcher = StandardTestDispatcher()
    private lateinit var store: ProjectStore
    private lateinit var templates: TemplateStore
    private lateinit var viewModel: ProjectsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        store = ProjectStore(folder.newFolder("projects"))
        templates = TemplateStore(folder.newFolder("templates"))
        var counter = 0
        viewModel = ProjectsViewModel(store, templates, AppDispatchers(dispatcher, dispatcher)) { "id${++counter}" }
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `crear guarda el proyecto y pide abrirlo`() = runTest(dispatcher) {
        viewModel.create("Viaje", CanvasPreset.HORIZONTAL)
        advanceUntilIdle()
        assertThat(viewModel.events.first()).isEqualTo(ProjectsEvent.Open("id1"))
        val summary = viewModel.state.value.projects.single()
        assertThat(summary.name).isEqualTo("Viaje")
        assertThat(summary.canvasWidth).isEqualTo(1920)
        assertThat(viewModel.state.value.suggestedName).isEqualTo("Proyecto 2")
    }

    @Test
    fun `renombrar, duplicar y eliminar actualizan la lista`() = runTest(dispatcher) {
        viewModel.create("A", CanvasPreset.SQUARE)
        advanceUntilIdle()
        viewModel.rename("id1", "  B ")
        advanceUntilIdle()
        assertThat(viewModel.state.value.projects.single().name).isEqualTo("B")
        viewModel.duplicate("id1")
        advanceUntilIdle()
        assertThat(viewModel.state.value.projects.map { it.name }).containsExactly("B", "B (copia)")
        viewModel.delete("id1")
        advanceUntilIdle()
        assertThat(viewModel.state.value.projects.map { it.id }).containsExactly("id2")
    }

    @Test
    fun `una plantilla crea un proyecto nuevo con sus textos y se puede borrar`() = runTest(dispatcher) {
        val base = NewProject.create("origen", "Vertical", CanvasPreset.VERTICAL)
        val text = Track("t", TrackKind.TEXT, listOf(Clip("t1", "", 0, 0, 2_000_000, text = TextSpec("Hola"))))
        templates.save(ProjectTemplates.fromProject(base.copy(tracks = base.tracks + text), "tpl", "Historia"))
        viewModel.refresh()
        advanceUntilIdle()
        assertThat(viewModel.state.value.templates.single().name).isEqualTo("Historia")
        viewModel.createFromTemplate("tpl")
        advanceUntilIdle()
        assertThat(viewModel.events.first()).isEqualTo(ProjectsEvent.Open("id1"))
        val created = store.load("id1").project
        assertThat(created.name).isEqualTo("Historia")
        assertThat(created.canvas).isEqualTo(base.canvas)
        assertThat(created.tracks.last().clips.single().text?.content).isEqualTo("Hola")
        viewModel.deleteTemplate("tpl")
        advanceUntilIdle()
        assertThat(viewModel.state.value.templates).isEmpty()
        assertThat(viewModel.state.value.projects.map { it.id }).containsExactly("id1")
    }

    @Test
    fun `un fallo se informa como mensaje`() = runTest(dispatcher) {
        viewModel.duplicate("no-existe")
        advanceUntilIdle()
        assertThat(viewModel.state.value.message).isEqualTo("No se pudo duplicar el proyecto")
        viewModel.consumeMessage()
        assertThat(viewModel.state.value.message).isNull()
    }
}
