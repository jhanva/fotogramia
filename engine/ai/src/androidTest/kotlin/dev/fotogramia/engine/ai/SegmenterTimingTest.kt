package dev.fotogramia.engine.ai

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/**
 * Tiempos del segmentador de selfies por acelerador y tamaño (Fase 5, bloque C), en un hilo de
 * trabajo propio como lo usa el recorte de persona. Solo mide y lo deja en el registro.
 */
@RunWith(AndroidJUnit4::class)
class SegmenterTimingTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val manifest = AndroidModelStore.manifest(context)

    @Test
    fun midePorAceleradorYTamano() {
        val worker = Executors.newSingleThreadExecutor()
        try {
            for (id in listOf(ModelIds.SELFIE_SEGMENTER, ModelIds.SELFIE_SEGMENTER_LANDSCAPE)) {
                for (gpu in listOf(false, true)) {
                    val result = worker.submit<String> {
                        PersonSegmenter(LiteRtModel.fromAsset(context.assets, manifest.byId(id), preferGpu = gpu, threads = 4)).use { s ->
                            val rgba = ByteBuffer.allocateDirect(s.width * s.height * 4).order(ByteOrder.nativeOrder())
                            val mask = FloatArray(s.width * s.height)
                            repeat(5) { s.segment(rgba, mask) }
                            val times = (0 until 30).map {
                                val start = System.nanoTime()
                                s.segment(rgba, mask)
                                (System.nanoTime() - start) / 1_000_000.0
                            }.sorted()
                            "$id ${s.width}x${s.height} ${s.accelerator} mediana=${times[15]} ms p90=${times[27]} ms"
                        }
                    }.get()
                    Log.i(TAG, result)
                    assertThat(result).isNotEmpty()
                }
            }
        } finally {
            worker.shutdown()
        }
    }

    private companion object {
        const val TAG = "FotogramiaIA"
    }
}
