package dev.fotogramia.engine.model

import kotlinx.serialization.Serializable

/**
 * Documento de proyecto: fuente de verdad del editor (ADR-0001).
 *
 * Todos los tiempos son enteros en microsegundos. Se distinguen:
 * - tiempo de proyecto: posición en la timeline;
 * - tiempo de fuente: posición dentro del medio original;
 * - tiempo relativo del clip: desde el inicio del clip en la timeline (lo usan los keyframes).
 */
@Serializable
data class Project(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val id: String,
    val name: String,
    val canvas: Canvas,
    val media: List<MediaRef> = emptyList(),
    val tracks: List<Track> = emptyList(),
) {
    fun mediaById(id: String): MediaRef? = media.firstOrNull { it.id == id }

    /** Fin del último clip de cualquier pista, en tiempo de proyecto. */
    val durationUs: Long
        get() = tracks.maxOfOrNull { track -> track.clips.maxOfOrNull { it.timelineEndUs } ?: 0L } ?: 0L

    /** Cuadro que representa al proyecto en la lista: el inicio del primer clip de video visible. */
    val cover: Cover?
        get() = tracks.asSequence()
            .filter { it.kind == TrackKind.VIDEO && !it.hidden }
            .flatMap { it.clips }
            .minByOrNull { it.timelineStartUs }
            ?.let { clip -> mediaById(clip.mediaId)?.let { Cover(it, clip.sourceStartUs) } }

    /** Hay sonido en la salida: algún clip de una pista de video visible y sin silenciar usa un medio con audio. */
    val hasAudibleAudio: Boolean
        get() = tracks.any { track ->
            track.kind == TrackKind.VIDEO && !track.hidden && !track.muted &&
                track.clips.any { mediaById(it.mediaId)?.hasAudio == true }
        }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

/** Medio y tiempo de fuente del cuadro de portada. */
data class Cover(val media: MediaRef, val sourceTimeUs: Long)

/** Lienzo de salida. La frecuencia se expresa como fracción para soportar 29.97 y similares. */
@Serializable
data class Canvas(
    val width: Int,
    val height: Int,
    val frameRateNum: Int = 30,
    val frameRateDen: Int = 1,
) {
    init {
        require(width > 0 && height > 0) { "El lienzo debe tener dimensiones positivas" }
        require(frameRateNum > 0 && frameRateDen > 0) { "La frecuencia de cuadros debe ser positiva" }
    }

    val frameDurationUs: Long
        get() = 1_000_000L * frameRateDen / frameRateNum
}

@Serializable
enum class MediaKind { VIDEO, IMAGE, AUDIO }

/**
 * Referencia a un medio original. Nunca se modifica el archivo; la huella permite
 * relocalizarlo si la URI deja de ser válida.
 */
@Serializable
data class MediaRef(
    val id: String,
    val uri: String,
    val kind: MediaKind,
    val durationUs: Long,
    val width: Int = 0,
    val height: Int = 0,
    val hasAudio: Boolean = false,
    val fingerprint: String = "",
)

@Serializable
enum class TrackKind { VIDEO, AUDIO }

@Serializable
data class Track(
    val id: String,
    val kind: TrackKind,
    val clips: List<Clip> = emptyList(),
    val muted: Boolean = false,
    val hidden: Boolean = false,
    val locked: Boolean = false,
)
