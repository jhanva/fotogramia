package dev.fotogramia.engine.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Test
import org.junit.runner.RunWith

/** Envoltorios de visión del bloque D a F (ADR-0022) con imágenes sintéticas, sin fotos de personas. */
@RunWith(AndroidJUnit4::class)
class VisionWrappersTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val manifest = AndroidModelStore.manifest(context)

    @Test
    fun detectorNoVeCarasEnUnaImagenLisa() {
        FaceDetector(LiteRtModel.fromAsset(context.assets, manifest.byId(ModelIds.BLAZE_FACE_FULL_RANGE))).use { detector ->
            val gray = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
            assertThat(detector.detect(gray)).isEmpty()
            // Un dibujo de cara: solo se registra, el detector está entrenado con fotos.
            val drawn = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.rgb(40, 60, 90))
                Canvas(this).apply {
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                    paint.color = Color.rgb(224, 172, 140)
                    drawOval(200f, 40f, 280f, 150f, paint)
                    paint.color = Color.rgb(30, 20, 20)
                    drawCircle(225f, 85f, 6f, paint)
                    drawCircle(255f, 85f, 6f, paint)
                    drawRect(225f, 120f, 255f, 126f, paint)
                }
            }
            val start = System.nanoTime()
            val faces = detector.detect(drawn)
            Log.i(TAG, "Dibujo de cara: $faces en ${(System.nanoTime() - start) / 1_000_000} ms")
            faces.forEach { assertThat(it.centerX).isIn(com.google.common.collect.Range.closed(0f, 1f)) }
        }
    }

    @Test
    fun superresolucionAmpliaCuatroVecesYConservaElColor() {
        SuperResolution(LiteRtModel.fromAsset(context.assets, manifest.byId(ModelIds.REAL_ESRGAN_X4))).use { sr ->
            val source = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply {
                Canvas(this).apply {
                    drawColor(Color.rgb(200, 60, 40))
                    drawRect(150f, 0f, 300f, 200f, Paint().apply { color = Color.rgb(40, 90, 200) })
                }
            }
            var last = 0f
            val start = System.nanoTime()
            val result = sr.upscale(source, onProgress = { last = it })
            Log.i(TAG, "Superresolución 300x200 a ${result.width}x${result.height} en ${(System.nanoTime() - start) / 1_000_000} ms")
            assertThat(result.width).isEqualTo(1200)
            assertThat(result.height).isEqualTo(800)
            assertThat(last).isEqualTo(1f)
            val left = result.getPixel(300, 400)
            val right = result.getPixel(900, 400)
            assertThat(Color.red(left)).isGreaterThan(150)
            assertThat(Color.blue(right)).isGreaterThan(150)
            // Las uniones de teselas no dejan costuras: el color es parejo dentro de cada mitad.
            val samples = listOf(100, 452, 480, 500, 548).map { Color.red(result.getPixel(it, 400)) }
            assertThat(samples.max() - samples.min()).isLessThan(24)
        }
    }

    @Test
    fun segmentadorAceptaPixelesRgba() {
        PersonSegmenter(LiteRtModel.fromAsset(context.assets, manifest.byId(ModelIds.SELFIE_SEGMENTER), preferGpu = false)).use { s ->
            val rgba = ByteBuffer.allocateDirect(s.width * s.height * 4).order(ByteOrder.nativeOrder())
            repeat(s.width * s.height) { rgba.put(0x40).put(0x80.toByte()).put(0x40).put(0xFF.toByte()) }
            val mask = FloatArray(s.width * s.height)
            val start = System.nanoTime()
            s.segment(rgba, mask)
            Log.i(TAG, "Segmentación ${s.width}x${s.height} en CPU en ${(System.nanoTime() - start) / 1_000_000} ms")
            assertThat(mask.all { it in 0f..1f }).isTrue()
            assertThat(mask.average()).isLessThan(0.5)
        }
    }

    private companion object {
        const val TAG = "VisionWrappersTest"
    }
}
