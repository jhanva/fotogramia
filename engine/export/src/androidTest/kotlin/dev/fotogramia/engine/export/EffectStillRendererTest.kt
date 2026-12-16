package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.EffectCatalog
import dev.fotogramia.engine.model.EffectInstance
import dev.fotogramia.engine.model.FilterCatalog
import dev.fotogramia.engine.rendering.EffectStillRenderer
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Miniaturas de los filtros (ADR-0025): [EffectStillRenderer] aplica los shaders del catálogo a una
 * imagen fija con el mismo resultado que sus fórmulas y sin invertirla.
 */
@RunWith(AndroidJUnit4::class)
class EffectStillRendererTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val renderer = EffectStillRenderer(context)
    private val base = Color.rgb(200, 100, 50)

    @After
    fun close() = renderer.close()

    private fun solid(color: Int, width: Int = 64, height: Int = 36): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun effect(id: String, vararg params: Pair<String, Float>) =
        EffectInstance(id, params.associate { (k, v) -> k to AnimatedValue.of(v) })

    private fun rgb(color: Int) = floatArrayOf(Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f)

    private fun assertColor(message: String, pixel: Int, expected: FloatArray, tolerance: Int = 3) {
        val e = IntArray(3) { (expected[it].coerceIn(0f, 1f) * 255).toInt() }
        val actual = intArrayOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel))
        val close = (0..2).all { abs(actual[it] - e[it]) <= tolerance }
        assertWithMessage("$message: ${actual.toList()} frente a ${e.toList()}").that(close).isTrue()
    }

    @Test
    fun sinEfectosDevuelveLaMismaImagen() {
        val source = solid(base)
        val out = renderer.render(source, emptyList())
        assertThat(out.width).isEqualTo(source.width)
        assertColor("copia", out.getPixel(10, 10), rgb(base), tolerance = 0)
    }

    @Test
    fun encadenaEfectosComoSusFormulas() {
        val c = rgb(base)
        val out = renderer.render(solid(base), listOf(effect(EffectCatalog.CONTRAST, "amount" to 0.5f), effect(EffectCatalog.BRIGHTNESS, "amount" to 0.1f)))
        assertColor("contraste y brillo", out.getPixel(32, 18), FloatArray(3) { ((c[it] - 0.5f) * 1.5f + 0.5f).coerceIn(0f, 1f) + 0.1f })
    }

    @Test
    fun noInvierteLaImagen() {
        // Mitad superior roja y la inferior azul: tras un efecto, cada mitad sigue en su sitio.
        val source = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
        for (y in 0 until 36) for (x in 0 until 64) source.setPixel(x, y, if (y < 18) Color.RED else Color.BLUE)
        val out = renderer.render(source, listOf(effect(EffectCatalog.BRIGHTNESS, "amount" to 0f)))
        assertColor("arriba", out.getPixel(32, 4), floatArrayOf(1f, 0f, 0f))
        assertColor("abajo", out.getPixel(32, 31), floatArrayOf(0f, 0f, 1f))
    }

    @Test
    fun miniaturaDelFiltroSigueSuReceta() {
        // Cálido: temperatura 0,4, tinte 0,1 y saturación 0,1, en ese orden.
        val c = rgb(base)
        val warm = floatArrayOf(c[0] + 0.04f + 0.005f, c[1] - 0.01f, c[2] - 0.04f + 0.005f)
        val l = 0.2126f * warm[0] + 0.7152f * warm[1] + 0.0722f * warm[2]
        val expected = FloatArray(3) { l + (warm[it] - l) * 1.1f }
        val out = renderer.render(solid(base), FilterCatalog.preset("warm")!!.expand(AnimatedValue.of(1f)))
        assertColor("cálido", out.getPixel(32, 18), expected)
        // Se puede seguir usando tras varias llamadas y desde otro hilo.
        var again: Bitmap? = null
        Thread { again = renderer.render(solid(base), FilterCatalog.preset("warm")!!.expand(AnimatedValue.of(1f))) }.apply { start(); join() }
        assertColor("otro hilo", again!!.getPixel(32, 18), expected)
    }
}
