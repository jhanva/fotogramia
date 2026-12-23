package dev.fotogramia.engine.export

import dev.fotogramia.engine.model.Project
import java.io.File

/** Códec de video de salida. */
enum class VideoCodec(val mimeType: String) {
    H264("video/avc"),
    HEVC("video/hevc"),
}

/** Calidad del video: bits por píxel y cuadro antes de corregir por códec (ADR-0020). */
enum class ExportQuality(val label: String, val bitsPerPixel: Double) {
    STANDARD("Normal", 0.1),
    HIGH("Alta", 0.2),
}

/**
 * Ajustes de una exportación. [shortSide] es el lado corto de salida en píxeles (`null` usa el
 * lienzo); [keepHdr] conserva el HDR de los medios, si no se convierte a SDR. Con [audioOnly] solo
 * se exporta el sonido, en AAC dentro de un MP4 (M4A), y los ajustes de video no cuentan.
 *
 * [customBitrateMbps] pide una tasa de video en megabits por segundo; con `null` (el modo
 * automático) la tasa sale de [quality]. Es una petición al codificador, no una garantía: los
 * codificadores de hardware se desvían de ella según la escena, y el archivo final puede salir
 * con otra tasa media.
 */
data class ExportSettings(
    val videoCodec: VideoCodec = VideoCodec.H264,
    val shortSide: Int? = null,
    val quality: ExportQuality = ExportQuality.STANDARD,
    val keepHdr: Boolean = false,
    val audioOnly: Boolean = false,
    val customBitrateMbps: Double? = null,
)

data class ExportOutcome(
    val file: File,
    /** Duración aproximada que informa el muxer, o `C.TIME_UNSET`. */
    val approximateDurationUs: Long,
    val fileSizeBytes: Long,
    val width: Int,
    val height: Int,
    val videoEncoderName: String?,
    /** Tasa media de video que informa el muxer, si la conoce. */
    val averageVideoBitrate: Int? = null,
    /** La salida conserva HDR (HLG o PQ). */
    val hdr: Boolean = false,
)

class ExportFailedException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Exporta un proyecto a un archivo MP4 (ADR-0002). La UI depende de esta interfaz, nunca de
 * Media3 directamente. Cancelar la corrutina cancela la exportación y borra el archivo parcial.
 */
interface ExportEngine {
    suspend fun export(
        project: Project,
        output: File,
        settings: ExportSettings = ExportSettings(),
        onProgress: (Int) -> Unit = {},
    ): ExportOutcome
}

/** Tamaño y tasa de bits de salida, sin dependencias de Android (ADR-0020). */
object ExportFormat {

    /** HEVC necesita alrededor del 60 % de la tasa de H.264 para una calidad parecida. */
    private const val HEVC_FACTOR = 0.6

    /**
     * Tamaño de salida para un lienzo de [width] x [height] con lado corto [shortSide]: conserva la
     * proporción y redondea a pares, como piden los codificadores. Sin [shortSide], el lienzo.
     */
    fun outputSize(width: Int, height: Int, shortSide: Int?): Pair<Int, Int> {
        if (shortSide == null) return width to height
        val scale = shortSide.toDouble() / minOf(width, height)
        fun even(value: Double) = (Math.round(value / 2) * 2).toInt().coerceAtLeast(2)
        return even(width * scale) to even(height * scale)
    }

    fun videoBitrate(width: Int, height: Int, frameRate: Double, codec: VideoCodec, quality: ExportQuality): Int {
        return (width.toDouble() * height * frameRate * quality.bitsPerPixel * codecFactor(codec)).toInt()
    }

    /**
     * Tasa de video, en bits por segundo, que se pedirá al codificador: la manual de [settings] si
     * la hay y si no la automática de su calidad. Una petición, no un resultado medido.
     */
    fun requestedBitrate(width: Int, height: Int, frameRate: Double, settings: ExportSettings): Int =
        settings.customBitrateMbps?.let(::mbpsToBps) ?: videoBitrate(width, height, frameRate, settings.videoCodec, settings.quality)

