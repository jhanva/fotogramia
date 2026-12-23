package dev.fotogramia.app.preview

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import dev.fotogramia.engine.export.ExportEngine
import dev.fotogramia.engine.export.ExportQuality
import dev.fotogramia.engine.export.Media3ExportEngine
import dev.fotogramia.engine.export.prerender.Mp4SegmentJoiner
import dev.fotogramia.engine.export.prerender.NothingToPrerenderException
import dev.fotogramia.engine.export.prerender.PrerenderCache
import dev.fotogramia.engine.export.prerender.PrerenderEngine
import dev.fotogramia.engine.export.prerender.PrerenderException
import dev.fotogramia.engine.export.prerender.PrerenderLimits
import dev.fotogramia.engine.export.prerender.PrerenderPreview
import dev.fotogramia.engine.export.prerender.PrerenderProfile
import dev.fotogramia.engine.export.prerender.PrerenderRange
import dev.fotogramia.engine.export.prerender.PrerenderTooLargeException
import dev.fotogramia.engine.export.prerender.SegmentState
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.playback.proxy.RangeProxyEngine
import dev.fotogramia.feature.editor.formatBytes
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Costura entre la sesión de vista previa y los motores concretos. Los motores son clases finales
 * con constructores o resultados que solo ellos pueden crear (`PrerenderPreview`, `RangeProxyEngine`
 * con dependencias internas), así que la sesión trabaja contra estas interfaces y los adaptadores
 * de abajo las llevan a `RangeProxyEngine` y `PrerenderEngine`. Las pruebas usan falsos.
 */

/** Preview derivado listo para reproducir; es un proyecto temporal que nunca se guarda ni se exporta. */
internal interface DerivedPreview : AutoCloseable {
    val project: Project

    /** Intervalo del proyecto original que cubre. */
    val coverage: TimeRange

    val durationUs: Long

    /** Posición del derivado que corresponde a [originalUs], o `null` si queda fuera de [coverage]. */
    fun toPreviewUs(originalUs: Long): Long?

    fun toOriginalUs(previewUs: Long): Long
}

/** Segmento del plan de prerender con su estado en la caché, en tiempo del original. */
internal data class SegmentView(val range: TimeRange, val ready: Boolean)

internal data class RenderProgress(val segmentsToRender: Int, val segmentsDone: Int, val percent: Int)

/** Fallo de prerender ya explicado en español para mostrarlo tal cual. */
internal class PrerenderUserFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Un perfil de prerender sobre la caché del proyecto. Las llamadas que no son `suspend` son bloqueantes: van a un hilo de fondo. */
internal interface PrerenderBackend {
    /** Segmentos del plan completo del proyecto y cuáles están listos. Marca como vigentes sus claves. */
    fun segments(project: Project): List<SegmentView>

    /** Preview derivado de [range] si todos sus segmentos ya están listos; `null` si no. Reserva los archivos hasta cerrarlo. */
    fun acquire(project: Project, range: TimeRange): DerivedPreview?

    /** Renderiza lo que falte de [range] (todo el proyecto con `null`). Lanza [PrerenderUserFailure] si no se pudo. */
    suspend fun render(project: Project, range: TimeRange?, onProgress: (RenderProgress) -> Unit): DerivedPreview
}

/** Caché de prerender del proyecto (compartida por todos los perfiles). Bloqueante. */
internal interface PrerenderStore {
    fun usageBytes(): Long

    fun clear()
}

internal interface ProxyBackend {
    /** Copia del proyecto con proxies del [shortSide] dado; el mismo objeto si no se sustituyó nada. */
    suspend fun prepare(project: Project, shortSide: Int): Project

    /** Suelta la protección de los archivos que lee el reproductor. */
    fun release()

    /** Borra los proxies que nadie lee. */
    suspend fun clear()
}

internal interface PreviewEnvironment {
    val prerenderStore: PrerenderStore

    fun prerenderBackend(spec: PrerenderSpec): PrerenderBackend

