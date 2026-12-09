package dev.fotogramia.engine.ai

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Carga cada modelo de visión en LiteRT y lo ejecuta con una imagen sintética. Comprueba formas
 * de entrada y salida y que los valores tengan sentido; mide el tiempo por inferencia.
 */
@RunWith(AndroidJUnit4::class)
class LiteRtModelsTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val manifest = AndroidModelStore.create(context).manifest

    @Test
    fun segmentadorCuadradoDevuelveUnaMascaraEntreCeroYUno() {
        segmenter(ModelIds.SELFIE_SEGMENTER, height = 256, width = 256)
    }

    @Test
    fun segmentadorHorizontalDevuelveUnaMascaraEntreCeroYUno() {
        segmenter(ModelIds.SELFIE_SEGMENTER_LANDSCAPE, height = 144, width = 256)
    }

    @Test
    fun detectorDeCarasCargaYSeEjecuta() {
        LiteRtModel.fromAsset(context.assets, manifest.byId(ModelIds.BLAZE_FACE_FULL_RANGE), preferGpu = false).use { model ->
            val shape = model.inputShape()
            assertThat(shape[0]).isEqualTo(1)
            assertThat(shape[3]).isEqualTo(3)
            val input = Array(1) { Array(shape[1]) { Array(shape[2]) { FloatArray(3) } } }
            val outputs = (0 until model.outputCount).associateWith { allocate(model.outputShape(it)) }
            val ms = timed { model.run(arrayOf(input), outputs) }
            Log.i(TAG, "blaze_face_full_range ${shape.toList()} -> ${(0 until model.outputCount).map { model.outputShape(it).toList() }} en $ms ms (${model.accelerator})")
            assertThat(model.outputCount).isEqualTo(2)
        }
    }

    @Test
    fun superresolucionMultiplicaPorCuatroYConservaElTono() {
        LiteRtModel.fromAsset(context.assets, manifest.byId(ModelIds.REAL_ESRGAN_X4), preferGpu = true).use { model ->
            assertThat(model.inputShape().toList()).containsExactly(1, 128, 128, 3).inOrder()
            assertThat(model.outputShape().toList()).containsExactly(1, 3, 512, 512).inOrder()
            val gray = 0.5f
            val input = Array(1) { Array(128) { Array(128) { FloatArray(3) { gray } } } }
            val output = Array(1) { Array(3) { Array(512) { FloatArray(512) } } }
            model.run(arrayOf(input), mapOf(0 to output))
            val runs = 5
            val ms = timed { repeat(runs) { model.run(arrayOf(input), mapOf(0 to output)) } } / runs
            Log.i(TAG, "realesr_general_x4v3: bloque 128 -> 512 en $ms ms (${model.accelerator})")
            val center = output[0].map { channel -> channel[256][256] }
            center.forEach { assertThat(abs(it - gray)).isLessThan(0.1f) }
        }
    }

    private fun segmenter(id: String, height: Int, width: Int) {
        LiteRtModel.fromAsset(context.assets, manifest.byId(id), preferGpu = false).use { model ->
            assertThat(model.inputShape().toList()).containsExactly(1, height, width, 3).inOrder()
            assertThat(model.outputShape().toList()).containsExactly(1, height, width, 1).inOrder()
            val input = Array(1) { Array(height) { y -> Array(width) { x -> FloatArray(3) { ((x + y) % 2).toFloat() } } } }
            val output = Array(1) { Array(height) { Array(width) { FloatArray(1) } } }
            val ms = timed { model.run(arrayOf(input), mapOf(0 to output)) }
            Log.i(TAG, "$id ${width}x$height en $ms ms (${model.accelerator})")
            output[0].forEach { row -> row.forEach { assertThat(it[0]).isIn(com.google.common.collect.Range.closed(0f, 1f)) } }
        }
    }

    private fun allocate(shape: IntArray): Any = when (shape.size) {
        2 -> Array(shape[0]) { FloatArray(shape[1]) }
        3 -> Array(shape[0]) { Array(shape[1]) { FloatArray(shape[2]) } }
        else -> error("Forma no prevista: ${shape.toList()}")
    }

    private inline fun timed(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start) / 1_000_000
    }

    private companion object {
        const val TAG = "LiteRtModelsTest"
    }
}
