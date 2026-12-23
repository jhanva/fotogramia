package dev.fotogramia.feature.export

import dev.fotogramia.engine.export.BitrateRange
import dev.fotogramia.engine.export.ExportFormat
import dev.fotogramia.engine.export.ExportQuality
import dev.fotogramia.engine.export.VideoCodec

/** Combinación que el dispositivo codifica o no: códec, HDR y frecuencia de salida. */
internal data class EncoderKey(val codec: VideoCodec, val hdr: Boolean, val rate: FrameRate)

/**
 * Lo que el dispositivo admite, medido una vez al abrir la pantalla, y las transiciones de
 * [ExportUiState] que dependen de ello. Sin Android ni corrutinas: [ExportViewModel] solo las
 * aplica, y se prueban en JVM.
 *
 * Cada transición deja el estado coherente: la resolución elegida existe para el códec y la
 * frecuencia, las frecuencias ofrecidas las codifica el códec, y una tasa manual cae siempre dentro
 * del rango seguro de la combinación resultante.
 *
 * @param resolutionsBy lados cortos que codifica el dispositivo por combinación.
 * @param deviceMaxBitrateBy máxima tasa, en bits por segundo, que informa el codificador por
 *   combinación y lado corto; falta si no la informa.
 */
internal class ExportSelection(
    private val resolutionsBy: Map<EncoderKey, List<Int>>,
    private val deviceMaxBitrateBy: Map<Pair<EncoderKey, Int>, Int>,
    private val projectRate: FrameRate,
) {

    private fun sides(codec: VideoCodec, hdr: Boolean, rate: FrameRate?): List<Int> =
        resolutionsBy[EncoderKey(codec, hdr, rate ?: projectRate)].orEmpty()

    /** Con HDR solo se puede HEVC. */
    fun codec(state: ExportUiState, codec: VideoCodec): ExportUiState =
        if (state.keepHdr && codec != VideoCodec.HEVC) state else withResolutions(state.copy(codec = codec, preset = null))

    fun resolution(state: ExportUiState, shortSide: Int): ExportUiState =
        if (shortSide in state.resolutions) withResolutions(state.copy(shortSide = shortSide, preset = null)) else state

    /** Elegir una calidad vuelve a la tasa automática: la calidad es la que fija la tasa. */
    fun quality(state: ExportUiState, quality: ExportQuality): ExportUiState =
        state.copy(quality = quality, preset = null, customBitrateMbps = null)

    /** Frecuencia de salida; `null` vuelve a la del proyecto. Solo acepta las que el códec elegido codifica. */
    fun frameRate(state: ExportUiState, rate: FrameRate?): ExportUiState =
        if (rate != null && rate !in state.frameRates) state else withResolutions(state.copy(frameRate = rate))

    fun keepHdr(state: ExportUiState, keep: Boolean): ExportUiState {
        if (keep && state.hdr?.blocker != null) return state
        return withResolutions(state.copy(keepHdr = keep, codec = if (keep) VideoCodec.HEVC else state.codec, preset = null))
    }

    /**
     * Aplica un formato rápido con lo que el dispositivo admite: el códec si lo codifica (si no,
     * el primero disponible) y la resolución pedida o la mayor por debajo. Quita el HDR y la tasa manual.
     */
    fun preset(state: ExportUiState, preset: ExportPreset): ExportUiState {
        val codec = preset.codec.takeIf { it in state.codecs } ?: state.codecs.first()
        val available = sides(codec, false, state.frameRate)
        val side = available.lastOrNull { it <= preset.shortSide } ?: available.firstOrNull()
        return withResolutions(
            state.copy(
                codec = codec, keepHdr = false, audioOnly = false, shortSide = side, quality = preset.quality,
                preset = preset, adProfile = null, customBitrateMbps = null,
            ),
        )
    }

    /**
     * Aplica un perfil publicitario con lo que el dispositivo admite: H.264 sin HDR, calidad alta,
     * tasa automática y la resolución recomendada o la mayor por debajo. No toca la frecuencia: eso
     * lo elige [frameRate]. Con `null` quita el perfil y deja los demás ajustes.
     */
    fun profile(state: ExportUiState, profile: AdProfile?): ExportUiState {
        if (profile == null) return state.copy(adProfile = null)
        val codec = VideoCodec.H264.takeIf { it in state.codecs } ?: state.codecs.first()
        val available = sides(codec, false, state.frameRate)
        val side = available.lastOrNull { it <= profile.preferredShortSide } ?: available.firstOrNull()
        return withResolutions(
            state.copy(
                codec = codec, keepHdr = false, audioOnly = false, quality = ExportQuality.HIGH, preset = null,
                adProfile = profile, shortSide = side, customBitrateMbps = null,
            ),
        )
    }

    /**
     * Activa o desactiva la tasa manual. Al activarla parte de la tasa automática de la calidad
     * elegida, llevada al rango seguro, para que el primer valor no cambie el resultado de golpe.
     */
    fun manualBitrate(state: ExportUiState, manual: Boolean): ExportUiState {
        if (!manual) return state.copy(customBitrateMbps = null)
        val range = state.bitrateRange ?: return state
        return state.copy(customBitrateMbps = snapMbps(ExportFormat.bpsToMbps(state.automaticBitrate), range), preset = null)
    }

    /** Fija la tasa manual en Mbps, redondeada a 0,1 y llevada al rango seguro. Ignora lo que no es un número positivo. */
    fun customBitrate(state: ExportUiState, mbps: Double): ExportUiState {
        if (state.audioOnly || !mbps.isFinite() || mbps <= 0.0) return state
        val range = state.bitrateRange ?: return state
        return state.copy(customBitrateMbps = snapMbps(mbps, range), preset = null)
    }

    /**
     * Tras un fallo: H.264 sin HDR en [shortSide], con la frecuencia y la tasa del proyecto. Vuelve
     * también a la frecuencia del proyecto porque [shortSide] se calculó con ella.
     */
    fun retryCompatible(state: ExportUiState, shortSide: Int): ExportUiState =
        withResolutions(
            state.copy(codec = VideoCodec.H264, keepHdr = false, preset = null, frameRate = null, shortSide = shortSide, customBitrateMbps = null),
        )

    /**
     * Ajusta la lista de resoluciones y de frecuencias al códec y al HDR, conserva la resolución y
     * la frecuencia elegidas si siguen disponibles, y lleva la tasa manual al rango de la nueva
     * combinación.
     */
    fun withResolutions(state: ExportUiState): ExportUiState {
        val summary = state.summary ?: return state
        val rates = FrameRate.choices(projectRate).filter { sides(state.codec, state.keepHdr, it).isNotEmpty() }
        // Una frecuencia que el códec ya no codifica se descarta antes de calcular las resoluciones.
        val rate = state.frameRate?.takeIf { it in rates }
        val available = sides(state.codec, state.keepHdr, rate)
        val side = state.shortSide?.takeIf { it in available } ?: ExportPlanning.defaultShortSide(summary.width, summary.height, available)
        val deviceMax = side?.let { deviceMaxBitrateBy[EncoderKey(state.codec, state.keepHdr, rate ?: projectRate) to it] }
        val next = state.copy(resolutions = available, shortSide = side, frameRates = rates, frameRate = rate, deviceMaxBitrate = deviceMax)
        val custom = next.customBitrateMbps ?: return next
        val range = next.bitrateRange ?: return next
        return next.copy(customBitrateMbps = snapMbps(custom, range))
    }

    private fun snapMbps(mbps: Double, range: BitrateRange): Double {
        val stepped = Math.round(mbps * 10) * 100_000L
        return ExportFormat.bpsToMbps(range.coerce(stepped.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()))
    }
}
