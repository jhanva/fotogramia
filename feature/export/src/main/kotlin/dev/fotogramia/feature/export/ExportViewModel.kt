package dev.fotogramia.feature.export

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.fotogramia.core.common.AppDispatchers
import dev.fotogramia.core.storage.ProjectStore
import dev.fotogramia.engine.export.DeviceCodecs
import dev.fotogramia.engine.export.ExportSettings
import dev.fotogramia.engine.export.VideoCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class ExportSummary(
    val name: String,
    val durationUs: Long,
    val width: Int,
    val height: Int,
    val frameRate: Double,
    val estimatedBytes: Long,
    val hasAudio: Boolean,
)

data class ExportUiState(
    val summary: ExportSummary? = null,
    val loadError: String? = null,
    val codecs: List<VideoCodec> = listOf(VideoCodec.H264),
    val codec: VideoCodec = VideoCodec.H264,
    val job: ExportJobState = ExportJobState.Idle,
)

@HiltViewModel
class ExportViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val store: ProjectStore,
    private val controller: ExportController,
    private val dispatchers: AppDispatchers,
) : ViewModel() {

    private val projectId: String = checkNotNull(savedStateHandle[ARG_PROJECT_ID]) { "Falta el proyecto" }
    private val local = MutableStateFlow(ExportUiState())

    /** Solo se muestra el trabajo de este proyecto; el de otro se ve como reposo. */
    val state: StateFlow<ExportUiState> = combine(local, controller.state) { ui, job ->
        val ownJob = when (job) {
            is ExportJobState.Running -> job.takeIf { it.projectId == projectId }
            is ExportJobState.Succeeded -> job.takeIf { it.projectId == projectId }
            is ExportJobState.Failed -> job.takeIf { it.projectId == projectId }
            is ExportJobState.Cancelled -> job.takeIf { it.projectId == projectId }
            ExportJobState.Idle -> null
        }
        ui.copy(job = ownJob ?: ExportJobState.Idle)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ExportUiState())

    val otherExportRunning: Boolean
        get() = (controller.state.value as? ExportJobState.Running)?.let { it.projectId != projectId } == true

    init {
        viewModelScope.launch {
            try {
                val project = withContext(dispatchers.io) { store.load(projectId).project }
                val canvas = project.canvas
                val frameRate = canvas.frameRateNum.toDouble() / canvas.frameRateDen
                val hevc = withContext(dispatchers.io) { DeviceCodecs.report().bestEncoder(VideoCodec.HEVC.mimeType) != null }
                local.update {
                    it.copy(
                        summary = ExportSummary(
                            project.name, project.durationUs, canvas.width, canvas.height, frameRate,
                            ExportPlanning.estimatedBytes(project.durationUs, canvas.width, canvas.height, frameRate),
                            project.hasAudibleAudio,
                        ),
                        codecs = if (hevc) listOf(VideoCodec.H264, VideoCodec.HEVC) else listOf(VideoCodec.H264),
                    )
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                local.update { it.copy(loadError = "No se pudo abrir el proyecto") }
            }
        }
    }

    fun selectCodec(codec: VideoCodec) = local.update { it.copy(codec = codec) }

    fun start() {
        controller.acknowledge()
        controller.start(projectId, ExportSettings(videoCodec = local.value.codec))
    }

    fun cancel() = controller.cancel()

    fun acknowledge() = controller.acknowledge()

    companion object {
        const val ARG_PROJECT_ID = "projectId"
    }
}
