package dev.fotogramia.app.preview

import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.feature.editor.PreviewMode
import dev.fotogramia.feature.editor.PreviewResolution
import dev.fotogramia.feature.editor.PreviewSegment
import dev.fotogramia.feature.editor.PreviewSegmentStatus
import dev.fotogramia.feature.editor.PreviewSettings

/*
 * Lógica pura (sin Android) de la integración de la vista previa: qué modo y qué resolución se
 * traducen en proxies y en perfil de prerender, cómo se mide la carga y cómo se componen los
 * tramos de la línea de tiempo. Vive aparte de la sesión para probarla en JVM.
 */

/** Intervalo `[startUs, endUs)` en tiempo del proyecto original. */
internal data class TimeRange(val startUs: Long, val endUs: Long) {
    init {
        require(startUs >= 0 && endUs > startUs) { "Intervalo inválido: $startUs a $endUs" }
    }

    operator fun contains(timeUs: Long): Boolean = timeUs in startUs until endUs

    fun intersects(other: TimeRange): Boolean = startUs < other.endUs && other.startUs < endUs
}

/** Perfil con el que se prerenderiza: lado corto (`null` es el lienzo del proyecto) y calidad. */
internal data class PrerenderSpec(val shortSide: Int?, val high: Boolean)

/** Lo que las elecciones del usuario piden al motor: proxies (lado corto, `null` usa los originales) y prerender. */
internal data class PreviewPlan(val proxySide: Int?, val prerender: PrerenderSpec)

internal object PreviewPlanner {

    /** Lado de los proxies del modo Rendimiento cuando la resolución elegida es la original. */
    const val PERFORMANCE_SIDE = 720

    /** Lados que `RangeProxyEngine` admite, de mayor a menor. */
    private val LADDER = listOf(1080, 720, 480)

    /**
     * Traduce [settings] a lo que se prepara. [autoSide] es el lado al que el modo Automático bajó
     * al medir que el dispositivo no sostenía la reproducción (`null` si no hizo falta bajar).
     *
     * - Calidad no degrada: usa los medios originales o, si el usuario fijó un tope, ese tope.
     * - Rendimiento puede degradar: con la resolución original usa proxies de [PERFORMANCE_SIDE].
     * - Automático parte del tope elegido y solo baja cuando mide que no sostiene la reproducción.
     * El prerender usa el tope (nunca el escalón del modo Automático) y, en Calidad, tasa alta.
     */
    fun plan(settings: PreviewSettings, autoSide: Int?): PreviewPlan {
        val cap = settings.resolution.shortSidePx
        val proxy = when (settings.mode) {
            PreviewMode.QUALITY -> cap
            PreviewMode.PERFORMANCE -> cap ?: PERFORMANCE_SIDE
            PreviewMode.AUTO -> autoSide ?: cap
        }
        val prerenderSide = when (settings.mode) {
            PreviewMode.PERFORMANCE -> cap ?: PERFORMANCE_SIDE
            PreviewMode.QUALITY, PreviewMode.AUTO -> cap
        }
        return PreviewPlan(proxy, PrerenderSpec(prerenderSide, high = settings.mode == PreviewMode.QUALITY))
    }

    /** Siguiente lado por debajo de [current] (`null` es el original) sin pasar del tope [cap]; `null` si ya no hay más. */
    fun stepDown(current: Int?, cap: Int?): Int? =
        LADDER.filter { cap == null || it <= cap }.firstOrNull { current == null || it < current }

    /** La resolución del selector que corresponde a un lado corto, o `null` si no es una de las ofrecidas. */
    fun resolutionOf(side: Int?): PreviewResolution? =
        if (side == null) PreviewResolution.ORIGINAL else PreviewResolution.entries.firstOrNull { it.shortSidePx == side }

    /**
     * Tramos de línea de tiempo cuyos clips de video el motor de proxies convierte (o reutiliza de su
     * caché) para [side]: los de medios de video más grandes que el proxy, sin reversa ni texto.
     */
    fun proxyClipRanges(project: Project, side: Int): List<TimeRange> {
        val media = project.media.associateBy { it.id }
        return project.tracks
            .filter { it.kind == TrackKind.VIDEO }
            .flatMap { it.clips }
            .filter { clip ->
                val ref = media[clip.mediaId]
                clip.text == null && !clip.reversed && ref != null && ref.kind == MediaKind.VIDEO && minOf(ref.width, ref.height) > side
            }
            .filter { it.timelineEndUs > it.timelineStartUs }
            .map { TimeRange(it.timelineStartUs, it.timelineEndUs) }
    }
}

/**
 * Compone los tramos de la línea de tiempo. Prioridad cuando varios cubren el mismo instante:
 * preparado, procesando, rendimiento insuficiente. El tiempo sin dato queda sin tramo.
 */
internal object StatusComposer {

