package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Color
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.core.testing.SyntheticMedia.pixelAt
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.Interpolation
import dev.fotogramia.engine.model.Keyframe
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.edit.EditCommand
import dev.fotogramia.engine.model.edit.SetSpeed
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * Keyframes de la transformación en el archivo exportado (ADR-0016). Un clip blanco sobre fondo
 * negro con opacidad animada: el brillo de cada cuadro debe ser la opacidad que el modelo da en
 * ese instante, también tras cambiar la velocidad, dividir o invertir el clip.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class KeyframeExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val durationUs = 4_000_000L

    /** Video blanco de 4 s (Transformer a partir de una imagen). */
    private fun whiteVideo(): MediaRef {
        val file = File(context.cacheDir, "keyframes/white.mp4")
        if (!file.exists()) {
            val image = SyntheticMedia.imageRef("w", SyntheticMedia.solidPng(context, "keyframes-white", Color.WHITE))
            val project = Project(
                id = "white",
                name = "white",
                canvas = SyntheticMedia.canvas(),
                media = listOf(image),
                tracks = listOf(Track("main", TrackKind.VIDEO, listOf(Clip("clip", image.id, 0, 0, durationUs)))),
            )
            runBlocking { Media3ExportEngine(context).export(project, file) }
        }
        return MediaRef("v", Uri.fromFile(file).toString(), MediaKind.VIDEO, durationUs, SyntheticMedia.WIDTH, SyntheticMedia.HEIGHT)
    }

    private fun project(name: String, media: MediaRef, clip: Clip) = Project(
        id = name,
        name = name,
        canvas = SyntheticMedia.canvas(),
        media = listOf(media),
        tracks = listOf(Track("main", TrackKind.VIDEO, listOf(clip))),
    )

    private fun export(project: Project): File {
        val output = File(context.cacheDir, "keyframes/${project.id}.mp4")
        runBlocking { Media3ExportEngine(context).export(project, output) }
        return output
    }

    /** Opacidad esperada en [projectUs] según el modelo. */
    private fun Project.opacityAt(projectUs: Long): Float {
        val clip = tracks.first().clips.first { it.containsProjectTime(projectUs) }
        return clip.transform.opacity.valueAt(clip.toClipTime(projectUs)).coerceIn(0f, 1f)
    }

    private fun assertFollows(project: Project, file: File, times: List<Long>) {
        for (t in times) {
            val expected = project.opacityAt(t)
            val pixel = pixelAt(file, t, 0.5f, 0.5f)
            val measured = Color.green(pixel) / 255f
            assertWithMessage("t=$t us: brillo $measured, opacidad esperada $expected")
                .that(abs(measured - expected)).isLessThan(TOLERANCE)
        }
    }

    /** Rampa lineal de opacidad de 0 a 1 entre 0,5 s y 3,5 s de clip. */
    private val ramp = ClipTransform(
        opacity = AnimatedValue(keyframes = listOf(Keyframe(500_000, 0f), Keyframe(3_500_000, 1f))),
    )

    @Test
    fun opacidadAnimadaSigueLosKeyframes() {
        val media = whiteVideo()
        val p = project("lineal", media, Clip("c", media.id, 0, 0, durationUs, transform = ramp))
        assertFollows(p, export(p), listOf(250_000L, 1_000_000L, 2_000_000L, 3_000_000L, 3_800_000L))
    }

    @Test
    fun curvaDeEntradaSaleEnElExport() {
        val media = whiteVideo()
        val eased = ramp.withInterpolationAt(500_000, Interpolation.EaseIn)
        val p = project("entrada", media, Clip("c", media.id, 0, 0, durationUs, transform = eased))
        // A mitad de tramo la curva de entrada va muy por debajo de la lineal.
        assertFollows(p, export(p), listOf(1_250_000L, 2_000_000L, 2_750_000L))
    }

    @Test
    fun laAnimacionSigueAlContenidoConVelocidadYDivision() {
        val media = whiteVideo()
        val base = project("base", media, Clip("c", media.id, 0, 0, durationUs, transform = ramp))
        val fast = SetSpeed("c", 2.0, null, true).apply(base).copy(id = "doble")
        assertFollows(fast, export(fast), listOf(400_000L, 900_000L, 1_400_000L, 1_800_000L))
        val split = EditCommand.Split("c", 2_000_000, "d").apply(base).copy(id = "dividido")
        assertFollows(split, export(split), listOf(1_000_000L, 1_900_000L, 2_100_000L, 3_000_000L))
    }

    @Test
    fun laAnimacionNoSeInvierteConLaReversa() {
        val media = whiteVideo()
        val proxy = File(context.cacheDir, "keyframes/white-rev.mp4")
        runBlocking { ReverseProxyBuilder(context).build(Uri.parse(media.uri), proxy) }
        val reversed = media.copy(reversedUri = Uri.fromFile(proxy).toString())
        val p = project("reversa", reversed, Clip("c", media.id, 0, 0, durationUs, transform = ramp, reversed = true))
        assertFollows(p, export(p), listOf(1_000_000L, 2_000_000L, 3_000_000L))
    }

    private companion object {
        const val TOLERANCE = 0.08f
    }
}
