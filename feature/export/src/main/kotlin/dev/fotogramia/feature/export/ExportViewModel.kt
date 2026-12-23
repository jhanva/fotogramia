package dev.fotogramia.feature.export

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.fotogramia.core.common.AppDispatchers
import dev.fotogramia.core.storage.ProjectStore
import dev.fotogramia.engine.export.BitrateRange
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
    /** Frecuencia del proyecto; `null` solo en pantallas de prueba que no la informan. */
    val rate: FrameRate? = null,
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
    /** Exportar solo el sonido (M4A). */
    val audioOnly: Boolean = false,
    /** Formato rápido aplicado; se olvida al cambiar un ajuste a mano. */
    val preset: ExportPreset? = null,
    /** Resoluciones H.264 sin HDR, para proponer la opción compatible tras un fallo. */
    val h264Resolutions: List<Int> = emptyList(),
    /** Frecuencias que se pueden elegir además de la del proyecto, según el códec y el HDR. */
    val frameRates: List<FrameRate> = emptyList(),
    /** Frecuencia de salida elegida; `null` es la del proyecto. Independiente de la calidad. */
    val frameRate: FrameRate? = null,
    /** Perfil publicitario elegido; sus avisos se recalculan con cada ajuste. */
    val adProfile: AdProfile? = null,
    /** Tasa de video manual en Mbps; `null` es el modo automático, que sale de [quality]. */
    val customBitrateMbps: Double? = null,
    /** Máxima tasa que informa el codificador para la combinación elegida, en bits por segundo, si la informa. */
    val deviceMaxBitrate: Int? = null,
    val job: ExportJobState = ExportJobState.Idle,
) {
    val settings: ExportSettings
        get() = ExportSettings(codec, shortSide, quality, keepHdr && !audioOnly, audioOnly, customBitrateMbps.takeIf { !audioOnly })

    val outputSize: Pair<Int, Int>?
        get() = summary?.let { ExportFormat.outputSize(it.width, it.height, shortSide) }

    /** Frecuencia con la que se exportará: la elegida o la del proyecto. */
    val effectiveRate: FrameRate
        get() = frameRate ?: summary?.rate ?: summary?.let { FrameRate(Math.round(it.frameRate).toInt().coerceAtLeast(1)) } ?: FrameRate(30)

    private val effectiveFps: Double get() = frameRate?.value ?: summary?.frameRate ?: effectiveRate.value

    val estimatedBytes: Long
        get() = summary?.let { ExportPlanning.estimatedBytes(it.durationUs, it.width, it.height, effectiveFps, settings) } ?: 0L

    /** Tasa de video que se pedirá al codificador: la manual si se eligió y si no la de la calidad. Es una petición, no una garantía. */
    val videoBitrate: Int
        get() = outputSize?.let { (w, h) -> ExportFormat.requestedBitrate(w, h, effectiveFps, settings) } ?: 0

    /** Tasa que daría el modo automático con la resolución, la frecuencia y la calidad elegidas. */
    val automaticBitrate: Int
        get() = outputSize?.let { (w, h) -> ExportFormat.videoBitrate(w, h, effectiveFps, codec, quality) } ?: 0

    /** Rango de tasa manual que admite la combinación elegida; `null` mientras no se conoce el proyecto. */
    val bitrateRange: BitrateRange?
        get() = outputSize?.let { (w, h) -> ExportFormat.safeBitrateRange(w, h, effectiveFps, codec, deviceMaxBitrate) }

    /** Avisos del perfil publicitario elegido; vacío sin perfil o en solo audio. */
    val adChecks: List<AdCheck>
        get() {
            val profile = adProfile ?: return emptyList()
            val s = summary ?: return emptyList()
            val (outWidth, outHeight) = outputSize ?: return emptyList()
            if (audioOnly) return emptyList()
            val projectRate = s.rate ?: effectiveRate
            return AdProfiles.evaluate(
                profile,
                AdContext(s.width, s.height, outWidth, outHeight, s.durationUs, videoBitrate, estimatedBytes, codec, effectiveRate, projectRate),
            )
        }

    /** Lado corto de la opción compatible tras un fallo, o `null` si ya era la elegida. */
    val safeFallback: Int?
        get() = summary?.let { ExportPlanning.safeFallback(settings, minOf(it.width, it.height), h264Resolutions) }

    /** Resultado en una línea: resolución, códec, cuadros por segundo y calidad. */
    val settingsLine: String
        get() = summary?.let { ExportPlanning.settingsLine(settings, minOf(it.width, it.height), effectiveFps) }.orEmpty()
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

    /** Lo que admite el dispositivo, calculado una vez al abrir; antes de eso no ofrece nada. */
    private var selection = ExportSelection(emptyMap(), emptyMap(), FrameRate(30))
    private var projectRate: FrameRate = FrameRate(30)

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
                projectRate = FrameRate.of(project)
                val rates = (listOf(projectRate) + FrameRate.OPTIONS).distinct()
                val loaded = withContext(dispatchers.io) {
                    val table = VideoCodec.entries.flatMap { codec -> listOf(false, true).map { hdr -> codec to hdr } }
                        .filter { (codec, hdr) -> !hdr || codec == VideoCodec.HEVC }
                        .flatMap { (codec, hdr) -> rates.map { rate -> EncoderKey(codec, hdr, rate) } }
                        .associateWith { key ->
                            ExportPlanning.resolutions(canvas.width, canvas.height) { w, h -> capabilities.canEncode(key.codec, w, h, key.rate.value, key.hdr) }
                        }
                    val deviceMax = table.flatMap { (key, sides) ->
                        sides.mapNotNull { side ->
                            val (w, h) = ExportFormat.outputSize(canvas.width, canvas.height, side)
                            capabilities.maxBitrate(key.codec, w, h, key.rate.value, key.hdr)?.let { (key to side) to it }
                        }
                    }.toMap()
                    Triple(table, deviceMax, capabilities.hdrMediaIds(project))
                }
                val resolutionsBy = loaded.first
                selection = ExportSelection(resolutionsBy, loaded.second, projectRate)
                val hdrIds = loaded.third
                val codecs = VideoCodec.entries.filter { resolutionsBy[EncoderKey(it, false, projectRate)].orEmpty().isNotEmpty() }.ifEmpty { listOf(VideoCodec.H264) }
                val hdr = if (project.media.none { it.id in hdrIds }) {
                    null
                } else {
                    HdrOption(
                        HdrPolicy.blocker(project, hdrIds)
                            ?: "El dispositivo no puede codificar HDR".takeIf { resolutionsBy[EncoderKey(VideoCodec.HEVC, true, projectRate)].isNullOrEmpty() },
                    )
                }
                local.update {
                    selection.withResolutions(
                        it.copy(
                            summary = ExportSummary(project.name, project.durationUs, canvas.width, canvas.height, frameRate, project.hasAudibleAudio, projectRate),
                            codecs = codecs,
                            codec = it.codec.takeIf { c -> c in codecs } ?: codecs.first(),
                            hdr = hdr,
                            h264Resolutions = resolutionsBy[EncoderKey(VideoCodec.H264, false, projectRate)].orEmpty(),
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
    fun selectCodec(codec: VideoCodec) = local.update { selection.codec(it, codec) }

    fun selectResolution(shortSide: Int) = local.update { selection.resolution(it, shortSide) }

    /** Elegir una calidad vuelve a la tasa automática. */
    fun selectQuality(quality: ExportQuality) = local.update { selection.quality(it, quality) }

    /** Solo sonido; se ignora si el proyecto no suena. */
    fun setAudioOnly(audioOnly: Boolean) = local.update { if (audioOnly && it.summary?.hasAudio != true) it else it.copy(audioOnly = audioOnly) }

    /**
     * Aplica un formato rápido con lo que el dispositivo admite: el códec si lo codifica (si no,
     * el primero disponible) y la resolución pedida o la mayor por debajo. Quita el HDR y la tasa manual.
     */
    fun selectPreset(preset: ExportPreset) = local.update { selection.preset(it, preset) }

    /**
     * Aplica un perfil publicitario con lo que el dispositivo admite: H.264 sin HDR, calidad alta,
     * tasa automática y la resolución recomendada o la mayor por debajo. No toca la frecuencia: eso
     * lo elige [selectFrameRate]. Con `null` quita el perfil.
     */
    fun selectProfile(profile: AdProfile?) = local.update { selection.profile(it, profile) }

    /** Frecuencia de salida; `null` vuelve a la del proyecto. Solo acepta las que el códec elegido codifica. */
    fun selectFrameRate(rate: FrameRate?) = local.update { selection.frameRate(it, rate) }

    fun setKeepHdr(keep: Boolean) = local.update { selection.keepHdr(it, keep) }

    /** Activa o desactiva la tasa de video manual; apagada vuelve a la automática de la calidad. */
    fun setManualBitrate(manual: Boolean) = local.update { selection.manualBitrate(it, manual) }

    /** Tasa de video manual en Mbps; se redondea a 0,1 y se lleva al rango seguro de la combinación elegida. */
    fun setCustomBitrate(mbps: Double) = local.update { selection.customBitrate(it, mbps) }

    fun start() {
        controller.acknowledge()
        controller.start(projectId, local.value.settings, local.value.frameRate)
    }

    /**
     * Tras un fallo, vuelve a exportar con lo más compatible: H.264 sin HDR a 1080p o la mayor
     * resolución por debajo. No hace nada si ya se exportaba así.
     */
    fun retryCompatible() {
        val side = local.value.safeFallback ?: return
        // Vuelve también a la frecuencia y a la tasa automática del proyecto: `side` se calculó con ellas.
        local.update { selection.retryCompatible(it, side) }
        start()
    }

    fun cancel() = controller.cancel()

    fun acknowledge() = controller.acknowledge()

    companion object {
        const val ARG_PROJECT_ID = "projectId"
    }
}
