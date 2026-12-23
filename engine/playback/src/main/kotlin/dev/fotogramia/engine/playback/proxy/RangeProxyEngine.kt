package dev.fotogramia.engine.playback.proxy

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Proxies de la vista previa por rangos usados (la versión ligera de "proxies para fluidez").
 *
 * [prepare] recibe el proyecto y devuelve una copia en memoria en la que los clips de video leen
 * archivos H.264 pequeños, solo de los tramos del original que el proyecto usa (con margen), en vez
 * del medio original completo. El documento del usuario y el export nunca pasan por aquí: el export
 * compila siempre el proyecto original con los medios originales.
 *
 * El contrato completo, las limitaciones y la integración prevista están en `engine/playback/RANGE_PROXY.md`.
 * Resumen:
 *  - Nunca falla por culpa de un proxy: cualquier medio o rango que no se pueda convertir (HDR, formato
 *    ilegible, falta de espacio, error del codificador, resultado que no pasa la comprobación) deja a sus
 *    clips leyendo el original. Solo la cancelación y los argumentos inválidos lanzan excepción.
 *  - La caché es una carpeta acotada en bytes, con poda del menos reciente, que ignora lo que un
 *    reproductor está leyendo; se invalida sola cuando cambia el archivo de origen.
 *  - La codificación es cancelable: al cancelar la corrutina se detiene el codificador y se borra el parcial.
 *
 * Es seguro llamar a [prepare] desde cualquier hilo. Las codificaciones de todo el proceso se
 * serializan (una a la vez) para no saturar los codificadores de hardware.
 */
