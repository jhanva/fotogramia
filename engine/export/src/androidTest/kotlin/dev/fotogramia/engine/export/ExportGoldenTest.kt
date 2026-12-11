package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.fotogramia.core.testing.Golden
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.EffectInstance
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType
import dev.fotogramia.engine.model.EffectCatalog
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Regresión visual del export (Fase 5, bloque E): un proyecto de muestra con imágenes, efecto,
 * transición y texto se exporta y algunos cuadros se comparan con sus referencias. La tolerancia
 * es mayor que en pantallas porque el códec cambia algunos valores entre codificaciones.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class ExportGoldenTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun proyectoDeMuestra() {
        val quad = SyntheticMedia.imageRef(
            "quad", SyntheticMedia.quadPng(context, "golden-quad", Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW),
        )
        val split = SyntheticMedia.imageRef("split", SyntheticMedia.splitPng(context, "golden-split", Color.MAGENTA, Color.CYAN))
        val vignette = EffectInstance(EffectCatalog.VIGNETTE, mapOf("amount" to AnimatedValue.of(0.8f), "softness" to AnimatedValue.of(0.5f)))
        val project = Project(
            id = "golden", name = "golden", canvas = SyntheticMedia.canvas(), media = listOf(quad, split),
            tracks = listOf(
                Track(
                    "main", TrackKind.VIDEO,
                    listOf(
                        Clip("a", "quad", 0, 0, 2_000_000, effects = listOf(vignette)),
                        Clip("b", "split", 1_000_000, 0, 3_000_000, transitionIn = Transition(TransitionType.WIPE_LEFT, 1_000_000)),
                    ),
                ),
                Track(
                    "txt", TrackKind.TEXT,
                    listOf(Clip("t", "", 500_000, 0, 3_000_000, text = TextSpec("Fotogramia", bold = true, sizeFraction = 0.12f, color = Color.WHITE, backgroundColor = Color.BLACK))),
                ),
            ),
        )
        val output = File(context.cacheDir, "golden/muestra.mp4").apply { parentFile!!.mkdirs() }
        runBlocking { Media3ExportEngine(context).export(project, output) }
        for (timeUs in listOf(250_000L, 750_000L, 1_500_000L, 2_500_000L, 3_750_000L)) {
            Golden.check("export-muestra-${timeUs / 1000}ms", SyntheticMedia.frameAt(output, timeUs), maxChannelDiff = 24, maxBadFraction = 0.01)
        }
    }
}
