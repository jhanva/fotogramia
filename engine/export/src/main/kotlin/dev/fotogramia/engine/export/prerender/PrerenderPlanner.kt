package dev.fotogramia.engine.export.prerender

import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectCodec
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.timeline.PreviewKey
import java.security.MessageDigest

/**
 * Segmento del plan. [window] es el proyecto recortado que se renderiza (ver [RangeWindow]) y
 * [key] su clave de contenido; [range] está en tiempo del proyecto original.
 */
data class PrerenderSegment(
    val index: Int,
    val range: PrerenderRange,
    val key: PrerenderKey,
    val window: Project,
)

/**
 * Partición del proyecto en segmentos con clave propia. [segments] cubre todo el proyecto (así se
 * sabe qué claves siguen vigentes); [selected] son los que toca el rango pedido y [coverage] el
 * intervalo que ocupan: el rango pedido ampliado hasta los límites de segmento, que es lo que
 * realmente se prerenderiza y se reproduce.
 */
data class PrerenderPlan(
    val requested: PrerenderRange,
    val segments: List<PrerenderSegment>,
    val selected: List<PrerenderSegment>,
    val coverage: PrerenderRange,
) {
    val liveKeys: Set<PrerenderKey> get() = segments.mapTo(LinkedHashSet()) { it.key }
}

/**
 * Planificador del prerender selectivo. Parte el proyecto en segmentos cortando solo en uniones
 * duras (sin transición) de la pista principal, a razón de unos [DEFAULT_TARGET_SEGMENT_US] por
 * segmento, y da a cada uno una clave de contenido. Así una edición solo invalida los segmentos
 * cuya ventana cambia y el resto se reutiliza.
 *
 * Con atenuación automática (ducking) en alguna pista el proyecto es un único segmento: la
 * atenuación depende de clips de otra pista hasta 2 s antes y 4 s después de cada tramo, y una
 * ventana recortada no los vería, así que partir el proyecto cambiaría el sonido en los cortes.
 */
object PrerenderPlanner {

    const val DEFAULT_TARGET_SEGMENT_US = 4_000_000L

    /** Uniones duras de la pista principal donde se puede cortar, en tiempo de proyecto y orden creciente. */
    fun cutPoints(project: Project): List<Long> {
        if (project.tracks.any { it.mixer.ducking != null }) return emptyList()
        val end = project.durationUs
        val clips = project.mainTrack?.clips?.sortedBy { it.timelineStartUs } ?: return emptyList()
        return clips.drop(1)
            .filter { it.transitionIn == null && it.timelineStartUs in 1 until end }
            .map { it.timelineStartUs }
            .filter { RangeWindow.isCuttable(project, it) }
            .distinct()
    }

    /** Rangos contiguos que cubren `[0, durationUs)`; vacío si el proyecto no tiene duración. */
    fun segmentation(project: Project, targetSegmentUs: Long = DEFAULT_TARGET_SEGMENT_US): List<PrerenderRange> {
        require(targetSegmentUs > 0) { "El tamaño objetivo debe ser positivo" }
        val end = project.durationUs
        if (end <= 0) return emptyList()
        val bounds = mutableListOf(0L)
        for (cut in cutPoints(project)) if (cut - bounds.last() >= targetSegmentUs) bounds += cut
        // Un resto corto se une al segmento anterior: un segmento de unos pocos cuadros solo añade un cambio de archivo.
        if (bounds.size > 1 && end - bounds.last() < targetSegmentUs / 2) bounds.removeAt(bounds.lastIndex)
        bounds += end
        return bounds.zipWithNext { a, b -> PrerenderRange(a, b) }
    }

    /**
     * Plan del proyecto para [requested] (todo el proyecto si es `null`), con la clave de cada
     * segmento. Lanza [NothingToPrerenderException] si no hay nada que renderizar.
     */
    fun plan(
        project: Project,
        requested: PrerenderRange? = null,
        profile: PrerenderProfile = PrerenderProfile(),
        targetSegmentUs: Long = DEFAULT_TARGET_SEGMENT_US,
    ): PrerenderPlan {
        val main = project.mainTrack
        if (main == null || main.clips.isEmpty()) throw NothingToPrerenderException("El proyecto no tiene clips en la pista principal")
        val whole = PrerenderRange.whole(project) ?: throw NothingToPrerenderException("El proyecto no tiene duración")
        val wanted = requested?.let {
            if (it.startUs >= whole.endUs) throw NothingToPrerenderException("El rango queda fuera del proyecto")
            PrerenderRange(it.startUs, minOf(it.endUs, whole.endUs))
        } ?: whole
        val segments = segmentation(project, targetSegmentUs).mapIndexed { index, range ->
            val window = RangeWindow.of(project, range.startUs, range.endUs)
            PrerenderSegment(index, range, PrerenderKeys.of(window, profile), window)
        }
        val selected = segments.filter { it.range.intersects(wanted) }
        if (selected.isEmpty()) throw NothingToPrerenderException("El rango no toca ningún segmento")
        return PrerenderPlan(wanted, segments, selected, PrerenderRange(selected.first().range.startUs, selected.last().range.endUs))
    }
}

/**
 * Claves de contenido. La clave de un segmento cubre:
 * - la ventana del proyecto reducida a lo que la compilación lee ([PreviewKey]): sus clips con
 *   efectos, velocidad, transformaciones, textos y keyframes, las pistas y su orden, el mezclador,
 *   el bus maestro, el fondo, el lienzo y la frecuencia, y las referencias de los medios que usa
 *   (URI, huella y medio invertido);
 * - el perfil de codificación y su sal global;
 * - la versión del formato de clave.
 * Como la ventana va desplazada a cero, el mismo contenido en otra posición de la línea de tiempo
 * reutiliza el archivo. Lo que no entra: el contenido de archivos externos referidos por URI
 * (tablas LUT, imágenes superpuestas) más allá de su URI, y las demás pistas fuera de la ventana.
 */
object PrerenderKeys {

    /** Versión del formato de clave: súbela si cambia lo que significa un archivo de la caché. */
    private const val KEY_FORMAT = 1

    fun of(window: Project, profile: PrerenderProfile): PrerenderKey {
        val canonical = buildString {
            append("fotogramia-prerender/").append(KEY_FORMAT).append('\n')
            append(profile.fingerprint(window.canvas)).append('\n')
            append(ProjectCodec.encode(PreviewKey.of(window)))
        }
        return digestOf(canonical)
    }

    /**
     * Clave del sonido continuo de [window]. Los rótulos no suenan y quedan fuera, así que editar un
     * texto reutiliza el archivo.
     */
    fun audioOf(window: Project, profile: PrerenderProfile): PrerenderKey {
        val audible = window.copy(tracks = window.tracks.filter { it.kind != TrackKind.TEXT })
        return digestOf(
            "fotogramia-prerender-audio/$KEY_FORMAT\n${profile.salt}\n${window.durationUs}\n" +
                ProjectCodec.encode(PreviewKey.of(audible)),
        )
    }

    /** Clave del archivo único: los segmentos que une, en orden, y el sonido. */
    fun joinOf(segments: List<PrerenderSegment>, audioKey: PrerenderKey?): PrerenderKey =
        digestOf(
            "fotogramia-prerender-union/$KEY_FORMAT\n" +
                segments.joinToString("\n") { "${it.key.value}:${it.range.durationUs}" } +
                "\naudio=${audioKey?.value}",
        )

    private fun digestOf(canonical: String): PrerenderKey {
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        return PrerenderKey(digest.joinToString("") { "%02x".format(it) })
    }
}
