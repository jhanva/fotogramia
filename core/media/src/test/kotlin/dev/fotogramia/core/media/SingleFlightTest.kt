package dev.fotogramia.core.media

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class SingleFlightTest {

    private val store = ConcurrentHashMap<String, String>()
    private val flight = SingleFlight<String, String> { store[it] }
    private val computes = AtomicInteger()

    @Test
    fun peticionesSimultaneasCompartenUnSoloCalculo() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val results = (0 until 16).map {
            async(Dispatchers.Default) {
                flight.get("k") {
                    computes.incrementAndGet()
                    gate.await()
                    "v".also { store["k"] = it }
                }
            }
        }
        waitUntil { computes.get() == 1 }
        gate.complete(Unit)
        assertThat(results.awaitAll()).containsExactlyElementsIn(List(16) { "v" })
        assertThat(computes.get()).isEqualTo(1)
        assertThat(flight.pending).isEqualTo(0)
    }

    @Test
    fun siSeCancelaQuienCalculaOtraPeticionTomaElRelevo() = runBlocking {
        val ownerStarted = CompletableDeferred<Unit>()
        val owner = launch(Dispatchers.Default) {
            flight.get("k") {
                computes.incrementAndGet()
                ownerStarted.complete(Unit)
                CompletableDeferred<Unit>().await()
                "nunca"
            }
        }
        ownerStarted.await()
        val waiters = (0 until 4).map {
            async(Dispatchers.Default) {
                flight.get("k") {
                    computes.incrementAndGet()
                    "v".also { store["k"] = it }
                }
            }
        }
        yield()
        owner.cancelAndJoin()
        val values = withTimeout(5_000) { waiters.awaitAll() }
        assertThat(values).containsExactlyElementsIn(List(4) { "v" })
        // El cancelado más exactamente un relevo; sin entradas huérfanas.
        assertThat(computes.get()).isEqualTo(2)
        assertThat(flight.pending).isEqualTo(0)
    }

    @Test
    fun cancelarAntesDeEmpezarNoDejaLaClave() = runBlocking {
        repeat(200) { i ->
            val key = "k$i"
            val job = launch(Dispatchers.Default) {
                flight.get(key) {
                    CompletableDeferred<Unit>().await()
                    "nunca"
                }
            }
            yield()
            job.cancelAndJoin()
            val value = withTimeout(5_000) { flight.get(key) { "v$i" } }
            assertThat(value).isEqualTo("v$i")
        }
        assertThat(flight.pending).isEqualTo(0)
    }

    @Test
    fun unFalloSeNotificaYLaSiguientePeticionVuelveACalcular() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val owner = async(Dispatchers.Default) {
            runCatching {
                flight.get("k") {
                    computes.incrementAndGet()
                    gate.await()
                    error("falla")
                }
            }
        }
        waitUntil { computes.get() == 1 }
        val waiter = async(Dispatchers.Default) { runCatching { flight.get("k") { "otro" } } }
        yield()
        gate.complete(Unit)
        assertThat(owner.await().exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
        val waited = waiter.await()
        // Quien esperaba recibe el fallo o, si llegó después de retirar la clave, calcula de nuevo.
        assertThat(waited.exceptionOrNull() is IllegalStateException || waited.getOrNull() == "otro").isTrue()
        assertThat(flight.pending).isEqualTo(0)
        assertThat(flight.get("k") { "nuevo" }).isEqualTo("nuevo")
    }

    @Test
    fun unResultadoGuardadoNoSeVuelveACalcular() = runBlocking {
        flight.get("k") { "v".also { store["k"] = it } }
        assertThat(flight.get("k") { error("no debe calcular") }).isEqualTo("v")
    }

    private suspend fun waitUntil(condition: () -> Boolean) = withTimeout(5_000) {
        while (!condition()) yield()
    }
}
