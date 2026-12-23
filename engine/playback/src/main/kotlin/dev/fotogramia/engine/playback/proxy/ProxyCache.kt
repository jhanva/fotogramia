package dev.fotogramia.engine.playback.proxy

import dev.fotogramia.engine.model.MediaRef
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/**
 * Identidad de un origen y un perfil dentro de la caché. [uriKey] depende solo de la URI del medio
 * (sirve para invalidar todo lo de un medio); [contentKey] cambia cuando cambia el contenido del
 * archivo (huella, duración, tamaño o marca del archivo), así un medio editado no reutiliza proxies viejos.
 */
internal data class ProxyKey(val uriKey: String, val contentKey: String, val profileId: String) {
    companion object {
        /** Se sube al cambiar cualquier parámetro de codificación que no esté ya en el nombre. */
        const val VERSION = 1

        fun of(media: MediaRef, stamp: String, profile: ProxyProfile): ProxyKey = ProxyKey(
            uriKey = uriKeyOf(media),
            contentKey = hash("v$VERSION|${media.fingerprint}|${media.durationUs}|${media.width}x${media.height}|$stamp"),
            profileId = profile.id,
        )

        fun uriKeyOf(media: MediaRef): String = hash("uri|${media.uri}")

        private fun hash(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).take(8).joinToString("") { "%02x".format(it) }
    }
}

/** Archivo de proxy ya generado, con el rango del original que contiene. */
internal data class CacheEntry(val file: File, val key: ProxyKey, val range: ProxyRange) {
    val sizeBytes: Long get() = file.length()
}

/**
 * Archivos en uso que ni la poda ni [ProxyCache.clear] pueden borrar. Es de todo el proceso: dos
 * motores que comparten carpeta se respetan entre sí. Cada alta suma uno y cada baja resta uno.
 */
internal object ProxyPins {
    private val counts = HashMap<String, Int>()

    @Synchronized
    fun pin(file: File) {
        val path = file.absolutePath
        counts[path] = (counts[path] ?: 0) + 1
    }

    @Synchronized
    fun unpin(file: File) {
        val path = file.absolutePath
        val left = (counts[path] ?: return) - 1
        if (left > 0) counts[path] = left else counts.remove(path)
    }

    @Synchronized
    fun isPinned(file: File): Boolean = counts.containsKey(file.absolutePath)
}

/** Conjunto de archivos fijados por una preparación; [release] los suelta una sola vez. */
internal class ProxyLease {
    private val files = ArrayList<File>()
    private var released = false

    @Synchronized
    fun add(file: File) {
        check(!released) { "La retención ya se soltó" }
        files += file
        ProxyPins.pin(file)
    }

    @Synchronized
    fun release() {
        if (released) return
        released = true
        files.forEach(ProxyPins::unpin)
        files.clear()
    }
}

/**
 * Carpeta de proxies: un archivo `px_<origen>_<contenido>_<perfil>_<inicio>_<fin>.mp4` por rango.
 * Todo el nombre es la clave, no hay índice aparte que pueda desincronizarse. Solo toca archivos con
 * ese patrón (y sus parciales `.parcial`) directamente dentro de [dir]; nada más.
 *
 * [budgetRoot] es la raíz que comparten las carpetas de varios proyectos: [maxBytes] acota la suma de
 * ella y de sus subcarpetas directas, y solo la poda por espacio ([prune]) puede borrar fuera de [dir].
 * El resto ([clear], [invalidate], [removeStale], [totalBytes]) se limita a [dir].
 *
 * El límite [maxBytes] es blando: no se borra lo que está fijado ([ProxyPins]) porque lo está leyendo
 * un reproductor, así que la carpeta puede pasarlo mientras haya archivos en uso.
 */
internal class ProxyCache(val dir: File, val maxBytes: Long, private val budgetRoot: File = dir) {

    init {
        require(maxBytes > 0) { "El tamaño máximo de la caché debe ser positivo" }
    }

    fun fileOf(key: ProxyKey, range: ProxyRange): File =
        File(dir, "px_${key.uriKey}_${key.contentKey}_${key.profileId}_${range.startUs}_${range.endUs}.mp4")

    /** Entradas válidas por nombre (no comprueba el contenido; eso lo hace el motor con el reproductor de medios). */
    fun entries(): List<CacheEntry> = dir.listFiles()?.mapNotNull(::parse).orEmpty()

    fun parse(file: File): CacheEntry? {
        val match = NAME.matchEntire(file.name) ?: return null
        val (uriKey, contentKey, profileId, start, end) = match.destructured
        val startUs = start.toLongOrNull() ?: return null
        val endUs = end.toLongOrNull() ?: return null
        if (startUs < 0 || endUs <= startUs) return null
        return CacheEntry(file, ProxyKey(uriKey, contentKey, profileId), ProxyRange(startUs, endUs))
    }

