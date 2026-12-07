package dev.fotogramia.feature.editor

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.fotogramia.core.common.AppDispatchers
import dev.fotogramia.core.common.IdGenerator
import dev.fotogramia.core.media.MediaAccess
import dev.fotogramia.core.media.MediaProbe
import dev.fotogramia.core.media.MediaProbeException
import dev.fotogramia.core.storage.ProjectStore
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType
import dev.fotogramia.engine.model.edit.EditCommand
import dev.fotogramia.engine.model.edit.EditException
import dev.fotogramia.engine.model.edit.EditHistory
import dev.fotogramia.engine.model.edit.MainTrack
import dev.fotogramia.engine.playback.PlaybackState
import dev.fotogramia.engine.playback.PreviewEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class EditorUiState(
    val project: Project? = null,
    val loadError: String? = null,
    val selectedClipId: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val undoLabel: String? = null,
    val redoLabel: String? = null,
    val missingMediaIds: Set<String> = emptySet(),
    val importing: Boolean = false,
    val message: String? = null,
) {
    val mainTrack: Track? get() = project?.tracks?.firstOrNull { it.kind == TrackKind.VIDEO }
    val selectedClip: Clip? get() = mainTrack?.clips?.firstOrNull { it.id == selectedClipId }
    val hasClips: Boolean get() = mainTrack?.clips?.isNotEmpty() == true

    /**
     * Duración máxima de la transición de entrada del clip seleccionado: los dos clips deben
     * conservar al menos un cuadro propio. Nulo si no admite transición (primer clip o clips cortos).
     */
    val transitionMaxUs: Long?
        get() {
            val clips = mainTrack?.clips ?: return null
            val clip = selectedClip ?: return null
            val previous = clips.getOrNull(clips.indexOf(clip) - 1) ?: return null
            val limit = minOf(previous.timelineDurationUs, clip.timelineDurationUs) - MainTrack.MIN_CLIP_DURATION_US
            return limit.takeIf { it >= MainTrack.MIN_CLIP_DURATION_US }
        }
}

