package dev.fotogramia.engine.export.prerender

import java.io.File

/** Datos de un segmento renderizado que la caché guarda junto al archivo. */
data class RenderInfo(
    val durationUs: Long,
    val hasAudio: Boolean,
    val width: Int,
    val height: Int,
)

/** Segmento de la caché: archivo MP4 más lo que se midió al renderizarlo. */
data class CachedRender(
    val key: PrerenderKey,
    val file: File,
    val info: RenderInfo,
    val sizeBytes: Long,
    val lastAccessMs: Long,
)

/** Resultado de recortar la caché a sus límites. */
data class TrimReport(val evicted: List<PrerenderKey>, val remainingBytes: Long, val remainingEntries: Int, val overLimit: Boolean)

/**
 * Reserva de segmentos mientras un preview los usa: mientras exista, la caché no los borra ni por
 * límite ni por invalidación (la invalidación queda pendiente hasta cerrarla). Se cierra una vez.
 */
class PrerenderLease internal constructor(private val onClose: () -> Unit) : AutoCloseable {
    private var closed = false

    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        onClose()
    }
}

/**
 * Caché en disco de segmentos prerenderizados, con tamaño limitado. Vive en un directorio propio
 * [root] (por ejemplo, `cacheDir/prerender`) que solo debe usar una instancia a la vez.
 *
 * Garantías:
 * - Un segmento solo es visible si su archivo y su metadato existen y el tamaño coincide: el MP4 se
 *   escribe en un archivo de preparación y se publica con un renombrado, así que una caída a mitad
 *   de un render no deja entradas corruptas, solo archivos de preparación que [sweep] borra.
 * - Solo se borran archivos de la caché cuyo nombre es `<clave>.mp4`, `<clave>.meta` o
 *   `<clave>.part.mp4` dentro de [root]. Nunca se toca un medio original ni nada fuera del directorio.
 * - El recorte por [limits] elimina primero lo que ya no está vigente ([markLive]) y, dentro de cada
 *   grupo, lo menos usado; no toca lo reservado con [pin] ni lo protegido por quien llama.
 * - Un borrado que falla (archivo abierto en Windows) queda pendiente y se reintenta en el
 *   siguiente [trim] o [sweep]; mientras tanto la entrada no se ofrece a nadie.
 *
 * Es seguro para varios hilos.
 */
