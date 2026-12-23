package dev.fotogramia.engine.export.prerender

import dev.fotogramia.engine.export.ExportFormat
import dev.fotogramia.engine.export.ExportQuality
import dev.fotogramia.engine.export.ExportSettings
import dev.fotogramia.engine.export.VideoCodec
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Project

/**
 * Intervalo `[startUs, endUs)` en tiempo de proyecto del documento original. Es la unidad con la
 * que la app pide un prerenderizado y con la que el motor informa lo que ya está listo.
 */
data class PrerenderRange(val startUs: Long, val endUs: Long) {
    init {
        require(startUs >= 0) { "El rango no puede empezar antes de cero" }
        require(endUs > startUs) { "El rango debe durar más de cero" }
    }

    val durationUs: Long get() = endUs - startUs

    operator fun contains(timeUs: Long): Boolean = timeUs in startUs until endUs

    fun intersects(other: PrerenderRange): Boolean = startUs < other.endUs && other.startUs < endUs

    fun covers(other: PrerenderRange): Boolean = startUs <= other.startUs && other.endUs <= endUs

    companion object {
        /** Todo el proyecto, o `null` si no tiene duración. */
        fun whole(project: Project): PrerenderRange? =
            project.durationUs.takeIf { it > 0 }?.let { PrerenderRange(0, it) }
    }
}

/**
 * Clave de contenido de un segmento prerenderizado: SHA-256 en hexadecimal de todo lo que decide
 * sus píxeles y su sonido (ver [PrerenderKeys]). Dos segmentos con la misma clave producen el mismo
 * archivo, así que la clave es también el nombre del archivo en la caché.
 */
@JvmInline
value class PrerenderKey(val value: String) {
    init {
        require(PATTERN.matches(value)) { "Clave de prerender inválida" }
    }

    /** Forma corta para registros y para el identificador de los medios derivados. */
    val short: String get() = value.take(SHORT_LENGTH)

    override fun toString(): String = short

    companion object {
        private val PATTERN = Regex("^[0-9a-f]{64}$")
        private const val SHORT_LENGTH = 12
    }
}

/**
 * Cómo se codifica el preview. Es una calidad de vista previa, no de entrega: por omisión baja el
 * lado corto a 720 px (nunca amplía el lienzo) y usa H.264 en SDR, que cualquier dispositivo sabe
 * decodificar sin pasar por rutas costosas. [salt] es el contexto global de invalidación: cambiarlo
 * (por ejemplo, con la versión de la app o de Media3) invalida toda la caché sin borrarla a mano.
 */
data class PrerenderProfile(
    val shortSide: Int? = DEFAULT_SHORT_SIDE,
    val videoCodec: VideoCodec = VideoCodec.H264,
    val quality: ExportQuality = ExportQuality.STANDARD,
    val salt: String = "",
) {
    init {
        require(shortSide == null || shortSide >= MIN_SHORT_SIDE) { "Lado corto demasiado pequeño" }
    }

    /** Lado corto efectivo para [canvas]: el del perfil sin ampliar el lienzo. */
    fun effectiveShortSide(canvas: Canvas): Int? = shortSide?.let { minOf(it, minOf(canvas.width, canvas.height)) }

    /** Ajustes de exportación del preview: siempre SDR y con audio. */
    fun exportSettings(canvas: Canvas): ExportSettings =
        ExportSettings(videoCodec = videoCodec, shortSide = effectiveShortSide(canvas), quality = quality, keepHdr = false)

    /** Tamaño de salida de un lienzo, para estimar el peso del archivo. */
    fun outputSize(canvas: Canvas): Pair<Int, Int> = ExportFormat.outputSize(canvas.width, canvas.height, effectiveShortSide(canvas))

    /** Huella textual de todo lo que cambia el archivo de salida; entra en la clave. */
    internal fun fingerprint(canvas: Canvas): String =
        "codec=${videoCodec.mimeType};quality=${quality.name};side=${effectiveShortSide(canvas)};salt=$salt"

    companion object {
        const val DEFAULT_SHORT_SIDE = 720
        const val MIN_SHORT_SIDE = 64
    }
}

/**
 * Límites de la caché. [maxBytes] es el tope de disco que se respeta al recortar; [maxEntries]
 * acota también el número de archivos. Son límites suaves solo en un caso: los segmentos fijados
 * por un preview en uso o protegidos por el prerender en curso nunca se borran para cumplirlos.
 */
data class PrerenderLimits(
    val maxBytes: Long = DEFAULT_MAX_BYTES,
    val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    init {
        require(maxBytes > 0 && maxEntries > 0) { "Los límites deben ser positivos" }
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 256L * 1024 * 1024
        const val DEFAULT_MAX_ENTRIES = 48
    }
}

/** Avance de un prerender: [percent] es global (0 a 100) y pondera cada segmento por su duración. */
data class PrerenderProgress(
    /** Segmentos que faltaba renderizar al empezar (los que ya estaban en caché no cuentan). */
    val segmentsToRender: Int,
    /** Segmentos terminados de ese total. */
    val segmentsDone: Int,
    val percent: Int,
)

/** Estado de un segmento respecto a la caché. */
enum class SegmentState { READY, MISSING }

/** Segmento del plan con su estado en la caché; [range] está en tiempo del proyecto original. */
data class SegmentStatus(val index: Int, val range: PrerenderRange, val key: PrerenderKey, val state: SegmentState)

/**
 * Estado del prerender de un proyecto sin renderizar nada. [readyIntervals] son los intervalos del
 * proyecto original, ya unidos, cuyos segmentos están listos: la app puede reproducir el preview
 * derivado cuando el cabezal y el rango que quiere ver caen dentro de uno de ellos.
 */
data class PrerenderStatus(
    val segments: List<SegmentStatus>,
    val readyIntervals: List<PrerenderRange>,
) {
    val isComplete: Boolean get() = segments.isNotEmpty() && segments.all { it.state == SegmentState.READY }

    /** Intervalo listo que contiene a [timeUs], o `null` si ese instante aún no está prerenderizado. */
    fun readyIntervalAt(timeUs: Long): PrerenderRange? = readyIntervals.firstOrNull { timeUs in it }
}

/** Fallo del prerender. El proyecto original sigue intacto: la app reproduce el original como respaldo. */
open class PrerenderException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** El proyecto o el rango no tienen nada que renderizar. */
class NothingToPrerenderException(message: String) : PrerenderException(message)

/** El prerender pedido no cabe en el límite de la caché o en el disco libre. */
class PrerenderTooLargeException(val estimatedBytes: Long, val limitBytes: Long) :
    PrerenderException("El prerender necesita unos $estimatedBytes bytes y el límite es $limitBytes")

/** Falló la codificación del segmento [segmentIndex]; los segmentos anteriores quedan en caché. */
class PrerenderFailedException(val segmentIndex: Int, message: String, cause: Throwable? = null) :
    PrerenderException(message, cause)
