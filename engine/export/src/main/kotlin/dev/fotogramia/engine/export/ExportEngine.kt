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
 */
data class ExportSettings(
    val videoCodec: VideoCodec = VideoCodec.H264,
    val shortSide: Int? = null,
    val quality: ExportQuality = ExportQuality.STANDARD,
    val keepHdr: Boolean = false,
    val audioOnly: Boolean = false,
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
        val factor = if (codec == VideoCodec.HEVC) HEVC_FACTOR else 1.0
        return (width.toDouble() * height * frameRate * quality.bitsPerPixel * factor).toInt()
    }
}