class PrerenderCache(
    private val root: File,
    val limits: PrerenderLimits = PrerenderLimits(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val pins = HashMap<PrerenderKey, Int>()
    private val doomed = HashSet<PrerenderKey>()
    private var live: Set<PrerenderKey> = emptySet()

    init {
        root.mkdirs()
        require(root.isDirectory) { "No se pudo crear la caché de prerender" }
        sweep()
    }

    /** Archivo de preparación para renderizar [key]; se publica con [commit]. */
    fun stagingFile(key: PrerenderKey): File = File(root, "${key.value}$PART_SUFFIX")

    /** Segmento listo para [key], marcándolo como usado ahora, o `null`. Descarta entradas corruptas. */
    fun lookup(key: PrerenderKey): CachedRender? = synchronized(lock) { read(key, touch = true) }

    /** Como [lookup] pero sin tocar el orden de uso: para consultar el estado sin alterar la caché. */
    fun peek(key: PrerenderKey): CachedRender? = synchronized(lock) { read(key, touch = false) }

    /**
     * Publica [staged] (un MP4 terminado dentro de la caché) como el segmento de [key]. Reemplaza lo
     * que hubiera. Lanza [IllegalStateException] si el archivo no existe o está vacío.
     */
    fun commit(key: PrerenderKey, staged: File, info: RenderInfo): CachedRender = synchronized(lock) {
        check(staged.isFile && staged.length() > 0) { "El archivo renderizado no existe o está vacío" }
        check(sameDirectory(staged)) { "El archivo de preparación no está en la caché" }
        val target = mp4(key)
        val meta = meta(key)
        if (target.exists() && !target.delete()) error("No se pudo reemplazar el segmento ${key.short}")
        val size = staged.length()
        meta.writeText(encodeMeta(key, info, size), Charsets.UTF_8)
        if (!staged.renameTo(target)) {
            meta.delete()
            error("No se pudo publicar el segmento ${key.short}")
        }
        doomed.remove(key)
        val now = clock()
        meta.setLastModified(now)
        CachedRender(key, target, info, size, now)
    }

    /** Reserva [keys] hasta cerrar el [PrerenderLease] devuelto. */
    fun pin(keys: Collection<PrerenderKey>): PrerenderLease {
        val reserved = keys.toList()
        synchronized(lock) { reserved.forEach { pins[it] = (pins[it] ?: 0) + 1 } }
        return PrerenderLease {
            synchronized(lock) {
                reserved.forEach { key ->
                    val left = (pins[key] ?: 1) - 1
                    if (left <= 0) pins.remove(key) else pins[key] = left
                }
                purgeDoomed()
            }
        }
    }

    /** Claves que el proyecto actual necesita; lo demás se considera obsoleto y sale primero al recortar. */
    fun markLive(keys: Set<PrerenderKey>) = synchronized(lock) { live = keys.toSet() }

    /**
     * Invalida [keys]: dejan de ofrecerse y se borran en cuanto nadie las tenga reservadas. Sirve
     * para forzar un nuevo render; la invalidación por edición no la necesita, porque una edición
     * cambia la clave.
     */
    fun invalidate(keys: Collection<PrerenderKey>) = synchronized(lock) {
        doomed += keys
        purgeDoomed()
    }

    /** Invalida todo salvo [keep]. */
    fun retainOnly(keep: Set<PrerenderKey>) = synchronized(lock) {
        doomed += entries().map { it.key }.filter { it !in keep }
        purgeDoomed()
    }

    /** Borra toda la caché salvo lo reservado, que queda pendiente. */
    fun clear() = retainOnly(emptySet())

    /**
     * Recorta a [limits] sin tocar lo reservado ni lo de [protectedKeys]. Si solo queda lo protegido
     * y aún se excede, [TrimReport.overLimit] lo indica en vez de borrar lo que se está usando.
     */
    fun trim(protectedKeys: Set<PrerenderKey> = emptySet()): TrimReport = synchronized(lock) {
        purgeDoomed()
        val evicted = mutableListOf<PrerenderKey>()
        val all = entries().toMutableList()
        var bytes = all.sumOf { it.sizeBytes }
        val candidates = all
            .filter { it.key !in protectedKeys && it.key !in pins }
            .sortedWith(compareBy<CachedRender>({ it.key in live }, { it.lastAccessMs }))
        for (entry in candidates) {
            if (bytes <= limits.maxBytes && all.size <= limits.maxEntries) break
            if (delete(entry.key)) {
                evicted += entry.key
                all.remove(entry)
                bytes -= entry.sizeBytes
            }
        }
        TrimReport(evicted, bytes, all.size, overLimit = bytes > limits.maxBytes || all.size > limits.maxEntries)
    }

    /** Bytes y número de segmentos publicados. */
    fun usage(): Pair<Long, Int> = synchronized(lock) { entries().let { list -> list.sumOf { it.sizeBytes } to list.size } }

    /**
     * Borra archivos de preparación abandonados, entradas incompletas y borrados pendientes. Se
     * llama al crear la caché; no debe llamarse mientras otra instancia renderiza en el mismo directorio.
     */
    fun sweep() = synchronized(lock) {
        for (file in root.listFiles().orEmpty()) {
            val name = file.name
            val owned = OWNED.matches(name)
            if (!owned) continue
            if (name.endsWith(PART_SUFFIX)) {
                file.delete()
                continue
            }
            val key = PrerenderKey(name.substringBefore('.'))
            if (name.endsWith(MP4_SUFFIX) && read(key, touch = false) == null) file.delete()
            if (name.endsWith(META_SUFFIX) && !mp4(key).isFile) file.delete()
        }
        purgeDoomed()
    }

    private fun entries(): List<CachedRender> =
        root.listFiles().orEmpty()
            .filter { it.name.endsWith(MP4_SUFFIX) && !it.name.endsWith(PART_SUFFIX) && OWNED.matches(it.name) }
            .mapNotNull { read(PrerenderKey(it.name.removeSuffix(MP4_SUFFIX)), touch = false) }

    private fun read(key: PrerenderKey, touch: Boolean): CachedRender? {
        if (key in doomed) return null
        val file = mp4(key)
        val meta = meta(key)
        if (!file.isFile || !meta.isFile) return null
        val parsed = decodeMeta(key, meta) ?: run {
            delete(key)
            return null
        }
        val (info, expectedSize) = parsed
        if (file.length() != expectedSize) {
            delete(key)
            return null
        }
        if (touch) meta.setLastModified(clock())
        return CachedRender(key, file, info, expectedSize, meta.lastModified())
    }

    private fun purgeDoomed() {
        for (key in doomed.toList()) {
            if (key in pins) continue
            if (delete(key)) doomed.remove(key)
        }
    }

    /** Borra los dos archivos de [key]; `false` si alguno no se pudo borrar. */
    private fun delete(key: PrerenderKey): Boolean {
        val files = listOf(mp4(key), meta(key))
        files.forEach { if (it.exists() && sameDirectory(it)) it.delete() }
        return files.none { it.exists() }
    }

    private fun mp4(key: PrerenderKey) = File(root, "${key.value}$MP4_SUFFIX")

    private fun meta(key: PrerenderKey) = File(root, "${key.value}$META_SUFFIX")

    private fun sameDirectory(file: File): Boolean = file.canonicalFile.parentFile == root.canonicalFile

    private fun encodeMeta(key: PrerenderKey, info: RenderInfo, size: Long): String =
        listOf(
            "format=$META_FORMAT",
            "key=${key.value}",
            "durationUs=${info.durationUs}",
            "hasAudio=${info.hasAudio}",
            "width=${info.width}",
            "height=${info.height}",
            "sizeBytes=$size",
        ).joinToString("\n")

    private fun decodeMeta(key: PrerenderKey, meta: File): Pair<RenderInfo, Long>? = try {
        val values = meta.readLines(Charsets.UTF_8).mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        if (values["format"] != META_FORMAT.toString() || values["key"] != key.value) {
            null
        } else {
            val info = RenderInfo(
                durationUs = values.getValue("durationUs").toLong(),
                hasAudio = values.getValue("hasAudio").toBooleanStrict(),
                width = values.getValue("width").toInt(),
                height = values.getValue("height").toInt(),
            )
            if (info.durationUs <= 0 || info.width <= 0 || info.height <= 0) null else info to values.getValue("sizeBytes").toLong()
        }
    } catch (e: Exception) {
        // NumberFormatException, NoSuchElementException o IllegalArgumentException: metadato dañado.
        null
    }

    private companion object {
        const val MP4_SUFFIX = ".mp4"
        const val META_SUFFIX = ".meta"
        const val PART_SUFFIX = ".part.mp4"
        const val META_FORMAT = 1
        val OWNED = Regex("^[0-9a-f]{64}(\\.mp4|\\.meta|\\.part\\.mp4)$")
    }
}
