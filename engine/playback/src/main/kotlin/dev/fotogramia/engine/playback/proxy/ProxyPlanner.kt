package dev.fotogramia.engine.playback.proxy

import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectSanity
import dev.fotogramia.engine.model.TrackKind

/**
 * Ajustes de la planificación y la validación. Los valores por defecto son los de producción; las
 * pruebas los reducen para trabajar con cifras pequeñas.
 */
internal data class ProxyConfig(
    /** Margen añadido antes y después de cada rango usado, para que un ajuste leve del recorte no regenere el proxy. */
    val marginUs: Long = 1_000_000,
    /** Dos rangos separados por esto o menos se funden en un solo archivo. */
    val mergeGapUs: Long = 2_000_000,
    /** Si los rangos planificados cubren esta fracción del medio, se hace un solo proxy del medio entero. */
    val wholeMediaCoverage: Double = 0.85,
    /** Diferencia tolerada entre la duración esperada de un proxy y la medida en el archivo. */
    val durationToleranceUs: Long = 250_000,
    /** Tiempo base del límite de una codificación; se suma [timeoutPerSourceSecond] veces la duración. */
    val timeoutBaseMs: Long = 60_000,
    val timeoutPerSourceSecond: Long = 6_000,
    /** Espacio libre que debe quedar en el disco tras escribir un proxy. */
    val diskReserveBytes: Long = 64L * 1024 * 1024,
)

/** Cuadros clave del video de origen. Las dos búsquedas son inclusivas. */
internal interface SyncPoints {
    /** Último cuadro clave en [timeUs] o antes; `null` si ninguno. */
    fun previousSyncUs(timeUs: Long): Long?

    /** Primer cuadro clave en [timeUs] o después; `null` si ninguno. */
    fun nextSyncUs(timeUs: Long): Long?
}

/**
 * Un archivo de proxy por generar: [core] es lo que usan los clips (unión de los rangos fundidos) y
 * [planned] es lo que se codifica, con márgenes y ajustado a cuadros clave.
 */
internal data class ProxyUnit(val core: ProxyRange, val planned: ProxyRange)

internal object ProxyPlanner {

    /** El medio puede tener proxy: es un video con una URI de un esquema admitido y duración conocida. */
    fun isCandidate(media: MediaRef): Boolean =
        media.kind == MediaKind.VIDEO && media.durationUs > 0 && ProjectSanity.allowedUri(media.uri)

    /**
     * Clips que pueden leer el proxy de [media]: los de pistas de video. Los clips en reversa leen su
     * propio proxy invertido, y los de pistas de audio siguen leyendo el original (el sonido es el
     * mismo y evita codificar video que nadie ve).
     */
    fun eligibleClips(project: Project, media: MediaRef): List<Clip> =
        project.tracks.filter { it.kind == TrackKind.VIDEO }
            .flatMap { it.clips }
            .filter { it.mediaId == media.id && !it.reversed && it.text == null }

    fun usedRanges(clips: List<Clip>): List<ProxyRange> = clips.map { ProxyRange(it.sourceStartUs, it.sourceEndUs) }

    /**
     * Rangos que se codifican para [used] en un medio de [mediaDurationUs]. Cada uso se amplía por
     * [ProxyConfig.marginUs] y se ajusta hacia atrás al cuadro clave anterior y hacia delante al
     * siguiente; los que quedan a [ProxyConfig.mergeGapUs] o menos se funden. Si lo que queda cubre
     * casi todo el medio, se codifica entero.
     */
    fun plan(used: List<ProxyRange>, sync: SyncPoints, mediaDurationUs: Long, config: ProxyConfig): List<ProxyUnit> {
        if (used.isEmpty() || mediaDurationUs <= 0) return emptyList()
        val expanded = used.asSequence()
            .filter { it.startUs < mediaDurationUs }
            .sortedBy { it.startUs }
            .map { use ->
                val start = sync.previousSyncUs((use.startUs - config.marginUs).coerceAtLeast(0))?.coerceIn(0, use.startUs) ?: 0L
                val end = (sync.nextSyncUs(use.endUs + config.marginUs) ?: mediaDurationUs).coerceIn(use.endUs, maxOf(use.endUs, mediaDurationUs))
                use to ProxyRange(start, maxOf(end, start + 1))
            }
            .toList()
        if (expanded.isEmpty()) return emptyList()

        val units = ArrayList<ProxyUnit>()
        var core = expanded.first().first
        var planned = expanded.first().second
        for ((use, range) in expanded.drop(1)) {
            if (range.startUs - planned.endUs <= config.mergeGapUs) {
                core = ProxyRange(minOf(core.startUs, use.startUs), maxOf(core.endUs, use.endUs))
                planned = ProxyRange(minOf(planned.startUs, range.startUs), maxOf(planned.endUs, range.endUs))
            } else {
                units += ProxyUnit(core, planned)
                core = use
                planned = range
            }
        }
        units += ProxyUnit(core, planned)

        if (units.size > 1 && units.sumOf { it.planned.durationUs } >= config.wholeMediaCoverage * mediaDurationUs) {
            val all = ProxyRange(0, mediaDurationUs)
            return listOf(ProxyUnit(ProxyRange(units.first().core.startUs, units.last().core.endUs), all))
        }
        return units
    }
}