    fun proxyBackend(): ProxyBackend

    /** Bytes de la caché de proxies del proyecto; `null` si no se pudo medir. Bloqueante. */
    fun proxyCacheBytes(): Long?
}

/** Entorno real: carpetas de prerender y de proxies propias del proyecto y los dos motores sobre el dispositivo. */
@OptIn(UnstableApi::class)
internal class AndroidPreviewEnvironment(
    context: Context,
    projectId: String,
    private val salt: String,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : PreviewEnvironment {

    private val app = context.applicationContext
    private val folder = PrerenderFolders.folderOf(app, projectId)
    private val proxyScope = PrerenderFolders.nameOf(projectId)

    // La caché toca el disco al crearse: se crea la primera vez que un hilo de fondo la usa.
    private val cache: PrerenderCache by lazy { PrerenderCache(folder) }
    private val exporter: ExportEngine by lazy { Media3ExportEngine(app) }
    private val backends = HashMap<PrerenderSpec, PrerenderBackend>()

    override val prerenderStore: PrerenderStore = object : PrerenderStore {
        override fun usageBytes(): Long = cache.usage().first

        override fun clear() = cache.clear()
    }

    @Synchronized
    override fun prerenderBackend(spec: PrerenderSpec): PrerenderBackend = backends.getOrPut(spec) {
        val profile = PrerenderProfile(
            shortSide = spec.shortSide,
            quality = if (spec.high) ExportQuality.HIGH else ExportQuality.STANDARD,
            salt = salt,
        )
        EnginePrerenderBackend(lazy { PrerenderEngine(exporter, cache, profile, joiner = Mp4SegmentJoiner()) }, io)
    }

    override fun proxyBackend(): ProxyBackend = EngineProxyBackend(RangeProxyEngine(app, cacheScope = proxyScope))

    override fun proxyCacheBytes(): Long? = runCatching {
        RangeProxyEngine.cacheFolder(app, proxyScope).walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }.getOrNull()
}

internal class EnginePrerenderBackend(
    private val engine: Lazy<PrerenderEngine>,
    private val io: CoroutineDispatcher,
) : PrerenderBackend {

    override fun segments(project: Project): List<SegmentView> = try {
        engine.value.status(project).segments.map { SegmentView(it.range.toTimeRange(), it.state == SegmentState.READY) }
    } catch (e: NothingToPrerenderException) {
        emptyList()
    }

    override fun acquire(project: Project, range: TimeRange): DerivedPreview? = try {
        engine.value.preview(project, PrerenderRange(range.startUs, range.endUs))?.let(::EngineDerived)
    } catch (e: NothingToPrerenderException) {
        null
    }

    override suspend fun render(project: Project, range: TimeRange?, onProgress: (RenderProgress) -> Unit): DerivedPreview {
        var produced: EngineDerived? = null
        try {
            // La planificación (ventanas y claves) es trabajo de CPU: no va en el hilo principal. El exportador
            // de Media3 cambia al principal por su cuenta.
            withContext(io) {
                try {
                    val outcome = engine.value.prerender(project, range?.let { PrerenderRange(it.startUs, it.endUs) }) { p ->
                        onProgress(RenderProgress(p.segmentsToRender, p.segmentsDone, p.percent))
                    }
                    produced = EngineDerived(outcome.preview)
                } catch (e: PrerenderException) {
                    throw PrerenderUserFailure(describe(e), e)
                }
            }
        } catch (e: CancellationException) {
            // Una cancelación que llega justo al terminar descarta el resultado: se suelta su reserva de archivos.
            produced?.close()
            throw e
        }
        return checkNotNull(produced) { "El prerender terminó sin resultado" }
    }

    private fun describe(e: PrerenderException): String = when (e) {
        is NothingToPrerenderException -> "No hay nada que preparar en ese tramo."
        is PrerenderTooLargeException ->
            "No cabe en la caché de la vista previa o en el espacio libre (hacen falta unos ${formatBytes(e.estimatedBytes)}, el límite es ${formatBytes(e.limitBytes)})."
        else -> e.message ?: "Falló la codificación de un tramo."
    }
}

private class EngineDerived(private val preview: PrerenderPreview) : DerivedPreview {
    override val project: Project get() = preview.project
    override val coverage: TimeRange = preview.coverage.toTimeRange()
    override val durationUs: Long get() = preview.durationUs

    override fun toPreviewUs(originalUs: Long): Long? = preview.toPreviewUs(originalUs)

    override fun toOriginalUs(previewUs: Long): Long = preview.toOriginalUs(previewUs)

    override fun close() = preview.close()
}

private fun PrerenderRange.toTimeRange() = TimeRange(startUs, endUs)

private class EngineProxyBackend(private val engine: RangeProxyEngine) : ProxyBackend {
    override suspend fun prepare(project: Project, shortSide: Int): Project = engine.prepare(project, shortSide) { }

    override fun release() = engine.release()

    override suspend fun clear() {
        engine.clear()
    }
}

/**
 * Carpetas de prerender: una por proyecto dentro de `cacheDir/fotogramia-prerender`. Aislar la caché por
 * proyecto evita mezclar derivados entre proyectos y permite borrar la de uno sin tocar la de otro.
 */
internal object PrerenderFolders {
    private const val ROOT = "fotogramia-prerender"

    /** Tope de disco del prerender entre todos los proyectos. */
    private const val TOTAL_MAX_BYTES = 768L * 1024 * 1024

    /** Lo que pueden ocupar los proyectos cerrados: se deja sitio para que el abierto llegue a su límite. */
    const val CLOSED_MAX_BYTES = TOTAL_MAX_BYTES - PrerenderLimits.DEFAULT_MAX_BYTES

    fun rootOf(context: Context): File = File(context.cacheDir, ROOT)

    fun folderOf(context: Context, projectId: String): File = File(rootOf(context), nameOf(projectId))

    /** Nombre de carpeta estable y seguro derivado del identificador (que puede traer cualquier carácter). */
    fun nameOf(projectId: String): String =
        MessageDigest.getInstance("SHA-256").digest(projectId.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(32)

    /**
     * Si las carpetas de los proyectos cerrados bajo [root] pasan de [maxBytes] entre todas, borra solo
     * el exceso, empezando por los segmentos del proyecto usado hace más tiempo. Las de [isOpen] no se
     * tocan ni cuentan (su sesión tiene las reservas). Solo se borran archivos que `PrerenderCache`
     * reconoce como propios y las carpetas que queden vacías. Bloqueante.
     */
    fun trimClosed(root: File, isOpen: (String) -> Boolean, maxBytes: Long = CLOSED_MAX_BYTES) {
        val closed = root.listFiles().orEmpty()
            .filter { it.isDirectory && !isOpen(it.name) }
            .map { dir -> Triple(dir, lastUseOf(dir), dir.listFiles().orEmpty().filter { it.name.endsWith(".mp4") }.sumOf { it.length() }) }
            .sortedBy { it.second }
        var excess = closed.sumOf { it.third } - maxBytes
        for ((dir, _, bytes) in closed) {
            if (excess <= 0) break
            // Se pudo abrir mientras se recorrían las demás.
            if (isOpen(dir.name)) continue
            val remaining = try {
                if (bytes > excess) {
                    PrerenderCache(dir, PrerenderLimits(maxBytes = bytes - excess)).trim().remainingBytes
                } else {
                    PrerenderCache(dir).clear()
                    dir.delete()
                    if (dir.exists()) PrerenderCache(dir).usage().first else 0L
                }
            } catch (e: Exception) {
                continue
            }
            excess -= bytes - remaining
        }
    }

    private fun lastUseOf(dir: File): Long = dir.listFiles().orEmpty().maxOfOrNull { it.lastModified() } ?: 0L
}
