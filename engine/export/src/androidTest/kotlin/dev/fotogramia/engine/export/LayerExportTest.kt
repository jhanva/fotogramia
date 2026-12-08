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
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Background
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.CropRect
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Fase 2 (ADR-0013): capas, transformaciones, fondos, texto y audio verificados en el archivo
 * exportado. Coordenadas de píxel relativas con y hacia abajo; en el modelo y va hacia arriba.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class LayerExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun image(id: String, color: Int, width: Int = SyntheticMedia.WIDTH, height: Int = SyntheticMedia.HEIGHT): MediaRef =
        SyntheticMedia.imageRef(id, SyntheticMedia.solidPng(context, "layer-$id", color, width, height), width, height)

    private fun project(
        name: String,
        media: List<MediaRef>,
        tracks: List<Track>,
        background: Background = Background.DEFAULT,
    ) = Project(id = name, name = name, canvas = SyntheticMedia.canvas(), media = media, tracks = tracks, background = background)

    private fun export(project: Project): File {
        val output = File(context.cacheDir, "layers/${project.id}.mp4")
        runBlocking { Media3ExportEngine(context).export(project, output) }
        return output
    }

    private fun assertColor(file: File, timeUs: Long, x: Float, y: Float, label: String, check: (Int) -> Boolean) {
        val pixel = pixelAt(file, timeUs, x, y)
        assertWithMessage("$label en ($x, $y) t=$timeUs: ${describe(pixel)}").that(check(pixel)).isTrue()
    }

    private val isRed: (Int) -> Boolean = { Color.red(it) > 180 && Color.blue(it) < 80 && Color.green(it) < 80 }
    private val isBlue: (Int) -> Boolean = { Color.blue(it) > 180 && Color.red(it) < 80 }
    private val isGreen: (Int) -> Boolean = { Color.green(it) > 160 && Color.red(it) < 80 && Color.blue(it) < 80 }
    private val isWhite: (Int) -> Boolean = { Color.red(it) > 200 && Color.green(it) > 200 && Color.blue(it) > 200 }
    private val isBlack: (Int) -> Boolean = { Color.red(it) < 40 && Color.green(it) < 40 && Color.blue(it) < 40 }

    @Test
    fun superposicionReducidaDejaVerLaPrincipal() {
        val pip = ClipTransform(scale = AnimatedValue.of(0.5f), offsetX = AnimatedValue.of(0.25f), offsetY = AnimatedValue.of(0.25f))
        val output = export(
            project(
                "pip",
                listOf(image("red", Color.RED), image("blue", Color.BLUE)),
                listOf(
                    Track("main", TrackKind.VIDEO, listOf(Clip("a", "red", 0, 0, 3_000_000))),
                    Track("over", TrackKind.VIDEO, listOf(Clip("o", "blue", 1_000_000, 0, 1_500_000, transform = pip))),
                ),
            ),
        )
        assertColor(output, 1_500_000, 0.75f, 0.25f, "superposición", isBlue)
        assertColor(output, 1_500_000, 0.25f, 0.75f, "principal fuera de la superposición", isRed)
        assertColor(output, 500_000, 0.75f, 0.25f, "antes de la superposición", isRed)
        assertColor(output, 2_800_000, 0.75f, 0.25f, "después de la superposición", isRed)
    }

    @Test
    fun opacidadMezclaConLaCapaDeDebajo() {
        val half = ClipTransform(opacity = AnimatedValue.of(0.5f))
        val output = export(
            project(
                "opacity",
                listOf(image("red", Color.RED), image("blue", Color.BLUE)),
                listOf(
                    Track("main", TrackKind.VIDEO, listOf(Clip("a", "red", 0, 0, 2_000_000))),
                    Track("over", TrackKind.VIDEO, listOf(Clip("o", "blue", 0, 0, 2_000_000, transform = half))),
                ),
            ),
        )
        assertColor(output, 1_000_000, 0.5f, 0.5f, "mezcla") { Color.red(it) in 70..190 && Color.blue(it) in 70..190 }
    }

    @Test
    fun recorteYVolteoDeLaFuente() {
        val split = SyntheticMedia.imageRef("split", SyntheticMedia.splitPng(context, "layer-split", Color.GREEN, Color.BLUE))
        val cropLeft = ClipTransform(crop = CropRect(right = 0.5f))
        val flipped = ClipTransform(flipHorizontal = true)
        val cropped = export(project("crop", listOf(split), listOf(Track("main", TrackKind.VIDEO, listOf(Clip("a", "split", 0, 0, 1_000_000, transform = cropLeft))))))
        assertColor(cropped, 500_000, 0.5f, 0.5f, "centro recortado", isGreen)
        assertColor(cropped, 500_000, 0.03f, 0.5f, "barra lateral", isBlack)
        val mirror = export(project("flip", listOf(split), listOf(Track("main", TrackKind.VIDEO, listOf(Clip("a", "split", 0, 0, 1_000_000, transform = flipped))))))
        assertColor(mirror, 500_000, 0.2f, 0.5f, "izquierda volteada", isBlue)
        assertColor(mirror, 500_000, 0.8f, 0.5f, "derecha volteada", isGreen)
    }

    @Test
    fun fondoSolidoYDegradadoEnLasBarras() {
        val square = image("square", Color.RED, width = 360, height = 360)
        val tracks = listOf(Track("main", TrackKind.VIDEO, listOf(Clip("a", "square", 0, 0, 1_000_000))))
        val solid = export(project("solid", listOf(square), tracks, Background.Solid(Color.WHITE)))
        assertColor(solid, 500_000, 0.05f, 0.5f, "barra con fondo sólido", isWhite)
        assertColor(solid, 500_000, 0.5f, 0.5f, "clip", isRed)
        val gradient = export(project("gradient", listOf(square), tracks, Background.Gradient(Color.GREEN, Color.BLUE, 0f)))
        assertColor(gradient, 500_000, 0.02f, 0.5f, "inicio del degradado", isGreen)
        assertColor(gradient, 500_000, 0.98f, 0.5f, "fin del degradado", isBlue)
    }

    @Test
    fun fondoDesenfocadoCubreLasBarras() {
        val square = image("square-blur", Color.RED, width = 360, height = 360)
        val output = export(
            project(
                "blur",
                listOf(square),
                listOf(Track("main", TrackKind.VIDEO, listOf(Clip("a", "square-blur", 0, 0, 1_000_000)))),
                Background.Blur(20f),
            ),
        )
        assertColor(output, 500_000, 0.05f, 0.5f, "barra desenfocada", isRed)
    }

    @Test
    fun textoApareceSoloEnSuIntervalo() {
        val spec = TextSpec("MMMM", bold = true, sizeFraction = 0.3f, color = Color.WHITE, backgroundColor = Color.BLUE)
        val output = export(
            project(
                "text",
                listOf(image("green", Color.GREEN)),
                listOf(
                    Track("main", TrackKind.VIDEO, listOf(Clip("a", "green", 0, 0, 3_000_000))),
                    Track("txt", TrackKind.TEXT, listOf(Clip("t", "", 1_000_000, 0, 1_000_000, text = spec))),
                ),
            ),
        )
        assertColor(output, 500_000, 0.5f, 0.5f, "antes del texto", isGreen)
        assertColor(output, 1_500_000, 0.5f, 0.5f, "texto o su caja") { isWhite(it) || isBlue(it) }
        assertColor(output, 2_500_000, 0.5f, 0.5f, "después del texto", isGreen)
    }

    /**
     * El clip de audio empieza en 0,5 s de la timeline y en 1 s de la fuente, con fundido de entrada
     * de 1 s: confirma la base de tiempos de los procesadores de audio (MixerProcessors.kt).
     */
    @Test
    fun pistaDeAudioConVolumenYFundido() {
        val wav = SyntheticMedia.audioRef("tone", SyntheticMedia.sineWav(context, "tone", 6_000_000), 6_000_000)
        val output = export(
            project(
                "audio",
                listOf(image("red", Color.RED), wav),
                listOf(
                    Track("main", TrackKind.VIDEO, listOf(Clip("a", "red", 0, 0, 4_000_000))),
                    Track(
                        "au", TrackKind.AUDIO,
                        listOf(Clip("s", "tone", 500_000, 1_000_000, 3_000_000, volume = AnimatedValue.of(0.5f), fadeInUs = 1_000_000)),
                    ),
                ),
            ),
        )
        val silence = SyntheticMedia.audioRms(output, 100_000, 400_000)
        val fading = SyntheticMedia.audioRms(output, 600_000, 800_000)
        val full = SyntheticMedia.audioRms(output, 2_000_000, 3_000_000)
        val reference = 0.5 * 0.5 / Math.sqrt(2.0)
        assertWithMessage("silencio=$silence fundido=$fading pleno=$full").that(silence).isLessThan(0.02)
        assertWithMessage("silencio=$silence fundido=$fading pleno=$full").that(full).isWithin(reference * 0.3).of(reference)
        // De 0,6 a 0,8 s el clip va por 0,1 a 0,3 s de su fundido: ganancia media 0,2 del pleno.
        assertWithMessage("silencio=$silence fundido=$fading pleno=$full").that(fading).isWithin(full * 0.1).of(full * 0.2)
        val tail = SyntheticMedia.audioRms(output, 3_600_000, 3_900_000)
        assertWithMessage("después del clip=$tail").that(tail).isLessThan(0.02)
    }

    /** Todas las capas a la vez: fundido en la principal, superposición girada, texto, audio y fondo desenfocado. */
    @Test
    fun proyectoCompletoSeExporta() {
        val wav = SyntheticMedia.audioRef("tone-full", SyntheticMedia.sineWav(context, "tone-full", 10_000_000), 10_000_000)
        val tilted = ClipTransform(
            scale = AnimatedValue.of(0.4f), offsetX = AnimatedValue.of(0.2f), offsetY = AnimatedValue.of(0.3f),
            rotationDegrees = AnimatedValue.of(15f),
        )
        val project = Project(
            id = "full", name = "full", canvas = dev.fotogramia.engine.model.Canvas(360, 640),
            media = listOf(image("red", Color.RED), image("blue", Color.BLUE), image("white", Color.WHITE, 240, 240), wav),
            tracks = listOf(
                Track(
                    "main", TrackKind.VIDEO,
                    listOf(
                        Clip("c1", "red", 0, 0, 6_000_000),
                        Clip("c2", "blue", 5_000_000, 0, 4_000_000, transitionIn = dev.fotogramia.engine.model.Transition(dev.fotogramia.engine.model.TransitionType.CROSSFADE, 1_000_000)),
                    ),
                ),
                Track("over", TrackKind.VIDEO, listOf(Clip("o1", "white", 1_000_000, 0, 4_000_000, transform = tilted))),
                Track("txt", TrackKind.TEXT, listOf(Clip("t1", "", 500_000, 0, 3_500_000, text = TextSpec("Fase 2", bold = true, strokeWidth = 0.08f, shadow = true)))),
                Track("au", TrackKind.AUDIO, listOf(Clip("a1", "tone-full", 0, 0, 8_000_000, volume = AnimatedValue.of(0.8f), fadeInUs = 1_000_000, fadeOutUs = 2_000_000))),
            ),
            background = Background.Blur(24f),
        )
        val output = export(project)
        assertColor(output, 3_000_000, 0.5f, 0.95f, "principal", isRed)
        assertColor(output, 8_000_000, 0.5f, 0.95f, "segundo clip", isBlue)
    }
}
