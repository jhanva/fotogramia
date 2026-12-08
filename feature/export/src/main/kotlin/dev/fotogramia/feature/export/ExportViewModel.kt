package dev.fotogramia.feature.export

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.fotogramia.core.common.AppDispatchers
import dev.fotogramia.core.storage.ProjectStore
import dev.fotogramia.engine.export.ExportFormat
import dev.fotogramia.engine.export.ExportQuality
import dev.fotogramia.engine.export.ExportSettings
import dev.fotogramia.engine.export.HdrPolicy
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
    val hasAudio: Boolean,
)

/** HDR del proyecto: [blocker] explica por qué no se puede conservar, o es `null` si se puede. */
data class HdrOption(val blocker: String?)

data class ExportUiState(
    val summary: ExportSummary? = null,
    val loadError: String? = null,
    val codecs: List<VideoCodec> = listOf(VideoCodec.H264),
    val codec: VideoCodec = VideoCodec.H264,
    /** Lados cortos disponibles para el códec y el modo HDR elegidos. */
    val resolutions: List<Int> = emptyList(),
    val shortSide: Int? = null,
    val quality: ExportQuality = ExportQuality.STANDARD,
    /** `null` si el proyecto no tiene videos HDR. */
    val hdr: HdrOption? = null,
    val keepHdr: Boolean = false,
    val job: ExportJobState = ExportJobState.Idle,
) {
    val settings: ExportSettings get() = ExportSettings(codec, shortSide, quality, keepHdr)

    val outputSize: Pair<Int, Int>?
        get() = summary?.let { ExportFormat.outputSize(it.width, it.height, shortSide) }

    val estimatedBytes: Long
        get() = summary?.let { ExportPlanning.estimatedBytes(it.durationUs, it.width, it.height, it.frameRate, settings) } ?: 0L
}

@HiltViewModel
class ExportViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val store: ProjectStore,
    private val controller: ExportController,
    private val capabilities: ExportCapabilities,
    private val dispatchers: AppDispatchers,
) : ViewModel() {

    private val projectId: String = checkNotNull(savedStateHandle[ARG_PROJECT_ID]) { "Falta el proyecto" }
    private val local = MutableStateFlow(ExportUiState())

    /** Resoluciones por códec y modo HDR, calculadas una vez al abrir. */
    private var resolutionsBy: Map<Pair<VideoCodec, Boolean>, List<Int>> = emptyMap()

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
                val loaded = withContext(dispatchers.io) {
                    val table = VideoCodec.entries.flatMap { codec -> listOf(false, true).map { hdr -> codec to hdr } }
                        .filter { (codec, hdr) -> !hdr || codec == VideoCodec.HEVC }
                        .associateWith { (codec, hdr) ->
                            ExportPlanning.resolutions(canvas.width, canvas.height) { w, h -> capabilities.canEncode(codec, w, h, frameRate, hdr) }
                        }
                    val hdrIds = capabilities.hdrMediaIds(project)
                    table to hdrIds
                }
                resolutionsBy = loaded.first
                val hdrIds = loaded.second
                val codecs = VideoCodec.entries.filter { resolutionsBy[it to false].orEmpty().isNotEmpty() }.ifEmpty { listOf(VideoCodec.H264) }
                val hdr = if (project.media.none { it.id in hdrIds }) {
                    null
                } else {
                    HdrOption(
                        HdrPolicy.blocker(project, hdrIds)
                            ?: "El dispositivo no puede codificar HDR".takeIf { resolutionsBy[VideoCodec.HEVC to true].isNullOrEmpty() },
                    )
                }
                local.update {
                    withResolutions(
                        it.copy(
                            summary = ExportSummary(project.name, project.durationUs, canvas.width, canvas.height, frameRate, project.hasAudibleAudio),
                            codecs = codecs,
                            codec = it.codec.takeIf { c -> c in codecs } ?: codecs.first(),
                            hdr = hdr,
                        ),
                    )
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                local.update { it.copy(loadError = "No se pudo abrir el proyecto") }
            }
        }
    }

    /** Con HDR solo se puede HEVC. */
    fun selectCodec(codec: VideoCodec) = local.update { if (it.keepHdr && codec != VideoCodec.HEVC) it else withResolutions(it.copy(codec = codec)) }

    fun selectResolution(shortSide: Int) = local.update { if (shortSide in it.resolutions) it.copy(shortSide = shortSide) else it }

    fun selectQuality(quality: ExportQuality) = local.update { it.copy(quality = quality) }

    fun setKeepHdr(keep: Boolean) = local.update { state ->
        if (keep && state.hdr?.blocker != null) return@update state
        withResolutions(state.copy(keepHdr = keep, codec = if (keep) VideoCodec.HEVC else state.codec))
    }

    fun start() {
        controller.acknowledge()
        controller.start(projectId, local.value.settings)
    }

    fun cancel() = controller.cancel()

    fun acknowledge() = controller.acknowledge()

    /** Ajusta la lista de resoluciones al códec y al HDR, y conserva la elegida si sigue disponible. */
    private fun withResolutions(state: ExportUiState): ExportUiState {
        val summary = state.summary ?: return state
        val available = resolutionsBy[state.codec to state.keepHdr].orEmpty()
        val side = state.shortSide?.takeIf { it in available } ?: ExportPlanning.defaultShortSide(summary.width, summary.height, available)
        return state.copy(resolutions = available, shortSide = side)
    }

    companion object {
        const val ARG_PROJECT_ID = "projectId"
    }
}
