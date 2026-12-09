package dev.fotogramia.engine.ai

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

class ModelManifestTest {

    private val manifest = ModelManifest.parse(File("src/main/assets/models/manifest.json").readText())

    @Test
    fun cadaIdentificadorDelCodigoEstaEnElManifiesto() {
        assertThat(manifest.models.map { it.id }).containsExactlyElementsIn(ModelIds.ALL)
    }

    @Test
    fun identificadoresYArchivosSonUnicos() {
        assertThat(manifest.models.map { it.id }.toSet()).hasSize(manifest.models.size)
        assertThat(manifest.models.map { it.file }.toSet()).hasSize(manifest.models.size)
    }

    @Test
    fun hashesTamanosYFuentesFijas() {
        manifest.models.forEach { spec ->
            assertThat(spec.sha256).matches("[0-9a-f]{64}")
            assertThat(spec.bytes).isGreaterThan(0L)
            assertThat(spec.url).startsWith("https://")
            // Una URL "latest" podría cambiar el archivo; el build fallaría por hash.
            assertThat(spec.url).doesNotContain("/latest/")
            assertThat(spec.url).endsWith("/${spec.file}")
        }
    }

    @Test
    fun elRegistroDocumentaCadaModeloConSuHash() {
        val doc = File("../../docs/AI_MODELS.md").readText()
        manifest.models.forEach { spec ->
            assertThat(doc).contains(spec.sha256)
            assertThat(doc).contains(spec.bytes.toString())
            assertThat(doc).contains(spec.file)
        }
    }

    @Test
    fun soloWhisperSmallSeImporta() {
        assertThat(manifest.models.filter { it.delivery == ModelDelivery.IMPORT }.map { it.id })
            .containsExactly(ModelIds.WHISPER_SMALL)
    }
}
