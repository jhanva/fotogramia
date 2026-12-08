package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.core.testing.SyntheticMedia.describe
import dev.fotogramia.core.testing.SyntheticMedia.frameAt
import dev.fotogramia.core.testing.SyntheticMedia.pixelAt
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TextAnimation
import dev.fotogramia.engine.model.TextAnimationType
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Fase 3, bloque E (ADR-0019): animaciones de texto comprobadas cuadro a cuadro en el archivo
 * exportado. El texto se dibuja como un bloque azul (letra y caja del mismo color) sobre verde.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class TextAnimationExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun export(name: String, spec: TextSpec, durationUs: Long): File {
        val green = SyntheticMedia.imageRef("green", SyntheticMedia.solidPng(context, "text-anim-green", Color.GREEN))
        val project = Project(
            id = name, name = name, canvas = SyntheticMedia.canvas(), media = listOf(green),
            tracks = listOf(
                Track("main", TrackKind.VIDEO, listOf(Clip("a", "green", 0, 0, durationUs))),
                Track("txt", TrackKind.TEXT, listOf(Clip("t", "", 0, 0, durationUs, text = spec))),
            ),
        )
        val output = File(context.cacheDir, "text-anim/$name.mp4")
        runBlocking { Media3ExportEngine(context).export(project, output) }
        return output
    }

    private fun block(animationIn: TextAnimation? = null, animationOut: TextAnimation? = null) = TextSpec(
        "MMMM", bold = true, sizeFraction = 0.2f, color = Color.BLUE, backgroundColor = Color.BLUE,
        animationIn = animationIn, animationOut = animationOut,
    )

    private fun assertColor(file: File, timeUs: Long, label: String, check: (Int) -> Boolean) {
        val pixel = pixelAt(file, timeUs, 0.5f, 0.5f)
        assertWithMessage("$label t=$timeUs: ${describe(pixel)}").that(check(pixel)).isTrue()
    }

    /** Centro horizontal relativo de los píxeles que cumplen [check], o -1 si no hay ninguno. */
    private fun centroidX(frame: Bitmap, check: (Int) -> Boolean): Float {
        var sum = 0.0
        var count = 0
        for (y in 0 until frame.height step 2) for (x in 0 until frame.width step 2) {
            if (check(frame.getPixel(x, y))) { sum += x; count++ }
        }
        return if (count == 0) -1f else (sum / count / frame.width).toFloat()
    }

    /** Píxeles que cumplen [check] entre las fracciones horizontales [from] y [to]. */
    private fun countIn(frame: Bitmap, from: Float, to: Float, check: (Int) -> Boolean): Int {
        var count = 0
        for (y in 0 until frame.height step 2) for (x in (from * frame.width).toInt() until (to * frame.width).toInt() step 2) {
            if (check(frame.getPixel(x, y))) count++
        }
        return count
    }

    private val isGreen: (Int) -> Boolean = { Color.green(it) > 200 && Color.blue(it) < 60 }
    private val isBlue: (Int) -> Boolean = { Color.blue(it) > 200 && Color.green(it) < 60 }
    private val mostlyBlue: (Int) -> Boolean = { Color.blue(it) > 120 && Color.blue(it) > Color.green(it) + 40 }
    private val isWhite: (Int) -> Boolean = { Color.red(it) > 200 && Color.green(it) > 200 && Color.blue(it) > 200 }

    @Test
    fun fundidoDeEntradaYSalida() {
        val second = TextAnimation(TextAnimationType.FADE, 1_000_000)
        val output = export("fade", block(second, second), 3_000_000)
        assertColor(output, 33_333, "casi transparente al empezar", isGreen)
        assertColor(output, 500_000, "a medio fundido") { Color.blue(it) in 70..190 && Color.green(it) in 70..190 }
        assertColor(output, 1_500_000, "opaco en el centro del clip", isBlue)
        assertColor(output, 2_966_667, "casi transparente al terminar", isGreen)
    }

    @Test
    fun deslizarLlegaDesdeLaIzquierda() {
        val output = export("slide", block(TextAnimation(TextAnimationType.SLIDE, 2_000_000)), 4_000_000)
        val resting = centroidX(frameAt(output, 3_000_000), mostlyBlue)
        // A 0,6 s (30 % de 2 s) el desplazamiento es -0,24 * (1 - 0,657) = -0,082 del ancho.
        val moving = centroidX(frameAt(output, 600_000), mostlyBlue)
        assertWithMessage("reposo $resting").that(resting).isWithin(0.02f).of(0.5f)
        assertWithMessage("en movimiento $moving").that(moving).isWithin(0.025f).of(0.5f - 0.082f)
    }

    @Test
    fun barridoRevelaDeIzquierdaADerecha() {
        val output = export("wipe", block(TextAnimation(TextAnimationType.WIPE, 2_000_000)), 4_000_000)
        val partial = frameAt(output, 200_000)
        val full = frameAt(output, 3_000_000)
        val left = countIn(partial, 0.2f, 0.4f, isBlue)
        val right = countIn(partial, 0.6f, 0.8f, isBlue)
        assertWithMessage("izquierda $left, derecha $right").that(left).isGreaterThan(100)
        assertWithMessage("derecha $right antes del barrido").that(right).isEqualTo(0)
        assertWithMessage("derecha al final").that(countIn(full, 0.6f, 0.8f, isBlue)).isGreaterThan(100)
    }

    @Test
    fun maquinaDeEscribirMantieneCadaLetraEnSuSitio() {
        val spec = TextSpec(
            "MMMM", bold = true, sizeFraction = 0.2f, color = Color.WHITE,
            animationIn = TextAnimation(TextAnimationType.TYPEWRITER, 2_000_000),
        )
        val output = export("typewriter", spec, 4_000_000)
        // A 0,6 s se ve una letra de cuatro: la primera, a la izquierda del centro.
        val partial = frameAt(output, 600_000)
        val left = countIn(partial, 0f, 0.45f, isWhite)
        val right = countIn(partial, 0.55f, 1f, isWhite)
        assertWithMessage("izquierda $left, derecha $right").that(left).isGreaterThan(50)
        assertWithMessage("derecha $right con una letra").that(right).isEqualTo(0)
        assertWithMessage("todo el texto al final").that(countIn(frameAt(output, 3_000_000), 0.55f, 1f, isWhite)).isGreaterThan(50)
    }
}
