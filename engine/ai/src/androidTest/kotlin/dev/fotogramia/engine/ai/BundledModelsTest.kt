package dev.fotogramia.engine.ai

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BundledModelsTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = AndroidModelStore.create(context)

    @Test
    fun cadaModeloEmpaquetadoEstaYCoincideConSuHash() {
        val bundled = store.manifest.models.filter { it.delivery == ModelDelivery.BUNDLED }
        assertThat(bundled).isNotEmpty()
        bundled.forEach { spec ->
            val start = System.nanoTime()
            assertThat(store.verifyBundled(spec)).isTrue()
            Log.i(TAG, "${spec.id}: SHA-256 en ${(System.nanoTime() - start) / 1_000_000} ms")
            assertThat(store.state(spec)).isEqualTo(ModelState.Bundled(verified = true))
        }
    }

    @Test
    fun losImportablesNoVienenEnElApk() {
        val spec = store.manifest.byId(ModelIds.WHISPER_SMALL)
        assertThat(AssetBundledModels(context.assets).open(spec.file)).isNull()
    }

    @Test
    fun laCopiaEnDiscoDelVadCoincideConSuHash() {
        val spec = store.manifest.byId(ModelIds.SILERO_VAD)
        val file = AndroidModelStore.bundledFile(context, spec)
        assertThat(file.length()).isEqualTo(spec.bytes)
        assertThat(file.inputStream().use { ModelStore.sha256(it) }).isEqualTo(spec.sha256)
    }

    private companion object {
        const val TAG = "BundledModelsTest"
    }
}
