package dev.fotogramia.app.preview

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.export.prerender.PrerenderCache
import dev.fotogramia.engine.export.prerender.PrerenderKey
import dev.fotogramia.engine.export.prerender.RenderInfo
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PrerenderFoldersTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val root by lazy { File(folder.root, "prerender") }

    private fun segment(project: String, id: Char, usedAt: Long, bytes: Int = 100): File {
        val dir = File(root, project)
        val cache = PrerenderCache(dir)
        val key = PrerenderKey(id.toString().repeat(64))
        val staged = cache.stagingFile(key).apply { writeBytes(ByteArray(bytes)) }
        val file = cache.commit(key, staged, RenderInfo(1_000_000, false, 720, 1280)).file
        file.setLastModified(usedAt)
        File(dir, "${key.value}.meta").setLastModified(usedAt)
        return file
    }

    @Test
    fun dentroDelPresupuestoNoSeBorraNadaDeOtrosProyectos() {
        val a = segment("a", 'a', 1_000)
        val b = segment("b", 'b', 2_000)

        PrerenderFolders.trimClosed(root, { it == "abierto" }, maxBytes = 200)

        assertThat(a.exists()).isTrue()
        assertThat(b.exists()).isTrue()
    }

    @Test
    fun alExcederseSoloSeBorraElExcesoDelProyectoUsadoHaceMasTiempo() {
        val oldest = segment("viejo", 'a', 1_000)
        val older = segment("viejo", 'b', 2_000)
        val recent = segment("reciente", 'c', 3_000)

        PrerenderFolders.trimClosed(root, { false }, maxBytes = 200)

        assertThat(oldest.exists()).isFalse()
        assertThat(older.exists()).isTrue()
        assertThat(recent.exists()).isTrue()
    }

    @Test
    fun elProyectoAbiertoNiSeBorraNiCuenta() {
        val open = segment("abierto", 'a', 1_000)
        val closed = segment("cerrado", 'b', 2_000)

        PrerenderFolders.trimClosed(root, { it == "abierto" }, maxBytes = 100)
        assertThat(open.exists()).isTrue()
        assertThat(closed.exists()).isTrue()

        PrerenderFolders.trimClosed(root, { it == "abierto" }, maxBytes = 0)
        assertThat(open.exists()).isTrue()
        assertThat(closed.exists()).isFalse()
        assertThat(File(root, "cerrado").exists()).isFalse()
    }

    @Test
    fun losArchivosAjenosNoSeTocan() {
        segment("cerrado", 'a', 1_000)
        val foreign = File(File(root, "cerrado"), "original.mp4").apply { writeBytes(ByteArray(500)) }

        PrerenderFolders.trimClosed(root, { false }, maxBytes = 0)

        assertThat(foreign.exists()).isTrue()
    }
}