    /**
     * Rango de tasa de video que se acepta pedir a mano para un video de [width] x [height] a
     * [frameRate]: de 0,02 a 0,4 bits por píxel y cuadro (el automático va de 0,1 a 0,2), con el
     * factor del [codec] y un mínimo de 0,5 Mbps. Son límites propios, no de una norma: por debajo
     * la imagen se deshace y por encima el archivo crece sin ganancia visible. [deviceMaxBitsPerSecond]
     * es el máximo que informa el codificador del dispositivo, si se conoce, y lo recorta.
     */
    fun safeBitrateRange(width: Int, height: Int, frameRate: Double, codec: VideoCodec, deviceMaxBitsPerSecond: Int? = null): BitrateRange {
        val pixelsPerSecond = width.toDouble() * height * frameRate * codecFactor(codec)
        val low = maxOf(MIN_BITRATE_FLOOR, ceilToStep(pixelsPerSecond * MIN_BITS_PER_PIXEL))
        var high = maxOf(low, floorToStep(pixelsPerSecond * MAX_BITS_PER_PIXEL))
        if (deviceMaxBitsPerSecond != null && deviceMaxBitsPerSecond > 0) high = minOf(high, deviceMaxBitsPerSecond)
        return BitrateRange(minOf(low, high), high)
    }

    /** Motivo por el que [mbps] no sirve como tasa manual dentro de [range], o `null` si sirve. */
    fun bitrateError(mbps: Double?, range: BitrateRange): String? {
        if (mbps == null) return null
        if (!mbps.isFinite() || mbps <= 0.0) return "La tasa de video debe ser un número positivo de Mbps"
        val bps = mbpsToBps(mbps)
        return when {
            bps < range.minBitsPerSecond -> "La tasa de video mínima para este video es ${mbpsLabel(range.minBitsPerSecond)}"
            bps > range.maxBitsPerSecond -> "La tasa de video máxima para este video es ${mbpsLabel(range.maxBitsPerSecond)}"
            else -> null
        }
    }

    fun mbpsToBps(mbps: Double): Int = Math.round(mbps * BITS_PER_MEGABIT).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

    fun bpsToMbps(bitsPerSecond: Int): Double = bitsPerSecond / BITS_PER_MEGABIT

    private fun mbpsLabel(bitsPerSecond: Int) = String.format(java.util.Locale.ROOT, "%.1f Mbps", bpsToMbps(bitsPerSecond))

    private fun codecFactor(codec: VideoCodec) = if (codec == VideoCodec.HEVC) HEVC_FACTOR else 1.0

    private fun ceilToStep(bits: Double): Int = (Math.ceil(bits / BITRATE_STEP) * BITRATE_STEP).coerceAtMost(Int.MAX_VALUE.toDouble()).toInt()

    private fun floorToStep(bits: Double): Int = (Math.floor(bits / BITRATE_STEP) * BITRATE_STEP).coerceAtMost(Int.MAX_VALUE.toDouble()).toInt()

    private const val MIN_BITS_PER_PIXEL = 0.02
    private const val MAX_BITS_PER_PIXEL = 0.4
    private const val MIN_BITRATE_FLOOR = 500_000
    private const val BITRATE_STEP = 100_000.0
    private const val BITS_PER_MEGABIT = 1_000_000.0
}

/** Rango de tasa de video aceptado, en bits por segundo, con ambos extremos incluidos. */
data class BitrateRange(val minBitsPerSecond: Int, val maxBitsPerSecond: Int) {
    init {
        require(minBitsPerSecond in 1..maxBitsPerSecond) { "Rango de tasa inválido" }
    }

    operator fun contains(bitsPerSecond: Int): Boolean = bitsPerSecond in minBitsPerSecond..maxBitsPerSecond

    fun coerce(bitsPerSecond: Int): Int = bitsPerSecond.coerceIn(minBitsPerSecond, maxBitsPerSecond)

    val minMbps: Double get() = minBitsPerSecond / 1_000_000.0
    val maxMbps: Double get() = maxBitsPerSecond / 1_000_000.0
}
