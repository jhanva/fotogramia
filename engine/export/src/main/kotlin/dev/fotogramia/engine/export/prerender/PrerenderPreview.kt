package dev.fotogramia.engine.export.prerender

import dev.fotogramia.engine.model.Background
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MasterBus
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import java.io.File

/**
 * Un tramo listo dentro del preview derivado (un segmento o, unidos, todo lo cubierto). [original] es su rango en el proyecto original;
 * en el preview ocupa `[previewStartUs, previewStartUs + durationUs)`. [durationUs] es lo que se
 * reproduce del archivo: la duración planeada, o la medida si el archivo salió algo más corto.
 */
data class PreviewSegment(
    val index: Int,
    val original: PrerenderRange,
    val previewStartUs: Long,
    val durationUs: Long,
    val key: PrerenderKey,
    val file: File,
) {
    val previewEndUs: Long get() = previewStartUs + durationUs
}

/**
 * Contrato con la app: el resultado de un prerender que se puede reproducir.
 *
 * [project] es un [Project] derivado y temporal, solo para la vista previa. Contiene una pista de
 * video con un clip por segmento prerenderizado (uno solo si se unieron), en el orden y la duración del original, sin
 * efectos, transformaciones, velocidad, textos, pistas de audio, mezclador ni limitador maestro:
 * todo eso ya está dentro de los archivos, así que no se aplica dos veces. Se carga en el motor de
 * preview como cualquier proyecto (`PreviewEngine.setProject`). Nunca se exporta ni se guarda: el
 * export siempre parte del documento original.
 *
 * El derivado empieza en cero. [toPreviewUs] y [toOriginalUs] convierten entre su línea de tiempo y
 * la del original; [coverage] es el intervalo del original que cubre. Mientras el preview esté en
 * uso hay que mantenerlo abierto: [close] libera la reserva de sus archivos en la caché (un
 * preview cerrado puede quedarse sin archivos en cualquier momento).
 */
class PrerenderPreview internal constructor(
    val project: Project,
    val coverage: PrerenderRange,
    val segments: List<PreviewSegment>,
    private val lease: PrerenderLease,
) : AutoCloseable {

    /** Duración del preview derivado. */
    val durationUs: Long get() = segments.last().previewEndUs

    /** Posición del preview que corresponde a [originalUs], o `null` si queda fuera de [coverage]. */
    fun toPreviewUs(originalUs: Long): Long? {
        val segment = segments.firstOrNull { originalUs in it.original } ?: return null
        return (segment.previewStartUs + (originalUs - segment.original.startUs)).coerceAtMost(segment.previewEndUs)
    }

    /** Posición del original que corresponde a [previewUs]; se acota a [coverage]. */
    fun toOriginalUs(previewUs: Long): Long {
        val clamped = previewUs.coerceIn(0, durationUs)
        val segment = segments.firstOrNull { clamped < it.previewEndUs } ?: segments.last()
        return (segment.original.startUs + (clamped - segment.previewStartUs)).coerceIn(segment.original.startUs, segment.original.endUs)
    }

    override fun close() = lease.close()

    internal companion object {

        /** Identificador del proyecto derivado; el prefijo deja reconocerlo y no guardarlo. */
        const val PROJECT_ID_PREFIX = "prerender-"
        const val TRACK_ID = "prerender-video"

        /**
         * Deriva el proyecto de preview de [original] con los segmentos listos de [ready] (en orden,
         * contiguos). Cada archivo entra como un medio de video con audio solo si su ventana sonaba.
         */
        fun buildJoined(
            original: Project,
            index: Int,
            coverage: PrerenderRange,
            joined: CachedRender,
            lease: PrerenderLease,
        ): PrerenderPreview {
            // Un solo archivo con el video de todos los segmentos en su instante original: un tramo de punta a punta.
            val whole = PrerenderSegment(index, coverage, joined.key, original)
            return build(original, listOf(whole to joined), lease)
        }

        fun build(original: Project, ready: List<Pair<PrerenderSegment, CachedRender>>, lease: PrerenderLease): PrerenderPreview {
            require(ready.isNotEmpty()) { "No hay segmentos listos" }
            val canvas = original.canvas.copy(frameRateAuto = false)
            val media = mutableListOf<MediaRef>()
            val clips = mutableListOf<Clip>()
            val segments = mutableListOf<PreviewSegment>()
            var cursor = 0L
            for ((segment, cached) in ready) {
                val planned = segment.range.durationUs
                val duration = minOf(planned, cached.info.durationUs)
                val mediaId = "$PROJECT_ID_PREFIX${cached.key.short}"
                if (media.none { it.id == mediaId }) {
                    media += MediaRef(
                        id = mediaId,
                        uri = fileUri(cached.file),
                        kind = MediaKind.VIDEO,
                        durationUs = cached.info.durationUs,
                        width = cached.info.width,
                        height = cached.info.height,
                        hasAudio = cached.info.hasAudio,
                        fingerprint = cached.key.value,
                        // Misma frecuencia que el lienzo: el preview derivado no necesita cadencia propia.
                        frameRateNum = canvas.frameRateNum,
                        frameRateDen = canvas.frameRateDen,
                    )
                }
                clips += Clip(
                    id = "$PROJECT_ID_PREFIX${segment.index}-${cached.key.short}",
                    mediaId = mediaId,
                    timelineStartUs = cursor,
                    sourceStartUs = 0,
                    sourceDurationUs = duration,
                )
                segments += PreviewSegment(segment.index, segment.range, cursor, duration, cached.key, cached.file)
                cursor += duration
            }
            val derived = Project(
                id = PROJECT_ID_PREFIX + ready.first().second.key.short,
                name = "Preview prerenderizado",
                canvas = canvas,
                media = media,
                tracks = listOf(Track(TRACK_ID, TrackKind.VIDEO, clips)),
                background = Background.DEFAULT,
                // Neutro: el sonido ya salió del bus maestro del original al renderizar.
                master = MasterBus(gainDb = 0f, limiter = false),
            )
            val coverage = PrerenderRange(ready.first().first.range.startUs, ready.last().first.range.endUs)
            return PrerenderPreview(derived, coverage, segments, lease)
        }

        private fun fileUri(file: File): String = "file://" + file.toURI().rawPath
    }
}
