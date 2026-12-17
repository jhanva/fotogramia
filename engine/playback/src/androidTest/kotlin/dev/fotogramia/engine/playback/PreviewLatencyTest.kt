package dev.fotogramia.engine.playback

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.PixelCopy
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.runBlocking
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Medición reproducible de la vista previa con videos sintéticos: latencia de una edición y de un
 * salto hasta que el visor muestra el primer cuadro correcto, con uno y dos carriles, y la memoria
 * del proceso. El cuadro se detecta copiando el centro del SurfaceView con PixelCopy cada pocos
 * milisegundos, así que el tiempo incluye decodificar, componer y presentar. Deja los números en el
 * registro con la etiqueta PERF; solo falla si el visor nunca muestra el color esperado.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PreviewLatencyTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun project(name: String, mainMedia: List<String>, overlay: Boolean): Project {
        val clips = mainMedia.mapIndexed { i, id -> Clip("c$i", id, i * CLIP_US, 0, CLIP_US) }
        val tracks = buildList {
            add(Track("main", TrackKind.VIDEO, clips))
            // Capa a pantalla completa solo al principio: con ella el compilador usa dos secuencias.
            if (overlay) add(Track("over", TrackKind.VIDEO, listOf(Clip("o", "blue", 0, 0, 1_000_000))))
        }
        return Project(id = name, name = name, canvas = SyntheticMedia.canvas(), media = media, tracks = tracks)
    }

    @Test
    fun saltoHastaPrimerCuadroUnCarril() = measureSeeks(project("salto-1", listOf("red", "green"), overlay = false), "salto 1 carril")

    @Test
    fun saltoHastaPrimerCuadroDosCarriles() = measureSeeks(project("salto-2", listOf("red", "green"), overlay = true), "salto 2 carriles")

    /** Mismos saltos con el modo de arrastre de Media3 (lo que usa el editor al arrastrar el cabezal). */
    @Test
    fun saltoArrastreUnCarril() =
        measureSeeks(project("arrastre-1", listOf("red", "green"), overlay = false), "salto arrastre 1 carril", scrubbing = true)

    @Test
    fun edicionHastaPrimerCuadroUnCarril() = measureEdits(overlay = false, "edición 1 carril")

    @Test
    fun edicionHastaPrimerCuadroDosCarriles() = measureEdits(overlay = true, "edición 2 carriles")

    /** Volver a publicar el mismo documento no recarga el reproductor (el visor sigue listo). */
    @Test
    fun mismoProyectoNoRecarga() = assertNoReload("mismo proyecto") { it.copy() }

    /** Bloquear una pista o renombrar el proyecto no cambia la composición: tampoco recarga. */
    @Test
    fun bloquearYRenombrarNoRecarga() = assertNoReload("bloquear y renombrar") { p ->
        p.copy(name = "otro nombre", tracks = p.tracks.map { it.copy(locked = true) })
    }

    private fun assertNoReload(label: String, change: (Project) -> Project) {
        val project = project("sin-cambios", listOf("red", "green"), overlay = false)
        withPreview(project) { engine, activity ->
            waitForColor(activity, RED)
            // El cuadro puede verse antes de que el reproductor publique STATE_READY: se espera a
            // que esté listo para que la comprobación solo dependa de si se recargó.
            waitUntilReady(engine)
            val times = (0 until RUNS).map {
                var ready = false
                val start = SystemClock.elapsedRealtimeNanos()
                instrumentation.runOnMainSync {
                    engine.setProject(change(project))
                    ready = engine.state.value.isReady
                }
                assertWithMessage("El reproductor se recargó").that(ready).isTrue()
                (SystemClock.elapsedRealtimeNanos() - start) / 1e6
            }
            report(label, times)
            // Tras no recargar, el visor sigue mostrando el cuadro correcto.
            waitForColor(activity, RED)
        }
    }

    /** Salta alternando entre el clip rojo (0,5 s) y el verde (2,5 s) y espera el color destino. */
    private fun measureSeeks(project: Project, label: String, scrubbing: Boolean = false) = withPreview(project) { engine, activity ->
        val targets = listOf(2_500_000L to GREEN, 500_000L to RED)
        // En dos carriles, a 0,5 s se ve la capa azul.
        val firstColor = if (project.tracks.size > 1) BLUE else RED
        waitForColor(activity, firstColor)
        val times = (0 until RUNS).map { i ->
            val (positionUs, color) = targets[i % 2]
            val expected = if (color == RED && project.tracks.size > 1) BLUE else color
            val start = SystemClock.elapsedRealtimeNanos()
            instrumentation.runOnMainSync { engine.seekTo(positionUs, scrubbing) }
            waitForColor(activity, expected)
            (SystemClock.elapsedRealtimeNanos() - start) / 1e6
        }
        report(label, times)
    }

    /** Cambia el medio del primer clip entre rojo y verde (una edición real del documento). */
    private fun measureEdits(overlay: Boolean, label: String) {
        val red = project("edicion", listOf("red", "green"), overlay)
        val green = project("edicion", listOf("green", "green"), overlay)
        withPreview(red) { engine, activity ->
            // Sobre el clip editado y fuera de la capa azul (que dura 1 s).
            instrumentation.runOnMainSync { engine.seekTo(1_500_000) }
            waitForColor(activity, RED)
            val times = (0 until RUNS).map { i ->
                val (next, color) = if (i % 2 == 0) green to GREEN else red to RED
                val start = SystemClock.elapsedRealtimeNanos()
                instrumentation.runOnMainSync { engine.setProject(next) }
                waitForColor(activity, color)
                (SystemClock.elapsedRealtimeNanos() - start) / 1e6
            }
            report(label, times)
        }
    }

    private fun withPreview(project: Project, block: (CompositionPreviewEngine, PreviewHostActivity) -> Unit) {
        val scenario = ActivityScenario.launch(PreviewHostActivity::class.java)
        try {
            lateinit var engine: CompositionPreviewEngine
            lateinit var activity: PreviewHostActivity
            scenario.onActivity { activity = it }
            instrumentation.runOnMainSync {
                engine = CompositionPreviewEngine(activity)
                engine.attach(activity.surfaceView)
                engine.setProject(project)
            }
            try {
                block(engine, activity)
                logMemory(project.id)
            } finally {
                instrumentation.runOnMainSync { engine.release() }
            }
        } finally {
            scenario.close()
        }
    }

    private fun waitUntilReady(engine: CompositionPreviewEngine) {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            if (engine.state.value.isReady) return
            SystemClock.sleep(POLL_MS)
        }
        assertWithMessage("El reproductor no quedó listo").fail()
    }

    private fun waitForColor(activity: PreviewHostActivity, expected: Int) {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        var last = 0
        while (SystemClock.elapsedRealtime() < deadline) {
            last = centerPixel(activity)
            if (close(last, expected)) return
            SystemClock.sleep(POLL_MS)
        }
        assertWithMessage("El visor no mostró ${SyntheticMedia.describe(expected)}; último ${SyntheticMedia.describe(last)}").fail()
    }

    private fun centerPixel(activity: PreviewHostActivity): Int {
        val view = activity.surfaceView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val done = CountDownLatch(1)
        var result = PixelCopy.ERROR_UNKNOWN
        PixelCopy.request(view, bitmap, { code -> result = code; done.countDown() }, copyHandler)
        done.await(2, TimeUnit.SECONDS)
        return if (result == PixelCopy.SUCCESS) bitmap.getPixel(bitmap.width / 2, bitmap.height / 2) else 0
    }

    private fun close(a: Int, b: Int) =
        abs(Color.red(a) - Color.red(b)) <= TOLERANCE && abs(Color.green(a) - Color.green(b)) <= TOLERANCE &&
            abs(Color.blue(a) - Color.blue(b)) <= TOLERANCE

    private fun report(label: String, times: List<Double>) {
        // La primera medición incluye el calentamiento del decodificador; se informa aparte.
        val warm = times.drop(1).sorted()
        Log.w(
            TAG,
            String.format(
                Locale.ROOT, "%s: n=%d p50=%.1fms p90=%.1fms max=%.1fms primera=%.1fms",
                label, warm.size, warm[warm.size / 2], warm[((warm.size - 1) * 0.9).toInt()], warm.last(), times.first(),
            ),
        )
    }

    private fun logMemory(id: String) {
        val info = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        Log.w(
            TAG,
            String.format(
                Locale.ROOT, "memoria %s: pss=%dMB java=%dMB nativa=%dMB gráficos=%dMB",
                id, info.totalPss / 1024, info.getMemoryStat("summary.java-heap").toInt() / 1024,
                info.getMemoryStat("summary.native-heap").toInt() / 1024, info.getMemoryStat("summary.graphics").toInt() / 1024,
            ),
        )
    }

    companion object {
        private const val TAG = "PERF"
        private const val CLIP_US = 2_000_000L
        private const val RUNS = 11
        private const val POLL_MS = 4L
        private const val TIMEOUT_MS = 10_000L
        private const val TOLERANCE = 40
        private val RED = Color.rgb(230, 40, 40)
        private val GREEN = Color.rgb(40, 200, 60)
        private val BLUE = Color.rgb(50, 70, 230)
        private val copyThread = HandlerThread("pixel-copy").apply { start() }
        private val copyHandler = Handler(copyThread.looper)
        private lateinit var media: List<dev.fotogramia.engine.model.MediaRef>

        @JvmStatic
        @BeforeClass
        fun createMedia() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            media = runBlocking {
                listOf("red" to RED, "green" to GREEN, "blue" to BLUE).map { (id, color) ->
                    val file: File = SyntheticMedia.solidVideo(context, "latencia-$id", color, 3_000_000)
                    SyntheticMedia.videoRef(id, file, 3_000_000)
                }
            }
        }
    }
}
