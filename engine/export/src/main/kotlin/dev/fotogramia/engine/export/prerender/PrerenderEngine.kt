package dev.fotogramia.engine.export.prerender

import dev.fotogramia.engine.export.ExportEngine
import dev.fotogramia.engine.export.ExportFailedException
import dev.fotogramia.engine.export.ExportFormat
import dev.fotogramia.engine.export.ExportSettings
import dev.fotogramia.engine.model.Project
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Resultado de [PrerenderEngine.prerender]: el preview listo y cuánto trabajo costó. */
class PrerenderOutcome(
    val preview: PrerenderPreview,
    /** Segmentos que hubo que renderizar. */
    val renderedSegments: Int,
    /** Segmentos que ya estaban en la caché y se reutilizaron. */
    val reusedSegments: Int,
    /** Cómo fue la unión en un solo archivo; `null` si no hacía falta (un segmento o sin unidor). */
    val join: JoinReport? = null,
)

/**
 * Resultado de unir los segmentos. Con [failure] no hay archivo único y el preview reproduce por
 * segmentos. [audioRendered] es `false` cuando el sonido continuo salió de la caché o no hay sonido.
 */
data class JoinReport(
    val failure: String? = null,
    val audioRendered: Boolean = false,
    val audioMs: Long = 0,
    val remuxMs: Long = 0,
) {
    val joined: Boolean get() = failure == null
}

/**
 * Prerenderizado selectivo y offline del preview (ADR-0002: preview y export salen del mismo
 * modelo). Para cada segmento del plan ([PrerenderPlanner]) exporta su ventana del documento
 * original con el mismo [ExportEngine] y la misma `CompositionCompiler` del export final, así que
 * efectos, velocidad, textos y mezcla de audio se aplican exactamente una vez y el resultado es un
 * MP4 plano que el reproductor solo decodifica. Los archivos van a una [PrerenderCache] con
 * claves de contenido: una edición invalida solo los segmentos cuya ventana cambió.
 *
 * Con un [SegmentJoiner] los segmentos de un preview se unen además en un solo archivo temporal de la
 * misma caché: el video se copia sin recodificar y el sonido se exporta de una vez para todo el tramo
 * cubierto (con su propia clave, que no cambia al editar rótulos). Si la unión no es posible, el
 * preview usa los segmentos.
 *
 * Uso típico desde la app:
 * 1. [status] (barato, sin renderizar) para mostrar qué intervalos están listos.
 * 2. [preview] para obtener el preview derivado si todo el rango pedido ya está listo.
 * 3. [prerender] para renderizar lo que falte, con progreso y cancelación.
 * 4. Mientras el preview derivado esté cargado en el reproductor, mantenerlo abierto; cerrarlo al
 *    descargarlo. Si algo falla o no está listo, reproducir el proyecto original (respaldo).
 *
 * Con Media3 el [ExportEngine] debe invocarse desde un contexto que admita su Looper principal
 * (`Media3ExportEngine` ya cambia al hilo principal por su cuenta). Un solo prerender corre a la
 * vez; una segunda llamada espera su turno. No toca el reproductor ni el documento.
 */