    fun compose(
        durationUs: Long,
        ready: List<TimeRange>,
        processing: List<TimeRange>,
        insufficient: List<TimeRange>,
    ): List<PreviewSegment> {
        if (durationUs <= 0) return emptyList()
        val points = sortedSetOf(0L, durationUs)
        for (range in ready + processing + insufficient) {
            points += range.startUs.coerceIn(0, durationUs)
            points += range.endUs.coerceIn(0, durationUs)
        }
        val result = ArrayList<PreviewSegment>()
        for ((start, end) in points.zipWithNext()) {
            val status = when {
                ready.any { start in it } -> PreviewSegmentStatus.READY
                processing.any { start in it } -> PreviewSegmentStatus.PROCESSING
                insufficient.any { start in it } -> PreviewSegmentStatus.INSUFFICIENT
                else -> null
            } ?: continue
            val last = result.lastOrNull()
            if (last != null && last.status == status && last.endUs == start) {
                result[result.lastIndex] = last.copy(endUs = end)
            } else {
                result += PreviewSegment(start, end, status)
            }
        }
        return result
    }
}

/**
 * Mide si la reproducción en vivo sostiene el tiempo real. Compara cuánto avanza la posición
 * publicada del reproductor contra el reloj: un tramo que avanza a menos de [slowRatio] del
 * tiempo real (incluidas las paradas por carga de datos) se marca insuficiente.
 *
 * No mide cuadros caídos: el reproductor no los expone (ver el informe de integración). Por eso
 * solo emite el veredicto negativo; no afirma que un tramo "sostiene" la frecuencia del proyecto.
 *
 * Se alimenta con muestras `(reloj, posición, reproduciendo, en vivo)`. Se ignoran los primeros
 * [warmupMs] tras empezar a reproducir (cargar y llenar buffers no es carga sostenida) y los saltos.
 */
internal class LoadMeter(
    private val bucketUs: Long = 1_000_000L,
    private val warmupMs: Long = 700,
    private val minWallMs: Long = 400,
    private val slowRatio: Double = 0.85,
    private val stepBuckets: Int = 3,
    private val stepCooldownMs: Long = 4_000,
) {
    private class Acc(var wallMs: Long = 0, var posMs: Long = 0)

    private val buckets = HashMap<Long, Acc>()
    private var prevWall = NONE
    private var prevPosUs = 0L
    private var warmupUntil = 0L
    private var lastBucket = NONE
    private var lastStepAt = NONE

    /** Sube cada vez que cambia el conjunto de tramos insuficientes. */
    var version: Int = 0
        private set

    private val Acc.insufficient: Boolean get() = wallMs >= minWallMs && posMs < slowRatio * wallMs

    fun onSample(wallMs: Long, positionUs: Long, playing: Boolean, live: Boolean) {
        if (!playing || !live) {
            prevWall = NONE
            return
        }
        if (prevWall == NONE) {
            prevWall = wallMs
            prevPosUs = positionUs
            warmupUntil = wallMs + warmupMs
            lastBucket = NONE
            return
        }
        val dWall = wallMs - prevWall
        val dPosMs = (positionUs - prevPosUs) / 1000
        val fromUs = prevPosUs
        prevWall = wallMs
        prevPosUs = positionUs
        if (dWall <= 0 || wallMs < warmupUntil) return
        // Un salto (atrás o muy por delante del reloj) no es carga: se descarta y se empieza otro tramo.
        if (dPosMs < 0 || dPosMs > dWall * 2 + 250) {
            lastBucket = NONE
            return
        }
        val bucket = fromUs / bucketUs
        if (bucket != lastBucket) {
            // Una pasada nueva por el tramo sustituye a la anterior.
            if (buckets.remove(bucket)?.insufficient == true) version++
            lastBucket = bucket
        }
        val acc = buckets.getOrPut(bucket) { Acc() }
        val before = acc.insufficient
        acc.wallMs += dWall
        acc.posMs += dPosMs
        if (acc.insufficient != before) version++
    }

    /** Tramos medidos como insuficientes, en tiempo del proyecto. */
    fun insufficient(): List<TimeRange> =
        buckets.filterValues { it.insufficient }.keys.sorted().map { TimeRange(it * bucketUs, (it + 1) * bucketUs) }

    /** Hay suficientes tramos insuficientes como para bajar la resolución, y ya pasó el enfriamiento. */
    fun shouldStepDown(nowMs: Long): Boolean =
        buckets.values.count { it.insufficient } >= stepBuckets && (lastStepAt == NONE || nowMs - lastStepAt >= stepCooldownMs)

    /** Se bajó la resolución: lo medido con la anterior ya no vale. */
    fun markStepped(nowMs: Long) {
        lastStepAt = nowMs
        reset()
    }

    /** Olvida todo lo medido (el proyecto o la configuración cambiaron). */
    fun reset() {
        if (buckets.isNotEmpty()) version++
        buckets.clear()
        prevWall = NONE
        lastBucket = NONE
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
    }
}
