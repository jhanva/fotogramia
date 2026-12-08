package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Color
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.core.testing.SyntheticMedia.describe
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType
import dev.fotogramia.engine.rendering.TransitionMath
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * Todo el catálogo de transiciones (ADR-0014) en un solo export: cada unión usa un tipo y el
 * cuadro a mitad de la transición (a un tercio en el pixelado) se compara con [TransitionMath], la referencia en Kotlin.
 * Los clips son imágenes en cuadrantes de colores para que se note de dónde muestrea cada uno.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class TransitionCatalogExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val clipUs = 1_500_000L
    private val transitionUs = 600_000L

    // Cuadrantes: arriba izquierda, arriba derecha, abajo izquierda, abajo derecha.
    private val a = intArrayOf(Color.RED, Color.YELLOW, Color.MAGENTA, Color.WHITE)
    private val b = intArrayOf(Color.BLUE, Color.GREEN, Color.CYAN, Color.BLACK)

    private fun quadrant(colors: IntArray): (Float, Float) -> Int = { x, y ->
        colors[(if (y < 0.5f) 0 else 2) + (if (x < 0.5f) 0 else 1)]
    }

    @Test
    fun cadaTransicionCoincideConLaReferencia() {
        val mediaA = SyntheticMedia.imageRef("qa", SyntheticMedia.quadPng(context, "quad-a", a[0], a[1], a[2], a[3]))
        val mediaB = SyntheticMedia.imageRef("qb", SyntheticMedia.quadPng(context, "quad-b", b[0], b[1], b[2], b[3]))
        val types = TransitionType.entries
        val step = clipUs - transitionUs
        val clips = (0..types.size).map { i ->
            Clip(
                id = "c$i",
                mediaId = if (i % 2 == 0) "qa" else "qb",
                timelineStartUs = i * step,
                sourceStartUs = 0,
                sourceDurationUs = clipUs,
                transitionIn = if (i == 0) null else Transition(types[i - 1], transitionUs),
            )
        }
        val project = Project(
            id = "catalogo",
            name = "catalogo",
            canvas = SyntheticMedia.canvas(),
            media = listOf(mediaA, mediaB),
            tracks = listOf(Track("main", TrackKind.VIDEO, clips)),
        )
        val output = File(context.cacheDir, "catalog/catalogo.mp4")
        runBlocking { Media3ExportEngine(context).export(project, output) }

        val aspect = SyntheticMedia.WIDTH.toFloat() / SyntheticMedia.HEIGHT
        val failures = mutableListOf<String>()
        var checked = 0
        types.forEachIndexed { index, type ->
            val incomingIndex = index + 1
            val outgoing = quadrant(if (index % 2 == 0) a else b)
            val incoming = quadrant(if (incomingIndex % 2 == 0) a else b)
            // El pixelado corta justo a mitad: se mira a un tercio, que cae en un cuadro exacto.
            val progress = if (type == TransitionType.PIXELATE) 1f / 3f else 0.5f
            val timeUs = incomingIndex * step + (transitionUs * progress).toLong()
            val frame = SyntheticMedia.frameAt(output, timeUs)
            var typeChecked = 0
            for (i in 0 until 16) {
                for (j in 0 until 9) {
                    val x = (i + 0.5f) / 16f
                    val y = (j + 0.5f) / 9f
                    val expected = TransitionMath.composite(type, progress, x, y, aspect, outgoing, incoming)
                    // Solo puntos estables: el mismo color en un entorno de unos píxeles y, si el borde
                    // se mueve con el progreso, también un cuadro antes y después.
                    val nearY = if (type == TransitionType.BLINDS) NEAR_BLINDS else NEAR
                    val spatial = listOf(-NEAR to 0f, NEAR to 0f, 0f to -nearY, 0f to nearY).all { (dx, dy) ->
                        TransitionMath.composite(type, progress, x + dx, y + dy, aspect, outgoing, incoming) == expected
                    }
                    val temporal = type in CONTINUOUS || listOf(progress - FRAME_P, progress + FRAME_P).all { p ->
                        TransitionMath.composite(type, p, x, y, aspect, outgoing, incoming) == expected
                    }
                    val stable = spatial && temporal
                    if (!stable) continue
                    val actual = frame.getPixel((frame.width * x).toInt(), (frame.height * y).toInt())
                    typeChecked++
                    if (!close(expected, actual)) failures += "$type ($x, $y): esperado ${describe(expected)}, salió ${describe(actual)}"
                }
            }
            frame.recycle()
            Log.i("FotogramiaPoc", "$type: $typeChecked puntos comprobados")
            if (typeChecked < MIN_POINTS) failures += "$type: solo $typeChecked puntos estables"
            checked += typeChecked
        }
        assertWithMessage("${failures.size} fallos de $checked puntos:\n${failures.take(30).joinToString("\n")}")
            .that(failures).isEmpty()
    }

    private fun close(expected: Int, actual: Int): Boolean =
        abs(Color.red(expected) - Color.red(actual)) <= TOLERANCE &&
            abs(Color.green(expected) - Color.green(actual)) <= TOLERANCE &&
            abs(Color.blue(expected) - Color.blue(actual)) <= TOLERANCE

    private companion object {
        const val NEAR = 0.03f
        const val NEAR_BLINDS = 0.01f

        /** Progreso que avanza en un cuadro: 1/30 s de una transición de 0,6 s. */
        const val FRAME_P = 0.06f

        /** Tipos cuyo color cambia de forma continua con el progreso: los cubre la tolerancia. */
        val CONTINUOUS = setOf(TransitionType.CROSSFADE, TransitionType.DIP_BLACK, TransitionType.DIP_WHITE, TransitionType.ZOOM_OUT)
        const val TOLERANCE = 64
        const val MIN_POINTS = 20
    }
}
