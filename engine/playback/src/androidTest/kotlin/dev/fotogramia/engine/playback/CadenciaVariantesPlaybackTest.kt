package dev.fotogramia.engine.playback

import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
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
import dev.fotogramia.engine.timeline.CadenceEffect
import dev.fotogramia.engine.timeline.CadenceStrategy
import dev.fotogramia.engine.timeline.CompositionCompiler
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Comparación A/B de la cadencia de la vista previa, parte de corrección (no de fluidez): cada variante
 * de [CadenceStrategy] llega al final de siete cortes de una fuente de 60 cuadros a 2,5x en un lienzo de
 * 30 (el escenario donde la cadencia se detenía en 4335 ms) sin que el motor tenga que volver a la
 * variante verificada, y la composición de cada variante lleva lo que se espera: la frecuencia del
 * limitador de Media3 en cada elemento y el efecto de cadencia donde corresponde. El export no cambia: con
 * `realtime = false` ninguna variante toca la composición.
 *
 * La fluidez (cuadros por segundo, pausas, arranque) la mide `FluidezPlaybackTest` con la misma variante
 * elegida desde [CadenciaVarianteListener].
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class CadenciaVariantesPlaybackTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private var scenario: ActivityScenario<PreviewHostActivity>? = null
    private var engine: CompositionPreviewEngine? = null
    private var previousProperty: String? = null

    @Before
    fun setUp() {
        previousProperty = System.getProperty(CadenceStrategy.PROPERTY)
    }

    @After
    fun tearDown() {
        engine?.let { instrumentation.runOnMainSync { it.release() } }
        scenario?.close()
        if (previousProperty == null) System.clearProperty(CadenceStrategy.PROPERTY) else System.setProperty(CadenceStrategy.PROPERTY, previousProperty!!)
    }

    private fun source(): MediaRef {
        val file = File(context.cacheDir, "synthetic/cadencia-variantes-60.mp4")
        if (!file.exists() || file.length() == 0L) {
            runBlocking { SyntheticMedia.solidVideo(context, "cadencia-variantes-60", Color.rgb(40, 140, 200), SOURCE_US, frameRate = 60) }
        }
        return MediaRef(
            "src", Uri.fromFile(file).toString(), MediaKind.VIDEO, SOURCE_US, SyntheticMedia.WIDTH, SyntheticMedia.HEIGHT,
            frameRateNum = 60, frameRateDen = 1,
        )
    }

    private fun project(cuts: Int): Project {
        val clips = (0 until cuts).map { i -> Clip("cut$i", "src", i * CUT_TIMELINE_US, i * CUT_STRIDE_US, CUT_SOURCE_US, speed = 2.5) }
        return Project(
            id = "cadencia-variantes", name = "cadencia-variantes", canvas = SyntheticMedia.canvas(frameRate = 30),
            media = listOf(source()), tracks = listOf(Track("main", TrackKind.VIDEO, clips)),
        )
    }

    private fun cadenceEffects(composition: Composition): List<CadenceEffect> =
        composition.effects.videoEffects.filterIsInstance<CadenceEffect>()

    private fun itemFrameRates(composition: Composition): List<Int> =
        composition.sequences.flatMap { it.editedMediaItems }.map { it.frameRate }

    @Test
    fun laCompilacionDeCadaVarianteLlevaLoEsperado() {
        val project = project(cuts = 7)
        assertThat(FrameRates.needsCadence(project)).isTrue()

        val effect = CompositionCompiler.compile(project, realtime = true, cadence = CadenceStrategy.EFFECT).composition
        assertThat(itemFrameRates(effect)).containsExactlyElementsIn(List(7) { C.RATE_UNSET_INT })
        assertThat(cadenceEffects(effect)).hasSize(1)

        val both = CompositionCompiler.compile(project, realtime = true, cadence = CadenceStrategy.EARLY_AND_EFFECT).composition
        assertThat(itemFrameRates(both)).containsExactlyElementsIn(List(7) { 30 })
        assertThat(cadenceEffects(both)).hasSize(1)

        val early = CompositionCompiler.compile(project, realtime = true, cadence = CadenceStrategy.EARLY_ONLY).composition
        assertThat(itemFrameRates(early)).containsExactlyElementsIn(List(7) { 30 })
        assertThat(cadenceEffects(early)).isEmpty()
    }

    @Test
    fun elExportNoCambiaConNingunaVariante() {
        val project = project(cuts = 7)
        val reference = CompositionCompiler.compile(project, realtime = false, cadence = CadenceStrategy.EFFECT).composition
        for (strategy in CadenceStrategy.values()) {
            val exported = CompositionCompiler.compile(project, realtime = false, cadence = strategy).composition
            assertThat(itemFrameRates(exported)).isEqualTo(itemFrameRates(reference))
            assertThat(itemFrameRates(exported)).containsExactlyElementsIn(List(7) { C.RATE_UNSET_INT })
            assertThat(cadenceEffects(exported)).hasSize(1)
            // Sin finales de flujo: son solo de la vista previa (ver CadenceFilter).
            assertThat(cadenceEffects(exported).single().streamEndsUs).isEmpty()
        }
    }

    @Test
    fun conLaVarianteActualLaPropiedadVacia() {
        System.clearProperty(CadenceStrategy.PROPERTY)
        val composition = CompositionCompiler.compile(project(cuts = 3), realtime = true).composition
        assertThat(itemFrameRates(composition)).containsExactlyElementsIn(List(3) { C.RATE_UNSET_INT })
    }

    private fun playsToEnd(strategy: CadenceStrategy) {
        System.setProperty(CadenceStrategy.PROPERTY, strategy.id)
        val project = project(cuts = 7)
        scenario = ActivityScenario.launch(PreviewHostActivity::class.java)
        lateinit var host: PreviewHostActivity
        scenario!!.onActivity { host = it }
        instrumentation.runOnMainSync {
            engine = CompositionPreviewEngine(host).also { it.attach(host.surfaceView) }
        }
        val engine = engine!!
        instrumentation.runOnMainSync { engine.setProject(project) }
        assertThat(engine.cadenceInUse).isEqualTo(strategy)
        wait(engine, "preview listo", 20_000) { engine.state.value.isReady && engine.state.value.durationUs == project.durationUs }
        val startedAt = SystemClock.elapsedRealtime()
        instrumentation.runOnMainSync { engine.play() }
        wait(engine, "reproducción en curso", 5_000) { engine.state.value.isPlaying }
        val frameUs = project.canvas.frameDurationUs
        wait(engine, "fin de la reproducción", project.durationUs / 1000 * 3 + 8_000) {
            val state = engine.state.value
            !state.isPlaying && state.positionUs >= project.durationUs - 3 * frameUs
        }
        Log.i(TAG, "CADENCIA_VARIANTE ${strategy.id}: ${SystemClock.elapsedRealtime() - startedAt} ms de ${project.durationUs / 1000} ms de proyecto")
        // Si el motor tuvo que volver a la variante verificada, esta variante se congeló y la prueba no vale.
        assertThat(engine.cadenceFellBack).isFalse()
    }

    @Test
    fun laVarianteActualLlegaAlFinalDeSieteCortes() = playsToEnd(CadenceStrategy.EFFECT)

    @Test
    fun laVarianteConLimitadorYEfectoLlegaAlFinalDeSieteCortes() = playsToEnd(CadenceStrategy.EARLY_AND_EFFECT)

    @Test
    fun laVarianteDeSoloLimitadorLlegaAlFinalDeSieteCortes() = playsToEnd(CadenceStrategy.EARLY_ONLY)

    private fun wait(engine: CompositionPreviewEngine, what: String, timeoutMs: Long, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (!condition()) {
            if (SystemClock.elapsedRealtime() >= deadline) {
                val detail = "Tiempo agotado esperando: $what (${engine.state.value}, variante=${engine.cadenceInUse.id}, respaldo=${engine.cadenceFellBack})"
                Log.w(TAG, detail)
                throw AssertionError(detail)
            }
            SystemClock.sleep(20)
        }
    }

    private companion object {
        const val TAG = "CadenciaVariantes"
        const val SOURCE_US = 21_000_000L
        const val CUT_SOURCE_US = 2_500_000L
        const val CUT_STRIDE_US = 3_000_000L
        const val CUT_TIMELINE_US = 1_000_000L
    }
}
