package dev.fotogramia.engine.playback

import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.FrameRates
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * La vista previa de varios cortes de una fuente de 60 cuadros por segundo a 2,5x en un lienzo de 30
 * llega al final. Con el control de cadencia el reproductor se quedaba parado, informando que
 * reproduce y está listo, en el límite entre el segundo y el tercer corte (4335 ms en el S23 con
 * `FluidezPlaybackTest`): el último cuadro de cada corte se descartaba, el reproductor no veía salir
 * un cuadro que cerrara el flujo y no liberaba el decodificador para el elemento siguiente (ver
 * `CadenceFilter`). Los cortes son de un segundo, como en `CadenceExportTest`, con una fuente
 * sintética de color sólido: no mide fluidez, solo que la reproducción no se detiene.
 *
 * El caso de control declara la fuente a 12 cuadros por segundo (12 x 2,5 = 30, sin pasar del lienzo):
 * no monta el control de cadencia y reproduce la misma composición con los mismos decodificadores.
 * Si una prueba falla, el mensaje incluye el estado del motor y las trazas de los hilos del reproductor
 * para ver dónde espera.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class CadenceStreamEndPlaybackTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var scenario: ActivityScenario<PreviewHostActivity>
    private lateinit var engine: CompositionPreviewEngine

    @Before
    fun setUp() {
        scenario = ActivityScenario.launch(PreviewHostActivity::class.java)
        // onActivity ya corre en el hilo principal: runOnMainSync desde ahí lanza una excepción.
        var activity: PreviewHostActivity? = null
        scenario.onActivity { activity = it }
        instrumentation.runOnMainSync {
            engine = CompositionPreviewEngine(activity!!)
            engine.attach(activity!!.surfaceView)
        }
    }

    @After
    fun tearDown() {
        if (::engine.isInitialized) instrumentation.runOnMainSync { engine.release() }
        scenario.close()
    }

    /** Fuente de color sólido a 60 cuadros por segundo; [declaredFps] es la frecuencia que el proyecto cree que tiene. */
    private fun source(declaredFps: Int): MediaRef {
        val file = File(context.cacheDir, "synthetic/cadence-end-60.mp4")
        if (!file.exists() || file.length() == 0L) {
            runBlocking { SyntheticMedia.solidVideo(context, "cadence-end-60", Color.rgb(200, 60, 40), SOURCE_US, frameRate = 60) }
        }
        return MediaRef(
            "src", Uri.fromFile(file).toString(), MediaKind.VIDEO, SOURCE_US, SyntheticMedia.WIDTH, SyntheticMedia.HEIGHT,
            frameRateNum = declaredFps, frameRateDen = 1,
        )
    }

    private fun project(media: MediaRef, cuts: Int): Project {
        val clips = (0 until cuts).map { i -> Clip("cut$i", "src", i * CUT_TIMELINE_US, i * CUT_STRIDE_US, CUT_SOURCE_US, speed = 2.5) }
        return Project(
            id = "cadence-end", name = "cadence-end", canvas = SyntheticMedia.canvas(frameRate = 30),
            media = listOf(media), tracks = listOf(Track("main", TrackKind.VIDEO, clips)),
        )
    }

    /** Carga el proyecto, lo reproduce desde cero y devuelve cuánto tardó en terminar; falla con el estado si se detiene. */
    private fun playToEnd(project: Project) {
        instrumentation.runOnMainSync { engine.setProject(project) }
        wait("preview listo", 20_000) { engine.state.value.isReady && engine.state.value.durationUs == project.durationUs }
        instrumentation.runOnMainSync { engine.play() }
        wait("reproducción en curso", 5_000) { engine.state.value.isPlaying }
        val frameUs = project.canvas.frameDurationUs
        // Tres veces la duración y un margen: una reproducción en tiempo real termina en la duración.
        wait("fin de la reproducción", project.durationUs / 1000 * 3 + 8_000) {
            val state = engine.state.value
            !state.isPlaying && state.positionUs >= project.durationUs - 3 * frameUs
        }
    }

    private fun wait(what: String, timeoutMs: Long, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (!condition()) {
            if (SystemClock.elapsedRealtime() >= deadline) {
                val detail = "Tiempo agotado esperando: $what (${engine.state.value})\n${playerThreads()}"
                Log.w(TAG, detail)
                throw AssertionError(detail)
            }
            SystemClock.sleep(20)
        }
    }

    /** Trazas de los hilos de Media3 (reproducción, cuadros, carga) para ver dónde queda esperando. */
    private fun playerThreads(): String = Thread.getAllStackTraces().entries
        .filter { (thread, _) -> thread.name.startsWith("ExoPlayer") || thread.name.startsWith("Transformer") || thread.name.contains("Compos") }
        .joinToString("\n") { (thread, stack) ->
            "hilo ${thread.name} (${thread.state}):\n" + stack.take(STACK_LINES).joinToString("\n") { "    at $it" }
        }

    @Test
    fun cuatroCortesA2_5xConCadenciaLlegaAlFinal() {
        val project = project(source(declaredFps = 60), cuts = 4)
        assertThat(FrameRates.needsCadence(project)).isTrue()
        playToEnd(project)
    }

    @Test
    fun cincoCortesA2_5xConCadenciaLlegaAlFinal() {
        val project = project(source(declaredFps = 60), cuts = 5)
        assertThat(FrameRates.needsCadence(project)).isTrue()
        playToEnd(project)
    }

    /** Control: la misma composición sin control de cadencia. */
    @Test
    fun cincoCortesA2_5xSinCadenciaLlegaAlFinal() {
        val project = project(source(declaredFps = 12), cuts = 5)
        assertThat(FrameRates.needsCadence(project)).isFalse()
        playToEnd(project)
    }

    private companion object {
        const val TAG = "CadenceStreamEnd"
        const val STACK_LINES = 14
        const val SOURCE_US = 18_000_000L
        const val CUT_SOURCE_US = 2_500_000L
        const val CUT_STRIDE_US = 3_000_000L
        const val CUT_TIMELINE_US = 1_000_000L
    }
}
