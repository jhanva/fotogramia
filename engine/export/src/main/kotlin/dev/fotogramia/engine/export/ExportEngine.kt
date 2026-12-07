package dev.fotogramia.engine.export

import dev.fotogramia.engine.model.Project
import java.io.File

/** Códec de video de salida. */
enum class VideoCodec(val mimeType: String) {
    H264("video/avc"),
    HEVC("video/hevc"),
}

data class ExportSettings(
    val videoCodec: VideoCodec = VideoCodec.H264,
)

data class ExportOutcome(
    val file: File,
    /** Duración aproximada que informa el muxer, o `C.TIME_UNSET`. */
    val approximateDurationUs: Long,
    val fileSizeBytes: Long,
    val width: Int,
    val height: Int,
    val videoEncoderName: String?,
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