    /**
     * Archivo parcial para escribir [final]. Queda fijado hasta [commit] o [discard]: es único, así que
     * dos codificaciones del mismo rango no se pisan, y ninguna limpieza lo borra mientras se escribe.
     */
    fun newPartial(final: File): File {
        dir.mkdirs()
        val partial = File(dir, "${final.name}.${partialCounter.incrementAndGet()}.parcial")
        // El contador reinicia con el proceso: un resto de una ejecución anterior puede llamarse igual.
        partial.delete()
        ProxyPins.pin(partial)
        return partial
    }

    /** Publica [partial] como [final] y lo suelta. `false` si no se pudo renombrar. */
    fun commit(partial: File, final: File): Boolean {
        try {
            if (final.exists() && !final.delete()) return false
            return partial.renameTo(final).also { if (it) final.setLastModified(System.currentTimeMillis()) }
        } finally {
            ProxyPins.unpin(partial)
            partial.delete()
        }
    }

    /** Descarta [partial] (también si ya se publicó o no existe). */
    fun discard(partial: File) {
        partial.delete()
        ProxyPins.unpin(partial)
    }

    /** Marca [file] como usado ahora: la poda borra primero lo menos reciente. */
    fun touch(file: File) {
        file.setLastModified(System.currentTimeMillis())
    }

    fun totalBytes(): Long = entries().sumOf { it.sizeBytes }

    private fun budgetFolders(): List<File> =
        (listOf(budgetRoot, dir) + budgetRoot.listFiles().orEmpty().filter { it.isDirectory }).distinctBy { it.absolutePath }

    /**
     * Borra lo menos reciente que no esté en uso, de cualquier proyecto, hasta que quepan
     * [reserveBytes] más dentro de [maxBytes]. Devuelve lo que queda ocupado entre todos.
     */
    fun prune(reserveBytes: Long = 0): Long {
        val entries = budgetFolders().flatMap { it.listFiles()?.mapNotNull(::parse).orEmpty() }.sortedBy { it.file.lastModified() }
        var total = entries.sumOf { it.sizeBytes }
        val limit = (maxBytes - reserveBytes).coerceAtLeast(0)
        for (entry in entries) {
            if (total <= limit) break
            if (ProxyPins.isPinned(entry.file)) continue
            val size = entry.sizeBytes
            if (entry.file.delete()) total -= size
        }
        return total
    }

    /** Hay sitio para escribir [bytes] más: caben en el límite (tras podar) y queda reserva en el disco. */
    fun hasRoomFor(bytes: Long, diskReserveBytes: Long): Boolean {
        dir.mkdirs()
        if (bytes > maxBytes) return false
        if (prune(reserveBytes = bytes) + bytes > maxBytes) return false
        return dir.usableSpace - bytes >= diskReserveBytes
    }

    /** Borra los proxies del mismo origen cuyo contenido ya no coincide con [key]. Devuelve cuántos. */
    fun removeStale(key: ProxyKey): Int =
        deleteMatching { it.key.uriKey == key.uriKey && it.key.contentKey != key.contentKey }

    /** Borra todos los proxies del origen [uriKey] que no estén en uso. Devuelve cuántos. */
    fun invalidate(uriKey: String): Int = deleteMatching { it.key.uriKey == uriKey }

    /**
     * Borra todo lo que no esté en uso, parciales huérfanos incluidos. Devuelve los bytes liberados. Lo
     * que lee un reproductor ahora, o una codificación en curso, se conserva.
     */
    fun clear(): Long {
        var freed = 0L
        for (file in dir.listFiles().orEmpty()) {
            val deletable = parse(file) != null || PARTIAL.matches(file.name)
            if (!deletable || !file.isFile || ProxyPins.isPinned(file)) continue
            val size = file.length()
            if (file.delete()) freed += size
        }
        return freed
    }

    /** Borra los parciales que ninguna codificación de este proceso está escribiendo (restos de un cierre brusco). */
    fun sweepOrphans() {
        for (file in budgetFolders().flatMap { it.listFiles().orEmpty().asList() }) {
            if (PARTIAL.matches(file.name) && file.isFile && !ProxyPins.isPinned(file)) file.delete()
        }
    }

    private fun deleteMatching(predicate: (CacheEntry) -> Boolean): Int {
        var deleted = 0
        for (entry in entries()) {
            if (!predicate(entry) || ProxyPins.isPinned(entry.file)) continue
            if (entry.file.delete()) deleted++
        }
        return deleted
    }

    private companion object {
        val NAME = Regex("""px_([0-9a-f]{16})_([0-9a-f]{16})_([a-z0-9-]+)_(\d+)_(\d+)\.mp4""")
        val PARTIAL = Regex("""px_.+\.mp4\.\d+\.parcial""")
        val partialCounter = AtomicLong()
    }
}
