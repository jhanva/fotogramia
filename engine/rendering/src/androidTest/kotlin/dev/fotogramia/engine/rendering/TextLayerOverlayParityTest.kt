package dev.fotogramia.engine.rendering

import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Log
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.TextSpec
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.random.Random

/**
 * Paridad visual y coste del overlay de texto optimizado frente a la referencia anterior
 * ([ReferenceTextOverlay], que limpia y convierte el cuadro entero en cada cuadro).
 *
 * No necesita contexto GL: Media3 sube el bitmap a la GPU solo si cambia su instancia o su
 * `generationId`, y [UploadMeter] cuenta exactamente esos cambios, que son las subidas.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class TextLayerOverlayParityTest {

    private val width = 360
    private val height = 640

    /** Cuenta las subidas a la GPU que haría `BitmapOverlay.getTextureId` con cada bitmap recibido. */
    private class UploadMeter {
        private var last: Bitmap? = null
        private var generation = 0
        var uploads = 0
            private set

        fun observe(bitmap: Bitmap) {
            val current = bitmap.generationId
            if (bitmap !== last || current != generation) {
                uploads++
                last = bitmap
                generation = current
            }
        }
    }

    private fun optimized(scenario: TextScenario, w: Int = width, h: Int = height) =
        TextLayerOverlay(scenario.layers).also { it.configure(Size(w, h)) }

    private fun reference(scenario: TextScenario, w: Int = width, h: Int = height) =
        ReferenceTextOverlay(scenario.layers).also { it.configure(Size(w, h)) }

    private fun pixelsOf(bitmap: Bitmap): IntArray =
        IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }

    private fun assertSamePixels(label: String, expected: Bitmap, actual: Bitmap) {
        assertWithMessage("$label: tamaño").that(actual.width to actual.height).isEqualTo(expected.width to expected.height)
        val a = pixelsOf(expected)
        val b = pixelsOf(actual)
        if (a.contentEquals(b)) return
        val index = a.indices.first { a[it] != b[it] }
        val differing = a.indices.count { a[it] != b[it] }
        throw AssertionError(
            "$label: $differing píxeles distintos; el primero en (${index % expected.width}, ${index / expected.width}): " +
                "esperado ${"%08X".format(a[index])}, obtenido ${"%08X".format(b[index])}",
        )
    }

    @Test
    fun la_salida_es_identica_a_la_referencia_cuadro_a_cuadro() {
        for (scenario in TextScenarios.all) {
            val optimized = optimized(scenario)
            val reference = reference(scenario)
            for (timeUs in scenario.times()) {
                assertSamePixels("${scenario.name} t=$timeUs", reference.getBitmap(timeUs), optimized.getBitmap(timeUs))
            }
        }
    }

    @Test
    fun buscar_a_tiempos_desordenados_da_lo_mismo() {
        // La vista previa salta adelante y atrás: el estado recordado no debe falsear ningún cuadro.
        for (scenario in TextScenarios.all) {
            val optimized = optimized(scenario)
            val reference = reference(scenario)
            val shuffled = scenario.times().shuffled(Random(42))
            for (timeUs in shuffled) {
                assertSamePixels("${scenario.name} t=$timeUs (desordenado)", reference.getBitmap(timeUs), optimized.getBitmap(timeUs))
            }
        }
    }

    @Test
    fun el_bitmap_conserva_el_alfa_sin_premultiplicar() {
        // Texto blanco al 50 %: sin premultiplicar sus píxeles son (255, 255, 255, ~128); si el alfa
        // saliera premultiplicado serían grises (~128, ~128, ~128, ~128) y oscurecerían el video.
        val layer = TextLayer(
            0L,
            1_000_000L,
            TextSpec(content = "MMMM", sizeFraction = 0.3f, bold = true),
            ClipTransform(opacity = AnimatedValue.of(0.5f)),
        )
        val overlay = TextLayerOverlay(listOf(layer)).also { it.configure(Size(width, height)) }
        val bitmap = overlay.getBitmap(500_000L)
        assertThat(bitmap.config).isEqualTo(Bitmap.Config.ARGB_8888)
        assertThat(bitmap.isPremultiplied).isFalse()
        val halfTransparent = pixelsOf(bitmap).filter { (it ushr 24) in 120..136 }
        assertThat(halfTransparent).isNotEmpty()
        for (pixel in halfTransparent) {
            assertThat((pixel shr 16) and 0xFF).isAtLeast(250)
            assertThat((pixel shr 8) and 0xFF).isAtLeast(250)
            assertThat(pixel and 0xFF).isAtLeast(250)
        }
    }

    @Test
    fun un_cuadro_sin_cambios_devuelve_el_mismo_bitmap_sin_tocarlo() {
        val scenario = TextScenarios.fixed
        val overlay = optimized(scenario)
        val first = overlay.getBitmap(1_500_000L)
        val generation = first.generationId
        for (timeUs in 1_500_000L..3_900_000L step 33_333L) {
            val bitmap = overlay.getBitmap(timeUs)
            assertThat(bitmap).isSameInstanceAs(first)
            assertWithMessage("t=$timeUs").that(bitmap.generationId).isEqualTo(generation)
        }
        assertThat(overlay.stats.redrawnFrames).isEqualTo(1)
        assertThat(overlay.stats.unchangedFrames).isEqualTo(overlay.stats.frames - 1)
    }

    @Test
    fun solo_se_procesa_la_region_que_ocupa_el_texto() {
        val scenario = TextScenarios.fixed
        val overlay = optimized(scenario)
        overlay.getBitmap(1_500_000L)
        val processed = overlay.stats.convertedPixels
        assertThat(processed).isGreaterThan(0L)
        assertThat(processed).isLessThan(width.toLong() * height / 2)
        assertThat(overlay.stats.clearedPixels).isEqualTo(processed)
    }

    @Test
    fun la_vista_previa_dibuja_igual_que_la_referencia() {
        // TextPainter.draw (vista previa de subtítulos y estilos) debe seguir pintando lo mismo.
        for (scenario in TextScenarios.all) {
            for (layer in scenario.layers) {
                for (timeUs in scenario.times(stepUs = 133_332L)) {
                    if (timeUs < layer.startPtsUs || timeUs >= layer.endPtsUs) continue
                    for (duration in listOf(layer.durationUs, Long.MAX_VALUE)) {
                        val expected = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        val actual = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        ReferenceTextPainter.draw(Canvas(expected), layer.spec, layer.transform, timeUs - layer.startPtsUs, duration)
                        TextPainter.draw(Canvas(actual), layer.spec, layer.transform, timeUs - layer.startPtsUs, duration)
                        try {
                            assertSamePixels("${scenario.name} '${layer.spec.content.take(12)}' t=$timeUs d=$duration", expected, actual)
                        } finally {
                            expected.recycle()
                            actual.recycle()
                        }
                    }
                }
            }
        }
    }

    @Test
    fun cambiar_el_tamano_del_cuadro_reinicia_el_estado() {
        val scenario = TextScenarios.all.first { it.name == TextScenarios.KARAOKE }
        val optimized = optimized(scenario)
        val reference = reference(scenario)
        val times = scenario.times()
        for (timeUs in times.take(20)) assertSamePixels("antes t=$timeUs", reference.getBitmap(timeUs), optimized.getBitmap(timeUs))
        optimized.configure(Size(480, 270))
        reference.configure(Size(480, 270))
        for (timeUs in times.drop(10).take(30)) {
            assertSamePixels("tras redimensionar t=$timeUs", reference.getBitmap(timeUs), optimized.getBitmap(timeUs))
        }
    }

    @Test
    fun liberar_y_reconfigurar_vuelve_a_dibujar_bien() {
        val scenario = TextScenarios.fixed
        val optimized = optimized(scenario)
        val reference = reference(scenario)
        assertSamePixels("antes", reference.getBitmap(2_000_000L), optimized.getBitmap(2_000_000L))
        optimized.release()
        optimized.configure(Size(width, height))
        assertSamePixels("tras liberar", reference.getBitmap(2_000_000L), optimized.getBitmap(2_000_000L))
        assertSamePixels("tras liberar, sin texto", reference.getBitmap(0L), optimized.getBitmap(0L))
    }

    @Test
    fun coste_por_escenario_frente_a_la_referencia() {
        val w = 1080
        val h = 1920
        val report = StringBuilder()
        for (scenario in TextScenarios.all) {
            val times = scenario.times()
            val activeFrames = times.count { t -> scenario.layers.any { t >= it.startPtsUs && t < it.endPtsUs } }
            val optimizedMeter = UploadMeter()
            val referenceMeter = UploadMeter()
            val optimized = optimized(scenario, w, h)
            val reference = reference(scenario, w, h)
            // Pasada de calentamiento sobre otro par, para no medir la carga de clases ni de fuentes.
            val warmUpOptimized = optimized(scenario, w, h)
            val warmUpReference = reference(scenario, w, h)
            for (timeUs in times.take(10)) {
                warmUpReference.getBitmap(timeUs)
                warmUpOptimized.getBitmap(timeUs)
            }
            var referenceNs = 0L
            var optimizedNs = 0L
            for (timeUs in times) {
                var start = System.nanoTime()
                val expected = reference.getBitmap(timeUs)
                referenceNs += System.nanoTime() - start
                start = System.nanoTime()
                val actual = optimized.getBitmap(timeUs)
                optimizedNs += System.nanoTime() - start
                referenceMeter.observe(expected)
                optimizedMeter.observe(actual)
            }
            val line = "${scenario.name}: cuadros=${times.size} con texto=$activeFrames " +
                "subidas ref=${referenceMeter.uploads} opt=${optimizedMeter.uploads} " +
                "píxeles procesados ref=${reference.processedPixels} opt=${optimized.stats.convertedPixels} " +
                "cuadros sin cambios opt=${optimized.stats.unchangedFrames} " +
                "ms ref=${referenceNs / 1_000_000} opt=${optimizedNs / 1_000_000}"
            Log.i(TAG, line)
            report.appendLine(line)

            assertWithMessage("subidas: $line").that(optimizedMeter.uploads).isAtMost(referenceMeter.uploads)
            assertWithMessage("píxeles: $line").that(optimized.stats.convertedPixels).isAtMost(reference.processedPixels)
            if (scenario.name == TextScenarios.FIXED) {
                // Texto fijo: una subida al aparecer, otra al desaparecer y la inicial.
                assertWithMessage(line).that(optimizedMeter.uploads).isAtMost(3)
                assertWithMessage(line).that(referenceMeter.uploads).isAtLeast(activeFrames)
                assertWithMessage(line).that(optimized.stats.convertedPixels).isLessThan(reference.processedPixels / 20)
                assertWithMessage(line).that(optimizedNs).isLessThan(referenceNs)
            }
        }
        Log.i(TAG, "Resumen:\n$report")
    }

    private companion object {
        const val TAG = "TextOverlayCost"
    }
}