class PrerenderEngine(
    private val exporter: ExportEngine,
    val cache: PrerenderCache,
    private val profile: PrerenderProfile = PrerenderProfile(),
    private val targetSegmentUs: Long = PrerenderPlanner.DEFAULT_TARGET_SEGMENT_US,
    private val joiner: SegmentJoiner? = null,
    private val joinDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val renderLock = Mutex()

    /** Plan del proyecto para [range] (todo el proyecto si es `null`). Marca como vigentes sus claves. */
    fun plan(project: Project, range: PrerenderRange? = null): PrerenderPlan =
        PrerenderPlanner.plan(project, range, profile, targetSegmentUs).also { cache.markLive(it.liveKeys) }

    /** Qué segmentos están listos y qué intervalos del original forman. No renderiza ni altera el uso de la caché. */
    fun status(project: Project, range: PrerenderRange? = null): PrerenderStatus {
        val plan = plan(project, range)
        val segments = plan.segments.map { segment ->
            SegmentStatus(segment.index, segment.range, segment.key, if (cache.peek(segment.key) != null) SegmentState.READY else SegmentState.MISSING)
        }
        val intervals = mutableListOf<PrerenderRange>()
        for (status in segments.filter { it.state == SegmentState.READY }) {
            val last = intervals.lastOrNull()
            if (last != null && last.endUs == status.range.startUs) intervals[intervals.lastIndex] = PrerenderRange(last.startUs, status.range.endUs) else intervals += status.range
        }
        return PrerenderStatus(segments, intervals)
    }

    /**
     * Preview derivado de [range] si todos los segmentos que lo cubren ya están listos, o `null`
     * (la app reproduce el original). El resultado reserva sus archivos hasta cerrarlo.
     */
    fun preview(project: Project, range: PrerenderRange? = null): PrerenderPreview? {
        val plan = plan(project, range)
        return assemble(project, plan, unionOf(project, plan))
    }

    /**
     * Renderiza los segmentos de [range] que no estén en la caché y devuelve el preview derivado.
     * [onProgress] recibe el avance global ponderado por duración. Si la corrutina se cancela, el
     * segmento en curso se descarta (sin archivos parciales) y los terminados quedan en la caché.
     *
     * @throws NothingToPrerenderException si no hay nada que renderizar.
     * @throws PrerenderTooLargeException si lo que falta no cabe en la caché o en el disco libre.
     * @throws PrerenderFailedException si un segmento no se pudo codificar o salió con una duración
     *   incoherente con la planeada.
     */
    suspend fun prerender(
        project: Project,
        range: PrerenderRange? = null,
        onProgress: (PrerenderProgress) -> Unit = {},
    ): PrerenderOutcome = renderLock.withLock {
        val plan = plan(project, range)
        val union = unionOf(project, plan)
        val protectedKeys = reservedKeys(plan, union)
        // Se reserva desde el principio: ningún recorte puede borrar un segmento del plan mientras se renderiza el resto.
        val lease = cache.pin(protectedKeys)
        try {
            val missing = plan.selected.filter { cache.peek(it.key) == null }
            checkCapacity(plan, missing)
            val totalUs = missing.sumOf { it.range.durationUs }.coerceAtLeast(1)
            var doneUs = 0L
            onProgress(PrerenderProgress(missing.size, 0, 0))
            for ((position, segment) in missing.withIndex()) {
                renderSegment(project, segment) { segmentPercent ->
                    val soFar = doneUs + segment.range.durationUs * segmentPercent / 100
                    onProgress(PrerenderProgress(missing.size, position, (soFar * 100 / totalUs).toInt().coerceIn(0, 99)))
                }
                doneUs += segment.range.durationUs
                cache.trim(protectedKeys)
                val percent = (doneUs * 100 / totalUs).toInt().coerceIn(0, if (union == null) 100 else 99)
                onProgress(PrerenderProgress(missing.size, position + 1, percent))
            }
            val report = union?.let { join(plan, it) }
            if (union != null) {
                cache.trim(protectedKeys)
                onProgress(PrerenderProgress(missing.size, missing.size, 100))
            }
            val preview = assemble(project, plan, union, lease)
                ?: throw PrerenderFailedException(plan.selected.first().index, "Un segmento prerenderizado dejó de estar disponible")
            PrerenderOutcome(preview, renderedSegments = missing.size, reusedSegments = plan.selected.size - missing.size, join = report)
        } catch (e: Throwable) {
            lease.close()
            throw e
        }
    }

    /** Claves de la unión de un plan: el archivo único y, si hay sonido, el audio continuo. */
    private class Union(val key: PrerenderKey, val audioKey: PrerenderKey?, val window: Project)

    /** `null` si no hay unidor o el plan es un solo segmento, que ya es un archivo continuo. */
    private fun unionOf(project: Project, plan: PrerenderPlan): Union? {
        if (joiner == null || plan.selected.size < 2) return null
        val window = RangeWindow.of(project, plan.coverage.startUs, plan.coverage.endUs)
        val audioKey = if (window.hasAudibleAudio) PrerenderKeys.audioOf(window, profile) else null
        return Union(PrerenderKeys.joinOf(plan.selected, audioKey), audioKey, window)
    }

    private fun reservedKeys(plan: PrerenderPlan, union: Union?): Set<PrerenderKey> = buildSet {
        plan.selected.forEach { add(it.key) }
        union?.let { add(it.key) }
        union?.audioKey?.let { add(it) }
    }

    /** Arma el preview derivado con los segmentos de [plan] si todos están listos; con el archivo único si existe. */
    private fun assemble(project: Project, plan: PrerenderPlan, union: Union?, existingLease: PrerenderLease? = null): PrerenderPreview? {
        val ready = plan.selected.map { segment -> segment to (cache.lookup(segment.key) ?: return null) }
        // Con una reserva ya tomada (prerender) se reutiliza; si no, se toma ahora y se cierra si algo falla.
        val lease = existingLease ?: cache.pin(reservedKeys(plan, union))
        return try {
            val joined = union?.let { cache.lookup(it.key) }
            if (joined != null) {
                PrerenderPreview.buildJoined(project, plan.selected.first().index, plan.coverage, joined, lease)
            } else {
                PrerenderPreview.build(project, ready, lease)
            }
        } catch (e: Throwable) {
            if (existingLease == null) lease.close()
            throw e
        }
    }

    /**
     * Crea el archivo único de [union] si falta. Ningún fallo se propaga (salvo la cancelación): los
     * segmentos siguen en la caché y son el respaldo.
     */
    private suspend fun join(plan: PrerenderPlan, union: Union): JoinReport {
        val unite = joiner ?: return JoinReport(failure = "Sin unidor")
        if (cache.peek(union.key) != null) return JoinReport()
        val ready = plan.selected.map { it to (cache.peek(it.key) ?: return JoinReport(failure = "Falta un segmento")) }
        val segmentBytes = ready.sumOf { it.second.sizeBytes }
        val audioBytes = if (union.audioKey == null) 0L else AUDIO_BITS_PER_SECOND * plan.coverage.durationUs / 8_000_000L
        // Segmentos, sonido y archivo único tienen que caber a la vez.
        val total = 2 * (segmentBytes + audioBytes)
        if (total > cache.limits.maxBytes || ready.size + 2 > cache.limits.maxEntries) {
            return JoinReport(failure = "El archivo único no cabe en la caché")
        }
        val free = cache.stagingFile(union.key).parentFile?.usableSpace ?: Long.MAX_VALUE
        if (free < ((segmentBytes + audioBytes) * DISK_MARGIN).toLong()) return JoinReport(failure = "No hay espacio libre para el archivo único")

        var audioRendered = false
        var audioMs = 0L
        return try {
            var audio: CachedRender? = null
            if (union.audioKey != null) {
                audio = cache.lookup(union.audioKey)
                if (audio == null) {
                    val start = System.nanoTime()
                    audio = renderAudio(union.window, union.audioKey)
                    audioMs = (System.nanoTime() - start) / 1_000_000
                    audioRendered = true
                }
            }
            val start = System.nanoTime()
            remux(unite, plan, union, ready, audio?.file)
            JoinReport(audioRendered = audioRendered, audioMs = audioMs, remuxMs = (System.nanoTime() - start) / 1_000_000)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JoinReport(failure = e.message ?: e.javaClass.simpleName, audioRendered = audioRendered, audioMs = audioMs)
        }
    }

    private suspend fun renderAudio(window: Project, key: PrerenderKey): CachedRender {
        val staging = cache.stagingFile(key)
        try {
            exporter.export(window, staging, ExportSettings(audioOnly = true))
            return cache.commit(key, staging, RenderInfo(window.durationUs, hasAudio = true, width = 1, height = 1))
        } finally {
            withContext(NonCancellable) { deleteQuietly(staging) }
        }
    }

    private suspend fun remux(
        unite: SegmentJoiner,
        plan: PrerenderPlan,
        union: Union,
        ready: List<Pair<PrerenderSegment, CachedRender>>,
        audio: File?,
    ) {
        val staging = cache.stagingFile(union.key)
        try {
            val durationUs = withContext(joinDispatcher) {
                val parts = ready.map { (segment, cached) -> JoinPart(cached.file, segment.range.durationUs) }
                unite.join(parts, audio, staging) { coroutineContext.ensureActive() }
            }
            val planned = plan.coverage.durationUs
            check(kotlin.math.abs(durationUs - planned) <= maxOf(MIN_TOLERANCE_US, planned / 20)) { "La unión salió con otra duración" }
            val first = ready.first().second.info
            cache.commit(union.key, staging, RenderInfo(durationUs, audio != null, first.width, first.height))
        } finally {
            withContext(NonCancellable) { deleteQuietly(staging) }
        }
    }

    /** Falla antes de codificar si lo que falta no cabe en la caché ni en el disco. */
    private fun checkCapacity(plan: PrerenderPlan, missing: List<PrerenderSegment>) {
        if (missing.isEmpty()) return
        val estimate = missing.sumOf { estimatedBytes(it) }
        val reusable = plan.selected.filter { it !in missing }.sumOf { cache.peek(it.key)?.sizeBytes ?: 0L }
        val limit = cache.limits.maxBytes
        // Lo que debe caber a la vez: lo ya listo del plan más lo nuevo. Lo demás de la caché se puede recortar.
        if (reusable + estimate > limit) throw PrerenderTooLargeException(reusable + estimate, limit)
        val free = cache.stagingFile(missing.first().key).parentFile?.usableSpace ?: Long.MAX_VALUE
        val needed = (estimate * DISK_MARGIN).toLong()
        if (free < needed) throw PrerenderTooLargeException(needed, free)
    }

    /** Peso aproximado del archivo de un segmento: tasa pedida al codificador más el audio, por su duración. */
    internal fun estimatedBytes(segment: PrerenderSegment): Long {
        val canvas = segment.window.canvas
        val (width, height) = profile.outputSize(canvas)
        val fps = canvas.frameRateNum.toDouble() / canvas.frameRateDen
        val videoBps = ExportFormat.requestedBitrate(width, height, fps, profile.exportSettings(canvas)).toLong()
        val bps = videoBps + AUDIO_BITS_PER_SECOND
        return bps * segment.range.durationUs / 8_000_000L
    }

    private suspend fun renderSegment(project: Project, segment: PrerenderSegment, onPercent: (Int) -> Unit) {
        val staging = cache.stagingFile(segment.key)
        try {
            val outcome = try {
                exporter.export(segment.window, staging, profile.exportSettings(segment.window.canvas)) { onPercent(it.coerceIn(0, 100)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ExportFailedException) {
                throw PrerenderFailedException(segment.index, "No se pudo prerenderizar el segmento ${segment.index}: ${e.message}", e)
            } catch (e: Exception) {
                throw PrerenderFailedException(segment.index, "Error inesperado al prerenderizar el segmento ${segment.index}", e)
            }
            val plannedUs = segment.range.durationUs
            val measuredUs = outcome.approximateDurationUs.takeIf { it > 0 } ?: plannedUs
            val toleranceUs = maxOf(MIN_TOLERANCE_US, plannedUs / 20)
            if (kotlin.math.abs(measuredUs - plannedUs) > toleranceUs) {
                throw PrerenderFailedException(
                    segment.index,
                    "El segmento ${segment.index} salió de ${measuredUs / 1000} ms y se esperaban ${plannedUs / 1000} ms",
                )
            }
            val info = RenderInfo(
                durationUs = measuredUs,
                hasAudio = segment.window.hasAudibleAudio,
                width = outcome.width,
                height = outcome.height,
            )
            try {
                cache.commit(segment.key, staging, info)
            } catch (e: IllegalStateException) {
                throw PrerenderFailedException(segment.index, "No se pudo guardar el segmento ${segment.index}: ${e.message}", e)
            }
        } finally {
            // Tras un fallo o una cancelación no queda archivo de preparación; tras publicar ya no existe.
            withContext(NonCancellable) { deleteQuietly(staging) }
        }
    }

    private fun deleteQuietly(file: File) {
        if (file.exists()) file.delete()
    }

    private companion object {
        const val AUDIO_BITS_PER_SECOND = 192_000L
        const val DISK_MARGIN = 2.0
        const val MIN_TOLERANCE_US = 250_000L
    }
}
