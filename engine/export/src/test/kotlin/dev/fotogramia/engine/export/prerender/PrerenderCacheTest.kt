package dev.fotogramia.engine.export.prerender

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PrerenderCacheTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var root: File
    private var now = 1_000_000L
    private val info = RenderInfo(durationUs = 2_000_000, hasAudio = true, width = 608, height = 1080)

    @Before
    fun setUp() {
        root = File(folder.root, "prerender")
    }

    private fun key(n: Int) = PrerenderKey("%064x".format(n))

    private fun cache(limits: PrerenderLimits = PrerenderLimits()) = PrerenderCache(root, limits) { now }

    private fun PrerenderCache.put(key: PrerenderKey, bytes: Int = 100): CachedRender {
        val staging = stagingFile(key)
        staging.writeBytes(ByteArray(bytes) { 7 })
        now += 10_000
        return commit(key, staging, info)
    }

    @Test
    fun publicaYRecuperaUnSegmento() {
        val cache = cache()
        val stored = cache.put(key(1), bytes = 321)
        val found = cache.lookup(key(1))!!
        assertThat(found.file).isEqualTo(stored.file)
        assertThat(found.sizeBytes).isEqualTo(321)
        assertThat(found.info).isEqualTo(info)
        assertThat(cache.stagingFile(key(1)).exists()).isFalse()
        assertThat(cache.lookup(key(2))).isNull()
    }

    @Test
    fun unaEntradaConElArchivoAlteradoSeDescarta() {
        val cache = cache()
        val stored = cache.put(key(1))
        stored.file.appendBytes(byteArrayOf(1, 2, 3))
        assertThat(cache.lookup(key(1))).isNull()
        assertThat(stored.file.exists()).isFalse()
    }

    @Test
    fun unMetadatoDanadoSeDescarta() {
        val cache = cache()
        val stored = cache.put(key(1))
        File(root, "${key(1).value}.meta").writeText("basura")
        assertThat(cache.lookup(key(1))).isNull()
        assertThat(stored.file.exists()).isFalse()
    }

    @Test
    fun elArchivoDePreparacionNoEsUnaEntrada() {
        val cache = cache()
        cache.stagingFile(key(3)).writeBytes(ByteArray(50))
        assertThat(cache.lookup(key(3))).isNull()
        assertThat(cache.usage()).isEqualTo(0L to 0)
    }

    @Test
    fun noPublicaUnArchivoVacioNiAjeno() {
        val cache = cache()
        val empty = cache.stagingFile(key(1)).also { it.writeBytes(ByteArray(0)) }
        assertThrows(IllegalStateException::class.java) { cache.commit(key(1), empty, info) }
        val foreign = File(folder.root, "otro.mp4").also { it.writeBytes(ByteArray(10)) }
        assertThrows(IllegalStateException::class.java) { cache.commit(key(1), foreign, info) }
        assertThat(foreign.exists()).isTrue()
    }

    @Test
    fun alRecortarSaleLoMenosUsadoYLoObsoletoPrimero() {
        val cache = cache(PrerenderLimits(maxBytes = 300, maxEntries = 10))
        cache.put(key(1), 100)
        cache.put(key(2), 100)
        cache.put(key(3), 100)
        // La 1 es la más antigua, pero se vuelve a usar: ahora la menos usada es la 2.
        now += 10_000
        cache.lookup(key(1))
        cache.put(key(4), 100)
        val report = cache.trim()
        assertThat(report.evicted).containsExactly(key(2))
        assertThat(report.remainingBytes).isEqualTo(300)
        assertThat(report.overLimit).isFalse()

        // Lo que ya no está vigente sale antes que lo vigente, aunque sea más reciente.
        cache.markLive(setOf(key(1), key(3)))
        cache.put(key(5), 100)
        val second = cache.trim()
        assertThat(second.evicted).containsExactly(key(4))
    }

    @Test
    fun elLimiteDeEntradasTambienSeRespeta() {
        val cache = cache(PrerenderLimits(maxBytes = 10_000, maxEntries = 2))
        cache.put(key(1))
        cache.put(key(2))
        cache.put(key(3))
        assertThat(cache.trim().evicted).containsExactly(key(1))
        assertThat(cache.usage().second).isEqualTo(2)
    }

    @Test
    fun loReservadoYLoProtegidoNoSeBorra() {
        val cache = cache(PrerenderLimits(maxBytes = 100, maxEntries = 10))
        cache.put(key(1))
        cache.put(key(2))
        cache.put(key(3))
        val lease = cache.pin(listOf(key(1)))
        val report = cache.trim(protectedKeys = setOf(key(2)))
        assertThat(report.evicted).containsExactly(key(3))
        assertThat(report.overLimit).isTrue()
        assertThat(cache.peek(key(1))).isNotNull()
        lease.close()
        assertThat(cache.trim(protectedKeys = setOf(key(2))).evicted).containsExactly(key(1))
        assertThat(cache.peek(key(2))).isNotNull()
    }

    @Test
    fun invalidarUnaEntradaReservadaQuedaPendienteHastaCerrarLaReserva() {
        val cache = cache()
        val stored = cache.put(key(1))
        val lease = cache.pin(listOf(key(1)))
        cache.invalidate(listOf(key(1)))
        // Ya no se ofrece, pero el archivo sigue ahí mientras alguien lo reproduce.
        assertThat(cache.lookup(key(1))).isNull()
        assertThat(stored.file.exists()).isTrue()
        lease.close()
        lease.close()
        assertThat(stored.file.exists()).isFalse()
    }

    @Test
    fun volverARenderizarUnaClaveInvalidadaLaRecupera() {
        val cache = cache()
        cache.put(key(1))
        cache.invalidate(listOf(key(1)))
        assertThat(cache.peek(key(1))).isNull()
        cache.put(key(1))
        assertThat(cache.peek(key(1))).isNotNull()
    }

    @Test
    fun retainOnlyConservaSoloLoPedido() {
        val cache = cache()
        (1..4).forEach { cache.put(key(it)) }
        cache.retainOnly(setOf(key(2), key(3)))
        assertThat((1..4).filter { cache.peek(key(it)) != null }).containsExactly(2, 3)
        cache.clear()
        assertThat(cache.usage()).isEqualTo(0L to 0)
    }

    @Test
    fun alCrearLaCacheSeLimpianLosRestosPeroNoLoAjeno() {
        val cache = cache()
        cache.put(key(1))
        File(root, "${key(2).value}.part.mp4").writeBytes(ByteArray(10))
        File(root, "${key(3).value}.mp4").writeBytes(ByteArray(10))
        File(root, "${key(4).value}.meta").writeText("format=1")
        val foreign = File(root, "video-del-usuario.mp4").also { it.writeBytes(ByteArray(10)) }
        val notes = File(root, "notas.txt").also { it.writeText("x") }

        val reopened = PrerenderCache(root) { now }
        assertThat(reopened.peek(key(1))).isNotNull()
        assertThat(root.listFiles().orEmpty().map { it.name }).containsExactly(
            "${key(1).value}.mp4",
            "${key(1).value}.meta",
            "video-del-usuario.mp4",
            "notas.txt",
        )
        assertThat(foreign.exists() && notes.exists()).isTrue()
    }

    @Test
    fun lasEntradasSobrevivenAReabrirLaCache() {
        val first = cache()
        first.put(key(7), 64)
        val reopened = PrerenderCache(root) { now }
        assertThat(reopened.peek(key(7))!!.sizeBytes).isEqualTo(64)
    }
}