@HiltViewModel
class EditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val store: ProjectStore,
    private val probe: MediaProbe,
    private val access: MediaAccess,
    private val preview: PreviewEngine,
    private val dispatchers: AppDispatchers,
    private val ids: IdGenerator,
) : ViewModel() {

    private val projectId: String = checkNotNull(savedStateHandle[ARG_PROJECT_ID]) { "Falta el proyecto" }

    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()
    val playback: StateFlow<PlaybackState> = preview.state

    private var history: EditHistory? = null
    private val pendingSave = MutableStateFlow<Project?>(null)
    @Volatile private var lastSaved: Project? = null

    init {
        viewModelScope.launch { load() }
        // Autoguardado: cada cambio se escribe de forma atómica; los intermedios se descartan.
        viewModelScope.launch {
            pendingSave.filterNotNull().collect { project ->
                runCatching { withContext(dispatchers.io) { saveNow(project) } }
                    .onFailure { _state.update { it.copy(message = "No se pudo guardar el proyecto") } }
            }
        }
    }

    private suspend fun load() {
        try {
            val loaded = withContext(dispatchers.io) { store.load(projectId) }
            lastSaved = loaded.project
            history = EditHistory(loaded.project)
            val missing = withContext(dispatchers.io) { access.missing(loaded.project.media) }
            _state.update {
                it.copy(
                    missingMediaIds = missing,
                    message = if (loaded.recoveredFromBackup) "Se recuperó la versión anterior del proyecto" else null,
                )
            }
            publish()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loadError = "No se pudo abrir el proyecto") }
        }
    }

    /** Vuelve a comprobar los medios, por ejemplo al regresar a la app. */
    fun refreshMissingMedia() {
        val project = history?.current ?: return
        viewModelScope.launch {
            val missing = withContext(dispatchers.io) { access.missing(project.media) }
            if (missing != _state.value.missingMediaIds) {
                _state.update { it.copy(missingMediaIds = missing) }
                updatePreview(project)
            }
        }
    }

    // --- Edición ---

    fun select(clipId: String?) = _state.update { it.copy(selectedClipId = clipId) }

    fun addMedia(uris: List<Uri>) {
        val history = history ?: return
        if (uris.isEmpty()) return
        val trackId = mainTrackId(history.current) ?: return
        viewModelScope.launch {
            _state.update { it.copy(importing = true) }
            val probed = mutableListOf<MediaRef>()
            var failures = 0
            var unsupported = 0
            for (uri in uris) {
                access.persistReadPermission(uri)
                try {
                    val ref = probe.probe(uri, ids.next()).ref
                    if (ref.kind == MediaKind.AUDIO) unsupported++ else probed += ref
                } catch (e: MediaProbeException) {
                    failures++
                }
            }
            _state.update { it.copy(importing = false) }
            if (probed.isNotEmpty()) {
                execute(EditCommand.InsertMedia(trackId, probed, probed.map { ids.next() }, afterClipId = _state.value.selectedClipId))
            }
            val message = when {
                unsupported > 0 -> "Por ahora la pista principal solo admite videos y fotos"
                failures == 1 -> "Un archivo no se pudo leer"
                failures > 1 -> "$failures archivos no se pudieron leer"
                else -> null
            }
            if (message != null) _state.update { it.copy(message = message) }
        }
    }

    /** Divide el clip seleccionado, o el que está bajo el cabezal, en la posición actual. */
    fun splitAtPlayhead() {
        val position = playback.value.positionUs
        val clip = clipAt(position) ?: return
        val target = _state.value.selectedClip?.takeIf { it.containsProjectTime(position) } ?: clip
        execute(EditCommand.Split(target.id, position, ids.next()))
    }

    fun deleteSelected() {
        val clip = _state.value.selectedClip ?: return
        if (execute(EditCommand.Delete(clip.id))) select(null)
    }

    fun duplicateSelected() {
        val clip = _state.value.selectedClip ?: return
        val newId = ids.next()
        if (execute(EditCommand.Duplicate(clip.id, newId))) select(newId)
    }

    fun joinWithNext() {
        val track = _state.value.mainTrack ?: return
        val clip = _state.value.selectedClip ?: return
        val next = track.clips.getOrNull(track.clips.indexOf(clip) + 1)
        if (next == null) {
            _state.update { it.copy(message = "No hay un clip siguiente para unir") }
            return
        }
        execute(EditCommand.Join(clip.id, next.id))
    }

    fun trim(clipId: String, sourceStartUs: Long, sourceDurationUs: Long) {
        execute(EditCommand.Trim(clipId, sourceStartUs, sourceDurationUs))
    }

    fun move(clipId: String, toIndex: Int) {
        execute(EditCommand.Move(clipId, toIndex))
    }

    /**
     * Pone una transición de entrada en el clip seleccionado. La duración se limita a
     * [EditorUiState.transitionMaxUs].
     */
    fun setTransition(type: TransitionType?, durationUs: Long = DEFAULT_TRANSITION_US) {
        val state = _state.value
        val track = state.mainTrack ?: return
        val clip = state.selectedClip ?: return
        if (type == null) {
            execute(EditCommand.SetTransition(clip.id, null))
            return
        }
        if (track.clips.firstOrNull()?.id == clip.id) {
            _state.update { it.copy(message = "El primer clip no admite transición de entrada") }
            return
        }
        val max = state.transitionMaxUs
        if (max == null) {
            _state.update { it.copy(message = "Los clips son demasiado cortos para una transición") }
            return
        }
        val duration = durationUs.coerceIn(MainTrack.MIN_CLIP_DURATION_US, max)
        execute(EditCommand.SetTransition(clip.id, Transition(type, duration)))
    }

    /** La misma transición en todas las uniones de la pista principal, en un solo paso de deshacer. */
    fun applyTransitionToAll(type: TransitionType?, durationUs: Long) {
        val track = _state.value.mainTrack ?: return
        execute(EditCommand.ApplyTransitionToAll(track.id, type?.let { Transition(it, durationUs) }))
    }

    fun toggleMainTrackMuted() {
        val track = _state.value.mainTrack ?: return
        execute(EditCommand.SetTrackMuted(track.id, !track.muted))
    }

    /** Sustituye un medio faltante por otro archivo elegido por el usuario. */
    fun relink(mediaId: String, uri: Uri) {
        viewModelScope.launch {
            access.persistReadPermission(uri)
            try {
                val ref = probe.probe(uri, mediaId).ref
                if (execute(EditCommand.ReplaceMedia(mediaId, ref))) {
                    _state.update { it.copy(missingMediaIds = it.missingMediaIds - mediaId) }
                    history?.current?.let(::updatePreview)
                }
            } catch (e: MediaProbeException) {
                _state.update { it.copy(message = "El archivo elegido no se pudo leer") }
            }
        }
    }

    fun undo() = history?.let { if (it.canUndo) apply(it.undo()) }

    fun redo() = history?.let { if (it.canRedo) apply(it.redo()) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    // --- Reproducción ---

    fun togglePlayback() = if (playback.value.isPlaying) preview.pause() else preview.play()

    fun pause() = preview.pause()

    fun seekTo(positionUs: Long, scrubbing: Boolean) = preview.seekTo(positionUs, scrubbing)

    fun attachSurface(view: android.view.SurfaceView) = preview.attach(view)

    /**
     * En pausa el reproductor no dibuja de nuevo al cambiar el tamaño de la superficie (abrir un
     * panel, pantalla completa) y queda un cuadro deformado: un salto al mismo punto lo redibuja.
     */
    fun redrawAfterResize() {
        val playback = playback.value
        if (!playback.isPlaying && playback.durationUs > 0) preview.seekTo(playback.positionUs, scrubbing = false)
    }

    fun detachSurface(view: android.view.SurfaceView) = preview.detach(view)

    // --- Interno ---

    private fun execute(command: EditCommand): Boolean {
        val current = history ?: return false
        return try {
            apply(current.execute(command))
            true
        } catch (e: EditException) {
            _state.update { it.copy(message = e.message) }
            false
        }
    }

    private fun apply(next: EditHistory) {
        val changed = next.current != history?.current
        history = next
        publish()
        if (changed) pendingSave.value = next.current
    }

    private fun publish() {
        val history = history ?: return
        val project = history.current
        _state.update { state ->
            val selection = state.selectedClipId?.takeIf { id -> project.tracks.any { t -> t.clips.any { it.id == id } } }
            state.copy(
                project = project,
                selectedClipId = selection,
                canUndo = history.canUndo,
                canRedo = history.canRedo,
                undoLabel = history.undoLabel,
                redoLabel = history.redoLabel,
            )
        }
        updatePreview(project)
    }

    private fun updatePreview(project: Project) {
        val missing = _state.value.missingMediaIds
        val usesMissing = project.tracks.any { track -> track.clips.any { it.mediaId in missing } }
        // Con medios faltantes no se compila: el reproductor fallaría al abrirlos.
        if (!usesMissing) preview.setProject(project)
    }

    private fun clipAt(positionUs: Long): Clip? =
        _state.value.mainTrack?.clips?.lastOrNull { it.timelineStartUs <= positionUs && positionUs < it.timelineEndUs }

    private fun mainTrackId(project: Project): String? = project.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.id

    private fun saveNow(project: Project) {
        if (project == lastSaved) return
        store.save(project)
        lastSaved = project
    }

    override fun onCleared() {
        // Último guardado síncrono por si el autoguardado no llegó a ejecutarse.
        history?.current?.let { project ->
            if (project != lastSaved) {
                try {
                    runBlocking(dispatchers.io) { saveNow(project) }
                } catch (e: java.io.IOException) {
                    // Queda la última versión guardada por el autoguardado.
                }
            }
        }
        preview.release()
        super.onCleared()
    }

    companion object {
        const val ARG_PROJECT_ID = "projectId"
        const val DEFAULT_TRANSITION_US = 500_000L
    }
}
