package dev.fotogramia.engine.playback.proxy

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProxyCacheTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val profile = ProxyProfile(720)
    private fun media(uri: String = "file:///videos/a.mp4", fingerprint: String = "f1") =
        MediaRef("m", uri, MediaKind.VIDEO, 60_000_000, 3840, 2160, hasAudio = true, fingerprint = fingerprint)

    private fun cache(max: Long = 10_000) = ProxyCache(File(folder.root, "proxies"), max)

    private fun write(cache: ProxyCache, key: ProxyKey, range: ProxyRange, bytes: Int, modified: Long): File {
        val file = cache.fileOf(key, range)
        file.parentFile!!.mkdirs()
        file.writeBytes(ByteArray(bytes))
        file.setLastModified(modified)
        return file
    }

    @Test
    fun elNombreEsLaClaveYSePuedeLeerDeVuelta() {
        val cache = cache()
        val key = ProxyKey.of(media(), "stamp", profile)
        val file = write(cache, key, ProxyRange(8_000_000, 16_000_000), 10, 1_000)
        val entry = cache.parse(file)!!
        assertThat(entry.key).isEqualTo(key)
        assertThat(entry.range).isEqualTo(ProxyRange(8_000_000, 16_000_000))
        assertThat(cache.entries()).hasSize(1)
    }

    @Test
    fun laClaveCambiaConElContenidoPeroLaDelOrigenNo() {
        val a = ProxyKey.of(media(fingerprint = "f1"), "s1", profile)
        val b = ProxyKey.of(media(fingerprint = "f2"), "s1", profile)
        val c = ProxyKey.of(media(), "s2", profile)
        assertThat(a.uriKey).isEqualTo(b.uriKey)
        assertThat(a.contentKey).isNotEqualTo(b.contentKey)
        assertThat(a.contentKey).isNotEqualTo(c.contentKey)
        assertThat(ProxyKey.of(media(), "s1", ProxyProfile(480)).profileId).isNotEqualTo(a.profileId)
        assertThat(ProxyKey.of(media(uri = "file:///videos/b.mp4"), "s1", profile).uriKey).isNotEqualTo(a.uriKey)
    }

    @Test
    fun laPodaBorraLoMenosRecienteHastaCaber() {
        val cache = cache(max = 250)
        val key = ProxyKey.of(media(), "s", profile)
        val old = write(cache, key, ProxyRange(0, 1_000_000), 100, 1_000)
        val mid = write(cache, key, ProxyRange(1_000_000, 2_000_000), 100, 2_000)
        val new = write(cache, key, ProxyRange(2_000_000, 3_000_000), 100, 3_000)
        val left = cache.prune()
        assertThat(old.exists()).isFalse()
        assertThat(mid.exists()).isTrue()
        assertThat(new.exists()).isTrue()
        assertThat(left).isEqualTo(200)
    }

    @Test
    fun laPodaNoBorraLoQueEstaEnUsoAunqueSobrepaseElLimite() {
        val cache = cache(max = 150)
        val key = ProxyKey.of(media(), "s", profile)
        val old = write(cache, key, ProxyRange(0, 1_000_000), 100, 1_000)
        val new = write(cache, key, ProxyRange(1_000_000, 2_000_000), 100, 2_000)
        val lease = ProxyLease().also { it.add(old) }
        cache.prune()
        assertThat(old.exists()).isTrue()
        assertThat(new.exists()).isFalse()
        lease.release()
        cache.prune(reserveBytes = 100)
        assertThat(old.exists()).isFalse()
    }

    @Test
    fun hayEspacioSoloSiCabeEnElLimiteDespuesDePodar() {
        val cache = cache(max = 300)
        val key = ProxyKey.of(media(), "s", profile)
        write(cache, key, ProxyRange(0, 1_000_000), 200, 1_000)
        assertThat(cache.hasRoomFor(100, diskReserveBytes = 0)).isTrue()
        assertThat(cache.hasRoomFor(250, diskReserveBytes = 0)).isTrue()
        assertThat(cache.entries()).isEmpty() // la poda hizo sitio
        assertThat(cache.hasRoomFor(301, diskReserveBytes = 0)).isFalse()
        assertThat(cache.hasRoomFor(10, diskReserveBytes = Long.MAX_VALUE)).isFalse()
    }

    @Test
    fun hacerSitioNoBorraLoFijado() {
        val cache = cache(max = 300)
        val key = ProxyKey.of(media(), "s", profile)
        val inUse = write(cache, key, ProxyRange(0, 1_000_000), 250, 1_000)
        val lease = ProxyLease().also { it.add(inUse) }
        assertThat(cache.hasRoomFor(100, diskReserveBytes = 0)).isFalse()
        assertThat(inUse.exists()).isTrue()
        lease.release()
    }

    @Test
    fun clearBorraSoloArchivosPropiosYRespetaLoFijado() {
        val cache = cache()
        val key = ProxyKey.of(media(), "s", profile)
        val inUse = write(cache, key, ProxyRange(0, 1_000_000), 10, 1_000)
        val free = write(cache, key, ProxyRange(1_000_000, 2_000_000), 10, 2_000)
        val foreign = File(cache.dir, "notas.txt").also { it.writeText("no tocar") }
        val foreignMp4 = File(cache.dir, "video-del-usuario.mp4").also { it.writeBytes(ByteArray(5)) }
        val subdir = File(cache.dir, "sub").also { it.mkdirs() }
        val nested = File(subdir, "px_0000000000000000_0000000000000000_p_0_1.mp4").also { it.writeBytes(ByteArray(5)) }
        val orphan = File(cache.dir, "${free.name}.7.parcial").also { it.writeBytes(ByteArray(3)) }
        val lease = ProxyLease().also { it.add(inUse) }

        val freed = cache.clear()

        assertThat(inUse.exists()).isTrue()
        assertThat(free.exists()).isFalse()
        assertThat(orphan.exists()).isFalse()
        assertThat(foreign.exists()).isTrue()
        assertThat(foreignMp4.exists()).isTrue()
        assertThat(nested.exists()).isTrue()
        assertThat(freed).isEqualTo(13)
        lease.release()
        cache.clear()
        assertThat(inUse.exists()).isFalse()
    }

    @Test
    fun clearConLaCarpetaInexistenteNoFalla() {
        assertThat(ProxyCache(File(folder.root, "no-existe"), 10).clear()).isEqualTo(0)
    }

    @Test
    fun elParcialEnCursoNoSeBorraPeroElHuerfanoSi() {
        val cache = cache()
        val key = ProxyKey.of(media(), "s", profile)
        val final = cache.fileOf(key, ProxyRange(0, 1_000_000))
        val active = cache.newPartial(final).also { it.writeBytes(ByteArray(4)) }
        val orphan = File(cache.dir, "${final.name}.99.parcial").also { it.writeBytes(ByteArray(4)) }
        cache.sweepOrphans()
        cache.clear()
        assertThat(active.exists()).isTrue()
        assertThat(orphan.exists()).isFalse()
        cache.discard(active)
        assertThat(active.exists()).isFalse()
    }

    @Test
    fun publicarMueveElParcialAlNombreFinalYLoSuelta() {
        val cache = cache()
        val key = ProxyKey.of(media(), "s", profile)
        val final = cache.fileOf(key, ProxyRange(0, 1_000_000))
        val partial = cache.newPartial(final).also { it.writeBytes(ByteArray(8)) }
        assertThat(cache.commit(partial, final)).isTrue()
        assertThat(final.length()).isEqualTo(8)
        assertThat(partial.exists()).isFalse()
        assertThat(ProxyPins.isPinned(partial)).isFalse()
    }

    @Test
    fun dosParcialesDelMismoRangoNoSePisan() {
        val cache = cache()
        val final = cache.fileOf(ProxyKey.of(media(), "s", profile), ProxyRange(0, 1_000_000))
        val a = cache.newPartial(final)
        val b = cache.newPartial(final)
        assertThat(a).isNotEqualTo(b)
        cache.discard(a)
        cache.discard(b)
    }

    @Test
    fun invalidarBorraLosProxiesViejosDelMismoOrigenSinTocarOtros() {
        val cache = cache()
        val old = ProxyKey.of(media(fingerprint = "viejo"), "s", profile)
        val current = ProxyKey.of(media(fingerprint = "nuevo"), "s", profile)
        val other = ProxyKey.of(media(uri = "file:///otro.mp4"), "s", profile)
        val oldFile = write(cache, old, ProxyRange(0, 1_000_000), 10, 1_000)
        val currentFile = write(cache, current, ProxyRange(0, 1_000_000), 10, 1_000)
        val otherFile = write(cache, other, ProxyRange(0, 1_000_000), 10, 1_000)

        assertThat(cache.removeStale(current)).isEqualTo(1)
        assertThat(oldFile.exists()).isFalse()
        assertThat(currentFile.exists()).isTrue()
        assertThat(otherFile.exists()).isTrue()

        assertThat(cache.invalidate(current.uriKey)).isEqualTo(1)
        assertThat(currentFile.exists()).isFalse()
        assertThat(otherFile.exists()).isTrue()
    }

    private fun scoped(name: String, max: Long = 10_000): ProxyCache {
        val root = File(folder.root, "raiz")
        return ProxyCache(File(root, name), max, budgetRoot = root)
    }

    @Test
    fun vaciarYMedirSeLimitanALaCarpetaDelProyecto() {
        val a = scoped("a")
        val b = scoped("b")
        // El mismo medio en dos proyectos: cada uno tiene su archivo.
        val key = ProxyKey.of(media(), "s", profile)
        val fileA = write(a, key, ProxyRange(0, 1_000_000), 10, 1_000)
        val fileB = write(b, key, ProxyRange(0, 1_000_000), 20, 1_000)

        assertThat(a.totalBytes()).isEqualTo(10)
        assertThat(a.invalidate("ffffffffffffffff")).isEqualTo(0)
        assertThat(a.clear()).isEqualTo(10)
        assertThat(fileA.exists()).isFalse()
        assertThat(fileB.exists()).isTrue()
    }

    @Test
    fun elLimiteDeEspacioSumaTodosLosProyectosYRespetaLoFijado() {
        val a = scoped("a", max = 250)
        val b = scoped("b", max = 250)
        val key = ProxyKey.of(media(), "s", profile)
        val pinnedOld = write(b, key, ProxyRange(0, 1_000_000), 100, 1_000)
        val freeOld = write(b, key, ProxyRange(1_000_000, 2_000_000), 100, 2_000)
        val own = write(a, key, ProxyRange(0, 1_000_000), 100, 3_000)
        val lease = ProxyLease().also { it.add(pinnedOld) }

        assertThat(a.prune()).isEqualTo(200)

        assertThat(pinnedOld.exists()).isTrue()
        assertThat(freeOld.exists()).isFalse()
        assertThat(own.exists()).isTrue()
        lease.release()
    }

    @Test
    fun nombresAjenosOMalformadosNoSonEntradas() {
        val cache = cache()
        cache.dir.mkdirs()
        File(cache.dir, "px_zz_zz_p_0_1.mp4").writeBytes(ByteArray(1))
        File(cache.dir, "px_0000000000000000_0000000000000000_p_5_5.mp4").writeBytes(ByteArray(1))
        File(cache.dir, "cualquiera.mp4").writeBytes(ByteArray(1))
        assertThat(cache.entries()).isEmpty()
    }
}
