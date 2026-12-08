package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.core.testing.SyntheticMedia.describe
import dev.fotogramia.core.testing.SyntheticMedia.pixelAt
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipKey
import dev.fotogramia.engine.model.ClipMask
import dev.fotogramia.engine.model.MaskShape
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Máscaras y claves de color (ADR-0014) sobre una capa, verificadas en el archivo exportado. */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class MatteExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val durationUs = 1_000_000L
    private val midUs = 500_000L

    private val isRed: (Int) -> Boolean = { Color.red(it) > 180 && Color.blue(it) < 80 && Color.green(it) < 80 }
    private val isBlue: (Int) -> Boolean = { Color.blue(it) > 180 && Color.red(it) < 80 }
    private val isWhite: (Int) -> Boolean = { Color.red(it) > 200 && Color.green(it) > 200 && Color.blue(it) > 200 }

    /** Pista principal azul y una capa encima con la máscara o la clave dada. */
    private fun export(name: String, overlay: MediaRef, mask: ClipMask?, key: ClipKey?): File {
        val blue = SyntheticMedia.imageRef("blue", SyntheticMedia.solidPng(context, "matte-blue", Color.BLUE))
        val project = Project(
            id = name,
            name = name,
            canvas = SyntheticMedia.canvas(),
            media = listOf(blue, overlay),
            tracks = listOf(
                Track("main", TrackKind.VIDEO, listOf(Clip("m", "blue", 0, 0, durationUs))),
                Track("layer", TrackKind.VIDEO, listOf(Clip("o", overlay.id, 0, 0, durationUs, mask = mask, key = key))),
            ),
        )
        val output = File(context.cacheDir, "matte/$name.mp4")
        runBlocking { Media3ExportEngine(context).export(project, output) }
        return output
    }

    private fun assertColor(file: File, x: Float, y: Float, label: String, check: (Int) -> Boolean) {
        val pixel = pixelAt(file, midUs, x, y)
        assertWithMessage("$label en ($x, $y): ${describe(pixel)}").that(check(pixel)).isTrue()
    }

    private fun red() = SyntheticMedia.imageRef("red", SyntheticMedia.solidPng(context, "matte-red", Color.RED))

    @Test
    fun elipseDejaVerElCentroDeLaCapa() {
        val file = export("elipse", red(), ClipMask(MaskShape.ELLIPSE, width = 0.5f, height = 0.5f), null)
        assertColor(file, 0.5f, 0.5f, "centro de la capa", isRed)
        assertColor(file, 0.05f, 0.08f, "esquina bajo la máscara", isBlue)
        assertColor(file, 0.73f, 0.73f, "fuera de la elipse junto a su caja", isBlue)
    }

    @Test
    fun rectanguloInvertidoYLineal() {
        val inverted = export("rect-inv", red(), ClipMask(MaskShape.RECTANGLE, width = 0.5f, height = 0.5f, inverted = true), null)
        assertColor(inverted, 0.5f, 0.5f, "hueco del rectángulo invertido", isBlue)
        assertColor(inverted, 0.05f, 0.08f, "capa alrededor", isRed)
        val linear = export("lineal", red(), ClipMask(MaskShape.LINEAR, centerY = 0.5f), null)
        assertColor(linear, 0.5f, 0.25f, "mitad superior visible", isRed)
        assertColor(linear, 0.5f, 0.75f, "mitad inferior oculta", isBlue)
    }

    @Test
    fun chromaQuitaElVerdeDeFondo() {
        val file = SyntheticMedia.splitPng(context, "matte-chroma", ClipKey.GREEN, Color.RED)
        val output = export("chroma", SyntheticMedia.imageRef("chroma", file), null, ClipKey.Chroma())
        assertColor(output, 0.25f, 0.5f, "verde quitado", isBlue)
        assertColor(output, 0.75f, 0.5f, "rojo conservado", isRed)
    }

    @Test
    fun lumaQuitaLosOscuros() {
        val file = SyntheticMedia.splitPng(context, "matte-luma", Color.BLACK, Color.WHITE)
        val output = export("luma", SyntheticMedia.imageRef("luma", file), null, ClipKey.Luma(threshold = 0.3f))
        assertColor(output, 0.25f, 0.5f, "negro quitado", isBlue)
        assertColor(output, 0.75f, 0.5f, "blanco conservado", isWhite)
    }
}