class RangeProxyEngine internal constructor(
    private val reader: SourceReader,
    private val transcoder: ProxyTranscoder,
    private val cache: ProxyCache,
    private val fileUri: (File) -> String,
    private val sourceStamp: (MediaRef) -> String,
    private val log: (String, Throwable?) -> Unit,
    private val config: ProxyConfig = ProxyConfig(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    /**
     * [maxCacheBytes] acota la carpeta de proxies (en `cacheDir` de la aplicación, que el sistema
     * puede vaciar). Con el valor por defecto caben unos 20 minutos de proxy a 1080p. Con [cacheScope]
     * (uno por proyecto) los proxies van a una subcarpeta propia, que es lo único que [clear] vacía;
     * [maxCacheBytes] sigue acotando la suma de todas.
     */
    @OptIn(UnstableApi::class)
    constructor(context: Context, maxCacheBytes: Long = DEFAULT_MAX_CACHE_BYTES, cacheScope: String? = null) : this(
        reader = ExtractorSourceReader(context.applicationContext),
        transcoder = Media3ProxyTranscoder(context.applicationContext),
        cache = ProxyCache(
            dir = cacheFolder(context, cacheScope),
            maxBytes = maxCacheBytes,
            budgetRoot = cacheFolder(context, null),
        ),
        fileUri = AndroidProxyEnvironment::fileUri,
        sourceStamp = AndroidProxyEnvironment::stamp,
        log = { message, error -> Log.w(TAG, message, error) },
    )

    /** Archivos de la última preparación que terminó: el reproductor los está leyendo. */
    private var published: ProxyLease? = null

    /** Rangos que ya fallaron en este motor; no se reintentan en cada edición. Se vacía con [clear] e [invalidate]. */
    private val failed = HashSet<String>()

    @Volatile
    private var swept = false

    /**
     * Devuelve una copia de [project] con los clips de video apuntando a proxies de [shortSide]
     * píxeles de lado corto (480, 720 o 1080), o el mismo [project] si no hay nada que sustituir.
     *
     * Con [shortSide] fuera de los admitidos lanza [IllegalArgumentException]. [onProgress] recibe una
     * fracción de 0 a 1 que no decrece: 0 al empezar y 1 al terminar; puede llamarse desde cualquier
     * hilo. Si la corrutina se cancela, lanza [CancellationException]; lo ya codificado se conserva en
     * la caché y la siguiente llamada lo reutiliza.
     *
     * Los archivos del resultado quedan protegidos de la poda y de [clear] hasta la siguiente llamada
     * que termine o hasta [release].
     */
    suspend fun prepare(project: Project, shortSide: Int, onProgress: (Float) -> Unit): Project {
        val profile = ProxyProfile(shortSide)
        val progress = ProgressTracker(onProgress)
        progress.start()
        val lease = ProxyLease()
        try {
            val plans = withContext(io) {
                if (!swept) {
                    cache.sweepOrphans()
                    swept = true
                }
                project.media.filter(ProxyPlanner::isCandidate).mapNotNull { media -> planFor(project, media, profile) }
            }
            progress.setTotal(plans.sumOf { plan -> plan.units.sumOf { it.planned.durationUs } })
            val ready = ArrayList<ReadyProxy>()
            for (plan in plans) {
                for (unit in plan.units) {
                    currentCoroutineContext().ensureActive()
                    resolve(plan, unit, progress, lease)?.let { ready += it }
                }
            }
            val result = ProxyRewriter.apply(project, ready)
            progress.finish()
            val previous = synchronized(this) { published.also { published = lease } }
            previous?.release()
            // Ya publicado: la limpieza no puede deshacerlo ni abortarse a medias por una cancelación.
            withContext(NonCancellable + io) {
                runCatching {
                    plans.forEach { cache.removeStale(it.key) }
                    cache.prune()
                }.onFailure { log("No se pudo limpiar la caché de proxies (${it.javaClass.simpleName})", null) }
            }
            return result
        } catch (e: Throwable) {
            lease.release()
            throw e
        }
    }

    /** Suelta la protección de los archivos de la última preparación; a partir de aquí la poda y [clear] pueden borrarlos. */
    fun release() {
        val previous = synchronized(this) { published.also { published = null } }
        previous?.release()
    }

    /**
     * Vacía la caché de forma segura: borra solo archivos de proxy propios (y parciales huérfanos)
     * directamente dentro de la carpeta de la caché, y conserva lo que un reproductor está leyendo
     * y lo que una codificación en curso está escribiendo. Para borrar también lo que usa la última
     * preparación, llamar antes a [release] (con el reproductor ya sin ese proyecto). Devuelve los bytes liberados.
     */
    suspend fun clear(): Long = withContext(io) {
        synchronized(failed) { failed.clear() }
        cache.clear()
    }

    /** Borra los proxies de [media] que no estén en uso (por ejemplo, al reemplazar o relocalizar el archivo). Devuelve cuántos. */
    suspend fun invalidate(media: MediaRef): Int = withContext(io) {
        synchronized(failed) { failed.clear() }
        cache.invalidate(ProxyKey.uriKeyOf(media))
    }

    // --- planificación ---

    private class MediaPlan(
        val media: MediaRef,
        val key: ProxyKey,
        val profile: ProxyProfile,
        val target: ProxySize,
        val hasAudio: Boolean,
        val units: List<ProxyUnit>,
    )

    private fun planFor(project: Project, media: MediaRef, profile: ProxyProfile): MediaPlan? {
        val clips = ProxyPlanner.eligibleClips(project, media)
        if (clips.isEmpty()) return null
        val session = reader.open(media.uri)
        if (session == null) {
            log("Proxy omitido: no se pudo abrir el medio ${media.id}", null)
            return null
        }
        session.use { source ->
            if (!source.hasVideo || source.hdr) {
                if (source.hdr) log("Proxy omitido: el medio ${media.id} es HDR", null)
                return null
            }
            val target = ProxyGeometry.target(source.width, source.height, profile.shortSide) ?: return null
            val key = ProxyKey.of(media, sourceStamp(media), profile)
            cache.removeStale(key)
            val units = ProxyPlanner.plan(ProxyPlanner.usedRanges(clips), source, media.durationUs, config)
            if (units.isEmpty()) return null
            return MediaPlan(media, key, profile, target, source.hasAudio, units)
        }
    }

    // --- resolución de un rango: caché o codificación ---

    private suspend fun resolve(plan: MediaPlan, unit: ProxyUnit, progress: ProgressTracker, lease: ProxyLease): ReadyProxy? {
        val weight = unit.planned.durationUs
        val cached = withContext(io) { findCached(plan, unit, lease) }
        if (cached != null) {
            progress.completed(weight)
            return cached.toReady(plan)
        }
        val final = cache.fileOf(plan.key, unit.planned)
        if (synchronized(failed) { final.name in failed }) {
            progress.completed(weight)
            return null
        }
        val produced = transcodeLock.withLock {
            // Otra preparación pudo generarlo mientras esperaba el turno.
            withContext(io) { findCached(plan, unit, lease) } ?: transcode(plan, unit, final, progress, lease)
        }
        progress.completed(weight)
        return produced?.toReady(plan)
    }

    private class Found(val file: File, val range: ProxyRange, val info: Measured)

    private class Measured(val width: Int, val height: Int, val durationUs: Long)

    private fun Found.toReady(plan: MediaPlan) = ReadyProxy(plan.media.id, range, fileUri(file), info.width, info.height, info.durationUs)

    /**
     * El proxy válido más pequeño ya existente que contiene lo que usan los clips de [unit]. Lo fija en
     * [lease] antes de comprobarlo, para que una poda concurrente no lo borre entre medias.
     */
    private fun findCached(plan: MediaPlan, unit: ProxyUnit, lease: ProxyLease): Found? {
        val candidates = cache.entries()
            .filter { it.key == plan.key && unit.core in it.range }
            .sortedBy { it.range.durationUs }
        for (entry in candidates) {
            lease.add(entry.file)
            val measured = verify(plan, entry.file, entry.range, unit.core)
            if (measured != null) {
                cache.touch(entry.file)
                return Found(entry.file, entry.range, measured)
            }
            log("Proxy descartado por no pasar la comprobación (medio ${plan.media.id})", null)
            entry.file.delete()
        }
        return null
    }

    private suspend fun transcode(plan: MediaPlan, unit: ProxyUnit, final: File, progress: ProgressTracker, lease: ProxyLease): Found? {
        val media = plan.media
        val bitrate = plan.profile.bitrate(plan.target, media.frameRate)
        val estimated = estimateBytes(bitrate, unit.planned.durationUs)
        if (!withContext(io) { cache.hasRoomFor(estimated, config.diskReserveBytes) }) {
            log("Proxy omitido por falta de espacio en la caché (medio ${media.id})", null)
            markFailed(final)
            return null
        }
        val partial = cache.newPartial(final)
        try {
            val job = TranscodeJob(
                sourceUri = media.uri,
                range = unit.planned,
                toEndOfSource = unit.planned.endUs >= media.durationUs,
                width = plan.target.width,
                height = plan.target.height,
                bitrate = bitrate,
                gopSeconds = plan.profile.gopSeconds,
                output = partial,
            )
            val limitMs = config.timeoutBaseMs + config.timeoutPerSourceSecond * (unit.planned.durationUs / 1_000_000L)
            val weight = unit.planned.durationUs
            val finished = withTimeoutOrNull(limitMs) {
                transcoder.transcode(job) { fraction -> progress.within(weight, fraction) }
                true
            }
            if (finished == null) {
                log("Proxy omitido: la codificación del medio ${media.id} superó el tiempo máximo", null)
                markFailed(final)
                return null
            }
            lease.add(final)
            val committed = withContext(io) { cache.commit(partial, final) }
            if (!committed) {
                markFailed(final)
                return null
            }
            val measured = withContext(io) { verify(plan, final, unit.planned, unit.core) }
            if (measured == null) {
                log("Proxy descartado: el resultado del medio ${media.id} no coincide con lo esperado", null)
                final.delete()
                markFailed(final)
                return null
            }
            return Found(final, unit.planned, measured)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Solo el tipo del error: su mensaje puede traer rutas de medios del usuario y no deben ir a los logs.
            log("Proxy omitido: falló la codificación del medio ${media.id} (${e.javaClass.simpleName})", null)
            markFailed(final)
            return null
        } finally {
            cache.discard(partial)
        }
    }

    // --- comprobación del archivo de proxy ---

    /**
     * Abre [file] y comprueba que es lo que se pidió: tiene video con el tamaño esperado (un proxy
     * girado o de otra proporción no vale), conserva el audio si el original lo tenía y su duración
     * es la del rango. Devuelve las medidas, o `null` si algo no cuadra.
     */
    private fun verify(plan: MediaPlan, file: File, range: ProxyRange, core: ProxyRange): Measured? {
        if (!file.isFile || file.length() == 0L) return null
        val session = runCatching { reader.open(fileUri(file)) }.getOrNull() ?: return null
        session.use { out ->
            if (!out.hasVideo) return null
            if (!ProxyGeometry.matches(ProxySize(out.width, out.height), plan.target)) return null
            if (plan.hasAudio && !out.hasAudio) return null
            val tolerance = config.durationToleranceUs
            val needed = core.endUs - range.startUs
            if (out.durationUs < needed - tolerance || out.durationUs > range.durationUs + tolerance) return null
            return Measured(out.width, out.height, out.durationUs)
        }
    }

    private fun estimateBytes(bitrate: Int, durationUs: Long): Long =
        (bitrate / 8.0 * durationUs / 1_000_000.0 * ESTIMATE_MARGIN).toLong()

    private fun markFailed(file: File) {
        synchronized(failed) { failed += file.name }
    }

    /** Fracción de progreso global, monótona, repartida por duración de rango. */
    private class ProgressTracker(private val sink: (Float) -> Unit) {
        private var total = 0L
        private var done = 0L
        private var last = -1f

        @Synchronized
        fun start() = emit(0f, force = true)

        @Synchronized
        fun setTotal(totalUs: Long) {
            total = totalUs
        }

        @Synchronized
        fun completed(weightUs: Long) {
            done += weightUs
            emitCurrent(0.0)
        }

        @Synchronized
        fun within(weightUs: Long, fraction: Float) {
            emitCurrent(weightUs * fraction.coerceIn(0f, 1f).toDouble())
        }

        @Synchronized
        fun finish() = emit(1f, force = true)

        private fun emitCurrent(partialUs: Double) {
            if (total <= 0) return
            emit(((done + partialUs) / total).toFloat().coerceIn(0f, 0.999f), force = false)
        }

        private fun emit(value: Float, force: Boolean) {
            if (!force && value < last + MIN_STEP) return
            if (value < last) return
            last = value
            sink(value)
        }

        private companion object {
            const val MIN_STEP = 0.005f
        }
    }

    companion object {
        /** Lados cortos admitidos por [prepare]. */
        val SUPPORTED_SHORT_SIDES: List<Int> = ProxyProfile.SUPPORTED_SHORT_SIDES

        /** Límite por defecto de la carpeta de proxies: 1 GiB. */
        const val DEFAULT_MAX_CACHE_BYTES: Long = 1L shl 30

        /** Carpeta de proxies de [cacheScope]; la raíz común con `null`. */
        fun cacheFolder(context: Context, cacheScope: String?): File {
            val root = File(context.applicationContext.cacheDir, CACHE_FOLDER)
            if (cacheScope == null) return root
            require(SCOPE.matches(cacheScope)) { "Ámbito de caché no válido" }
            return File(root, cacheScope)
        }

        private val SCOPE = Regex("[0-9a-z-]+")

        private const val CACHE_FOLDER = "fotogramia-proxies"
        private const val TAG = "RangeProxy"
        private const val ESTIMATE_MARGIN = 1.3

        /** Una codificación a la vez en todo el proceso. */
        private val transcodeLock = Mutex()
    }
}
