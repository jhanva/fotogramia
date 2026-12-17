package dev.fotogramia.core.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/**
 * Agrupa las peticiones simultáneas de una misma clave en un solo cálculo. [lookup] consulta el
 * resultado ya guardado; el cálculo debe guardarlo antes de volver para que una petición que
 * llegue después de retirar la clave lo encuentre.
 *
 * El registro de claves en curso se protege con una sección sincronizada corta que no suspende,
 * así que retirar la clave no depende de que la corrutina siga activa. La clave se retira antes
 * de notificar a quienes esperan: si quien calculaba se cancela, los demás no vuelven a
 * encontrar la misma entrada cancelada y uno de ellos toma el relevo.
 */
internal class SingleFlight<K : Any, V : Any>(private val lookup: (K) -> V?) {
    private val lock = Any()
    private val inFlight = HashMap<K, CompletableDeferred<V?>>()

    /** Claves en curso; solo para pruebas y diagnóstico. */
    internal val pending: Int get() = synchronized(lock) { inFlight.size }

    suspend fun get(key: K, compute: suspend () -> V?): V? {
        while (true) {
            var deferred: CompletableDeferred<V?>? = null
            var owner = false
            synchronized(lock) {
                // Se revalida bajo el mismo cerrojo: quien calculaba guarda el resultado antes de
                // retirar la clave, así que aquí se ve una de las dos cosas.
                lookup(key)?.let { return it }
                deferred = inFlight[key] ?: CompletableDeferred<V?>().also {
                    inFlight[key] = it
                    owner = true
                }
            }
            val flight = checkNotNull(deferred)
            if (!owner) {
                try {
                    return flight.await()
                } catch (e: CancellationException) {
                    // Si la cancelada es esta petición se propaga; si fue quien calculaba, se reintenta.
                    coroutineContext.ensureActive()
                    continue
                }
            }
            val value = try {
                compute()
            } catch (e: Throwable) {
                retire(key, flight)
                if (e is CancellationException) flight.cancel(e) else flight.completeExceptionally(e)
                throw e
            }
            retire(key, flight)
            flight.complete(value)
            return value
        }
    }

    private fun retire(key: K, flight: CompletableDeferred<V?>) {
        synchronized(lock) {
            if (inFlight[key] === flight) inFlight.remove(key)
        }
    }
}
