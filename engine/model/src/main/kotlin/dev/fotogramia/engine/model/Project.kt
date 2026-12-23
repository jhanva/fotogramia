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
    val background: Background = Background.DEFAULT,
    /** Bus maestro del mezclador (ADR-0018). */
    val master: MasterBus = MasterBus.DEFAULT,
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

    /**
     * Hay sonido en la salida: algún clip audible (volumen mayor que cero) de una pista de video
     * visible o de audio, sin silenciar, usa un medio con audio.
     */
    val hasAudibleAudio: Boolean
        get() = tracks.any { trackHasAudibleAudio(it) }

    fun trackHasAudibleAudio(track: Track): Boolean {
        val playable = when (track.kind) {
            TrackKind.VIDEO -> !track.hidden
            TrackKind.AUDIO -> true
            TrackKind.TEXT -> false
        }
        return playable && !track.muted && track.clips.any { clipHasSound(it) }
    }

    /** El clip usa un medio con audio y su volumen no es siempre cero. */
    fun clipHasSound(clip: Clip): Boolean =
        !clip.volume.isZero && mediaById(clip.mediaId).let { it != null && (it.hasAudio || it.kind == MediaKind.AUDIO) }

    /** Pistas que suenan en la salida, en el orden del documento: las que muestra el mezclador. */
    val soundTracks: List<Track>
        get() = tracks.filter { it.kind != TrackKind.TEXT && it.clips.any { clip -> clipHasSound(clip) } }

    /** Pista principal: la primera de video. Es magnética y la única con transiciones. */
    val mainTrack: Track?
        get() = tracks.firstOrNull { it.kind == TrackKind.VIDEO }

    fun isMainTrack(trackId: String): Boolean = mainTrack?.id == trackId

    companion object {
        const val CURRENT_SCHEMA_VERSION = 6
    }
}

/** Medio y tiempo de fuente del cuadro de portada. */
data class Cover(val media: MediaRef, val sourceTimeUs: Long)

/**
 * Lienzo de salida. La frecuencia se expresa como fracción para soportar 29.97 y similares y es
 * el contrato con el motor: la vista previa y el export limitan los cuadros a esta rejilla. Con
 * [frameRateAuto] el historial la lleva a la del primer video del proyecto (`FrameRates.follow`);
 * un proyecto nuevo o existente solo entra en ese modo si el usuario lo elige.
 */
@Serializable
data class Canvas(
    val width: Int,
    val height: Int,
    val frameRateNum: Int = 30,
    val frameRateDen: Int = 1,
    val frameRateAuto: Boolean = false,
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
    /** Proxy invertido del medio completo para clips en reversa (ADR-0015); vacío si no existe. */
    val reversedUri: String = "",
    /** Frecuencia de cuadros medida del video como fracción; 0 si no se conoce (medios de versiones anteriores). */
    val frameRateNum: Int = 0,
    val frameRateDen: Int = 1,
) {
    /** La sonda midió la frecuencia de este medio. */
    val frameRateKnown: Boolean get() = frameRateNum > 0 && frameRateDen > 0

    /** Cuadros por segundo medidos; 0 si no se conocen. */
    val frameRate: Double get() = if (frameRateKnown) frameRateNum.toDouble() / frameRateDen else 0.0
}

@Serializable
enum class TrackKind {
    /** Clips de video o imagen. */
    VIDEO,

    /** Clips de audio, o el sonido de un video. */
    AUDIO,

    /** Clips de texto, sin medio. */
    TEXT,
}

@Serializable
data class Track(
    val id: String,
    val kind: TrackKind,
    val clips: List<Clip> = emptyList(),
    val muted: Boolean = false,
    val hidden: Boolean = false,
    val locked: Boolean = false,
    /** Canal del mezclador; solo cuenta en pistas con sonido (ADR-0018). */
    val mixer: TrackMixer = TrackMixer.DEFAULT,
    /** Nombre puesto por el usuario; vacío muestra el nombre por defecto de su tipo (ADR-0027). */
    val name: String = "",
    /** Creada a mano: sobrevive vacía. Las creadas al añadir un clip desaparecen al quedar vacías (ADR-0027). */
    val manual: Boolean = false,
)
