package dev.fotogramia.engine.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Cómo llega un modelo al dispositivo (ADR-0008: nunca por red). */
@Serializable
enum class ModelDelivery {
    /** Empaquetado en el APK como asset, verificado en el build. */
    @SerialName("bundled") BUNDLED,

    /** El usuario lo importa desde un archivo; se verifica al copiarlo. */
    @SerialName("import") IMPORT,
}

/** Un modelo autorizado. Todos los campos vienen del manifiesto, la única fuente de verdad. */
@Serializable
data class ModelSpec(
    val id: String,
    val file: String,
    val kind: String,
    val delivery: ModelDelivery,
    val bytes: Long,
    val sha256: String,
    val license: String,
    val version: String,
    val url: String,
)

@Serializable
data class ModelManifest(val schemaVersion: Int, val models: List<ModelSpec>) {

    fun byId(id: String): ModelSpec = models.firstOrNull { it.id == id } ?: error("Modelo desconocido: $id")

    companion object {
        /** Ruta del manifiesto y de los modelos empaquetados dentro de los assets. */
        const val ASSET_DIR = "models"
        const val ASSET_MANIFEST = "$ASSET_DIR/manifest.json"

        private val json = Json { ignoreUnknownKeys = false }

        fun parse(text: String): ModelManifest = json.decodeFromString(serializer(), text)
    }
}

/** Identificadores de los modelos que usa el código; el manifiesto define el resto. */
object ModelIds {
    const val WHISPER_BASE = "whisper-base-q5_1"
    const val WHISPER_SMALL = "whisper-small-q5_1"
    const val SILERO_VAD = "silero-vad-6.2.0"
    const val SELFIE_SEGMENTER = "selfie-segmenter"
    const val SELFIE_SEGMENTER_LANDSCAPE = "selfie-segmenter-landscape"
    const val BLAZE_FACE_FULL_RANGE = "blaze-face-full-range"
    const val REAL_ESRGAN_X4 = "realesrgan-general-x4v3"

    val ALL = listOf(
        WHISPER_BASE, WHISPER_SMALL, SILERO_VAD, SELFIE_SEGMENTER, SELFIE_SEGMENTER_LANDSCAPE,
        BLAZE_FACE_FULL_RANGE, REAL_ESRGAN_X4,
    )
}
