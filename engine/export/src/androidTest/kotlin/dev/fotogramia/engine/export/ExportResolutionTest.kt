package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Color
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.core.testing.SyntheticMedia.describe
import dev.fotogramia.core.testing.SyntheticMedia.pixelAt
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Fase 3, bloque F (ADR-0020): el export sale al tamaño pedido con la composición intacta, porque
 * se compila con el lienzo a ese tamaño.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class ExportResolutionTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Fondo rojo, capa azul reducida arriba a la derecha y un bloque de texto blanco abajo. */
    private fun project(): Project {
        val red = SyntheticMedia.imageRef("red", SyntheticMedia.solidPng(context, "res-red", Color.RED))
        val blue = SyntheticMedia.imageRef("blue", SyntheticMedia.solidPng(context, "res-blue", Color.BLUE))
        val pip = ClipTransform(scale = AnimatedValue.of(0.5f), offsetX = AnimatedValue.of(0.25f), offsetY = AnimatedValue.of(0.25f))
        val text = TextSpec("MMMM", sizeFraction = 0.1f, color = Color.WHITE, backgroundColor = Color.WHITE)
        val below = ClipTransform(offsetY = AnimatedValue.of(-0.3f))
        return Project(
            id = "res", name = "res", canvas = Canvas(1920, 1080, 30, 1), media = listOf(red, blue),
            tracks = listOf(
                Track("main", TrackKind.VIDEO, listOf(Clip("a", "red", 0, 0, 1_000_000))),
                Track("over", TrackKind.VIDEO, listOf(Clip("o", "blue", 0, 0, 1_000_000, transform = pip))),
                Track("txt", TrackKind.TEXT, listOf(Clip("t", "", 0, 0, 1_000_000, text = text, transform = below))),
            ),
        )
    }

    private fun export(name: String, settings: ExportSettings): Pair<File, ExportOutcome> {
        val output = File(context.cacheDir, "resolution/$name.mp4")
        val started = System.nanoTime()
        val outcome = runBlocking { Media3ExportEngine(context).export(project(), output, settings) }
        Log.i("FotogramiaPoc", "$name: ${outcome.width}x${outcome.height} ${outcome.videoEncoderName} ${outcome.fileSizeBytes} bytes en ${(System.nanoTime() - started) / 1_000_000} ms")
        return output to outcome
    }

    private fun assertLayout(file: File, label: String) {
        fun check(x: Float, y: Float, what: String, test: (Int) -> Boolean) {
            val pixel = pixelAt(file, 500_000, x, y)
            assertWithMessage("$label, $what: ${describe(pixel)}").that(test(pixel)).isTrue()
        }
        check(0.75f, 0.25f, "capa") { Color.blue(it) > 180 && Color.red(it) < 80 }
        check(0.25f, 0.25f, "fondo") { Color.red(it) > 180 && Color.blue(it) < 80 }
        check(0.5f, 0.8f, "texto") { Color.red(it) > 200 && Color.green(it) > 200 && Color.blue(it) > 200 }
    }

    @Test
    fun cuatroKEnHevc() {
        val (file, outcome) = export("4k-hevc", ExportSettings(VideoCodec.HEVC, shortSide = 2160, quality = ExportQuality.HIGH))
        assertThat(outcome.width to outcome.height).isEqualTo(3840 to 2160)
        assertLayout(file, "4K")
    }

    @Test
    fun setecientosVeinteEnH264() {
        val (file, outcome) = export("720-h264", ExportSettings(VideoCodec.H264, shortSide = 720))
        assertThat(outcome.width to outcome.height).isEqualTo(1280 to 720)
        assertLayout(file, "720p")
    }
}
