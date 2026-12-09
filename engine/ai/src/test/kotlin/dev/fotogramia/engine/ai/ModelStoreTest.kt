package dev.fotogramia.engine.ai

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.InputStream

class ModelStoreTest {

    @get:Rule val folder = TemporaryFolder()

    private val bundledBytes = "modelo empaquetado".toByteArray()
    private val importBytes = "modelo importado de prueba".toByteArray()

    private val bundledSpec = spec("empaquetado", ModelDelivery.BUNDLED, bundledBytes)
    private val importSpec = spec("importable", ModelDelivery.IMPORT, importBytes)
    private val manifest = ModelManifest(1, listOf(bundledSpec, importSpec))

    private var apkContent: Map<String, ByteArray> = mapOf(bundledSpec.file to bundledBytes)
    private val bundled = object : BundledModels {
        override fun open(file: String): InputStream? = apkContent[file]?.let { ByteArrayInputStream(it) }
    }

    private fun store(version: String = "1") = ModelStore(manifest, bundled, folder.root, version)

    @Test
    fun importaUnArchivoCorrecto() {
        val store = store()
        assertThat(store.state(importSpec)).isEqualTo(ModelState.Missing)

        assertThat(store.import(importSpec, ByteArrayInputStream(importBytes))).isEqualTo(ImportResult.Imported)

        assertThat(store.state(importSpec)).isEqualTo(ModelState.Imported)
        assertThat(store.importedFile(importSpec)!!.readBytes()).isEqualTo(importBytes)
    }

    @Test
    fun rechazaUnHashDistintoSinDejarArchivos() {
        val tampered = importBytes.copyOf().also { it[0] = 'X'.code.toByte() }

        val result = store().import(importSpec, ByteArrayInputStream(tampered))

        assertThat(result).isInstanceOf(ImportResult.WrongHash::class.java)
        assertThat(folder.root.listFiles()!!.toList()).isEmpty()
    }

    @Test
    fun rechazaArchivosCortosOLargos() {
        val store = store()
        val short = store.import(importSpec, ByteArrayInputStream(importBytes.copyOf(5)))
        val long = store.import(importSpec, ByteArrayInputStream(importBytes + byteArrayOf(1, 2, 3)))

        assertThat(short).isEqualTo(ImportResult.WrongSize(5, importBytes.size.toLong()))
        assertThat(long).isInstanceOf(ImportResult.WrongSize::class.java)
        assertThat(folder.root.listFiles()!!.toList()).isEmpty()
    }

    @Test
    fun unModeloEmpaquetadoNoSeImportaNiSeBorra() {
        val store = store()
        assertThat(store.import(bundledSpec, ByteArrayInputStream(bundledBytes))).isEqualTo(ImportResult.NotImportable)
        assertThat(store.delete(bundledSpec)).isFalse()
    }

    @Test
    fun borraUnModeloImportado() {
        val store = store()
        store.import(importSpec, ByteArrayInputStream(importBytes))

        assertThat(store.delete(importSpec)).isTrue()
        assertThat(store.state(importSpec)).isEqualTo(ModelState.Missing)
    }

    @Test
    fun verificaElEmpaquetadoUnaVezPorVersion() {
        assertThat(store().state(bundledSpec)).isEqualTo(ModelState.Bundled(verified = null))

        assertThat(store().verifyBundled(bundledSpec)).isTrue()
        assertThat(store().state(bundledSpec)).isEqualTo(ModelState.Bundled(verified = true))

        // Otra versión de la app vuelve a exigir la verificación.
        assertThat(store("2").state(bundledSpec)).isEqualTo(ModelState.Bundled(verified = null))
    }

    @Test
    fun detectaUnEmpaquetadoAlterado() {
        apkContent = mapOf(bundledSpec.file to "otro contenido".toByteArray())

        assertThat(store().verifyBundled(bundledSpec)).isFalse()
        assertThat(store().state(bundledSpec)).isEqualTo(ModelState.Bundled(verified = false))
    }

    @Test
    fun unEmpaquetadoAusenteFiguraComoFaltante() {
        apkContent = emptyMap()

        assertThat(store().state(bundledSpec)).isEqualTo(ModelState.Missing)
        assertThat(store().verifyBundled(bundledSpec)).isFalse()
    }

    private fun spec(id: String, delivery: ModelDelivery, content: ByteArray) = ModelSpec(
        id = id,
        file = "$id.bin",
        kind = "prueba",
        delivery = delivery,
        bytes = content.size.toLong(),
        sha256 = ModelStore.sha256(ByteArrayInputStream(content)),
        license = "MIT",
        version = "1",
        url = "https://example.invalid/$id.bin",
    )
}
