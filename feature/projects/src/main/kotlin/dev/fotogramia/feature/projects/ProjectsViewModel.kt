package dev.fotogramia.feature.projects

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.fotogramia.core.common.AppDispatchers
import dev.fotogramia.core.common.IdGenerator
import dev.fotogramia.core.storage.ProjectStore
import dev.fotogramia.core.storage.TemplateStore
import dev.fotogramia.core.storage.TemplateSummary
import dev.fotogramia.core.storage.ProjectSummary
import dev.fotogramia.engine.model.CanvasPreset
import dev.fotogramia.engine.model.NewProject
import dev.fotogramia.engine.model.ProjectTemplates
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class ProjectsUiState(
    val projects: List<ProjectSummary> = emptyList(),
    val templates: List<TemplateSummary> = emptyList(),
    val loading: Boolean = true,
    val message: String? = null,
) {
    /** Nombre propuesto para el siguiente proyecto. */
    val suggestedName: String get() = "Proyecto ${projects.size + 1}"
}

sealed interface ProjectsEvent {
    data class Open(val projectId: String) : ProjectsEvent
}

@HiltViewModel
class ProjectsViewModel @Inject constructor(
    private val store: ProjectStore,
    private val templates: TemplateStore,
    private val dispatchers: AppDispatchers,
    private val ids: IdGenerator,
) : ViewModel() {

    private val _state = MutableStateFlow(ProjectsUiState())
    val state: StateFlow<ProjectsUiState> = _state.asStateFlow()

    private val _events = Channel<ProjectsEvent>(Channel.BUFFERED)
    val events: Flow<ProjectsEvent> = _events.receiveAsFlow()

    fun refresh() = launchIo("No se pudo leer la lista de proyectos") { reload() }

    fun create(name: String, preset: CanvasPreset) = launchIo("No se pudo crear el proyecto") {
        val project = NewProject.create(ids.next(), name, preset)
        store.save(project)
        reload()
        _events.send(ProjectsEvent.Open(project.id))
    }

    fun rename(id: String, name: String) = launchIo("No se pudo renombrar el proyecto") {
        val clean = name.trim()
        if (clean.isEmpty()) return@launchIo
        val project = store.load(id).project
        store.save(project.copy(name = clean))
        reload()
    }

    fun duplicate(id: String) = launchIo("No se pudo duplicar el proyecto") {
        val original = store.load(id).project
        store.duplicate(id, ids.next(), "${original.name} (copia)")
        reload()
    }

    fun delete(id: String) = launchIo("No se pudo eliminar el proyecto") {
        store.delete(id)
        reload()
    }

    /** Proyecto nuevo con la estructura de una plantilla (ADR-0019); se abre al crearse. */
    fun createFromTemplate(templateId: String) = launchIo("No se pudo usar la plantilla") {
        val project = ProjectTemplates.instantiate(templates.load(templateId), ids.next(), "")
        store.save(project)
        reload()
        _events.send(ProjectsEvent.Open(project.id))
    }

    fun deleteTemplate(id: String) = launchIo("No se pudo eliminar la plantilla") {
        templates.delete(id)
        reload()
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    private suspend fun reload() {
        val projects = withContext(dispatchers.io) { store.list() }
        val saved = withContext(dispatchers.io) { templates.list() }.sortedBy { it.name.lowercase() }
        _state.update { it.copy(projects = projects, templates = saved, loading = false) }
    }

    private fun launchIo(failure: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                withContext(dispatchers.io) { block() }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _state.update { it.copy(loading = false, message = failure) }
            }
        }
    }
}
