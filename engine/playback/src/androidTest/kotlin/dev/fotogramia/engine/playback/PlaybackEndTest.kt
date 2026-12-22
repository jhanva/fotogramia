package dev.fotogramia.engine.playback

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.PixelCopy
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * El preview se detiene en la duración real del proyecto aunque el medio original sea mucho más
 * largo que el tramo usado (un video recortado de minutos a segundos) y aunque otra pista termine
 * después de la principal. Conserva el último cuadro, Play desde el final reinicia desde cero y
 * una pausa intermedia reanuda en el mismo punto.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PlaybackEndTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var scenario: ActivityScenario<PreviewHostActivity>
    private lateinit var activity: PreviewHostActivity
    private lateinit var engine: CompositionPreviewEngine

    @Before
    fun setUp() {
        scenario = ActivityScenario.launch(PreviewHostActivity::class.java)
        scenario.onActivity { activity = it }
        instrumentation.runOnMainSync {
            engine = CompositionPreviewEngine(activity)
            engine.attach(activity.surfaceView)
        }
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync { engine.release() }
        scenario.close()
    }

    /** Video largo del que solo se usa un tramo corto desde la mitad (medio original >> proyecto). */
    private fun trimmedProject(withLongerAudio: Boolean, usedUs: Long = USED_US, withOverlay: Boolean = false): Project {
        val tracks = buildList {
            add(Track("main", TrackKind.VIDEO, listOf(Clip("c", "video", 0, SOURCE_START_US, usedUs))))
            // Una segunda pista de video obliga al reproductor de dos carriles, que salta creando otro reproductor.
            if (withOverlay) add(Track("overlay", TrackKind.VIDEO, listOf(Clip("o", "video", 0, SOURCE_START_US, usedUs))))
            if (withLongerAudio) add(Track("audioTrack", TrackKind.AUDIO, listOf(Clip("a", "audio", 0, 0, AUDIO_US))))
        }
        val media = buildList {
            add(video)
            if (withLongerAudio) add(audio)
        }
        return Project(id = "fin", name = "fin", canvas = SyntheticMedia.canvas(), media = media, tracks = tracks)
    }

    private fun load(project: Project) {
        instrumentation.runOnMainSync { engine.setProject(project) }
        waitUntil("preview listo") { engine.state.value.isReady && engine.state.value.durationUs == project.durationUs }
    }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun waitUntil(what: String, timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Tiempo agotado esperando: $what (${engine.state.value})" }
            SystemClock.sleep(20)
        }
    }

    private fun playToEnd(project: Project) {
        onMain { engine.play() }
        waitUntil("reproduccion en curso") { engine.state.value.isPlaying }
        // Margen amplio sobre la duración: si el reproductor siguiera de largo, seguiría reproduciendo.
        waitUntil("fin de la reproduccion", timeoutMs = project.durationUs / 1000 + 8_000) { !engine.state.value.isPlaying }
    }

    @Test
    fun seDetieneEnLaDuracionDelProyectoRecortado() {
        val project = trimmedProject(withLongerAudio = false)
        load(project)
        playToEnd(project)
        val ended = engine.state.value
        assertThat(ended.positionUs).isAtMost(project.durationUs)
        assertThat(ended.positionUs).isAtLeast(project.durationUs - END_SLACK_US)
        // Seguía reproduciendo si la posición avanzara o el estado volviera a Play.
        SystemClock.sleep(1_000)
        assertThat(engine.state.value.isPlaying).isFalse()
        assertThat(engine.state.value.positionUs).isEqualTo(ended.positionUs)
    }

    @Test
    fun seDetieneEnLaDuracionRealIncluyendoOtrasPistas() {
        val project = trimmedProject(withLongerAudio = true)
        assertThat(project.durationUs).isEqualTo(AUDIO_US)
        load(project)
        playToEnd(project)
        val ended = engine.state.value
        assertWithMessage("El audio de la otra pista llega hasta ${project.durationUs}").that(ended.positionUs).isAtLeast(project.durationUs - END_SLACK_US)
        assertThat(ended.positionUs).isAtMost(project.durationUs)
        SystemClock.sleep(1_000)
        assertThat(engine.state.value.isPlaying).isFalse()
    }

    @Test
    fun conservaElUltimoCuadroAlTerminar() {
        val project = trimmedProject(withLongerAudio = false)
        load(project)
        playToEnd(project)
        SystemClock.sleep(SETTLE_MS)
        val pixel = centerPixel()
        assertWithMessage("Último cuadro a la vista, no negro: ${SyntheticMedia.describe(pixel)}")
            .that(abs(Color.green(pixel) - Color.green(VIDEO_COLOR)) + abs(Color.red(pixel) - Color.red(VIDEO_COLOR)) + abs(Color.blue(pixel) - Color.blue(VIDEO_COLOR)))
            .isAtMost(COLOR_TOLERANCE)
    }

    @Test
    fun playAlFinalReiniciaDesdeCero() {
        val project = trimmedProject(withLongerAudio = false)
        load(project)
        playToEnd(project)
        onMain { engine.play() }
        waitUntil("reproduccion tras el fin") { engine.state.value.isPlaying }
        assertWithMessage("Play al final no reanuda en el final").that(engine.state.value.positionUs).isLessThan(project.durationUs / 2)
        // Y vuelve a terminar solo, otra vez en la duración del proyecto.
        waitUntil("segundo fin", timeoutMs = project.durationUs / 1000 + 8_000) { !engine.state.value.isPlaying }
        assertThat(engine.state.value.positionUs).isAtLeast(project.durationUs - END_SLACK_US)
    }

    /**
     * Regresión: el motor salta al último cuadro (duración menos un cuadro) en milisegundos enteros; si
     * esa posición quedaba por debajo del umbral del final, Play reanudaba en el último cuadro en vez
     * de empezar de cero. Aquí la duración tampoco es un número entero de milisegundos.
     */
    @Test
    fun playTrasElFinalForzadoReiniciaConDuracionNoEnteraEnMilisegundos() {
        val project = trimmedProject(withLongerAudio = false, usedUs = USED_ODD_US)
        assertThat(project.durationUs % 1000).isNotEqualTo(0)
        load(project)
        playToEnd(project)
        val parked = engine.state.value.positionUs
        assertWithMessage("El cabezal queda en el último cuadro, no al inicio").that(parked).isAtLeast(project.durationUs - END_SLACK_US)
        onMain { engine.play() }
        waitUntil("reproduccion tras el fin forzado") { engine.state.value.isPlaying }
        assertWithMessage("Play tras el fin forzado empieza de cero (estaba en $parked)").that(engine.state.value.positionUs).isLessThan(project.durationUs / 2)
        waitUntil("segundo fin", timeoutMs = project.durationUs / 1000 + 8_000) { !engine.state.value.isPlaying }
        assertThat(engine.state.value.positionUs).isAtLeast(project.durationUs - END_SLACK_US)
    }

    @Test
    fun playTrasSaltarAlFinalReiniciaDesdeCero() {
        val project = trimmedProject(withLongerAudio = false)
        load(project)
        onMain { engine.seekTo(project.durationUs - 1, scrubbing = false) }
        onMain { engine.play() }
        waitUntil("reproduccion tras saltar al final") { engine.state.value.isPlaying }
        assertThat(engine.state.value.positionUs).isLessThan(project.durationUs / 2)
    }

    @Test
    fun playAlFinalReiniciaDesdeCeroConDosCarriles() {
        val project = trimmedProject(withLongerAudio = false, withOverlay = true)
        load(project)
        playToEnd(project)
        assertThat(engine.state.value.positionUs).isAtLeast(project.durationUs - END_SLACK_US)
        onMain { engine.play() }
        waitUntil("reproduccion tras el fin con dos carriles") { engine.state.value.isPlaying }
        assertWithMessage("Play al final con dos carriles no reanuda en el final").that(engine.state.value.positionUs).isLessThan(project.durationUs / 2)
    }

    @Test
    fun pausaIntermediaReanudaDondeEstaba() {
        val project = trimmedProject(withLongerAudio = true)
        load(project)
        onMain { engine.play() }
        waitUntil("pasados 600 ms") { engine.state.value.positionUs >= 600_000 }
        onMain { engine.pause() }
        waitUntil("pausa") { !engine.state.value.isPlaying }
        val paused = engine.state.value.positionUs
        assertThat(paused).isLessThan(project.durationUs - END_SLACK_US)
        SystemClock.sleep(500)
        assertThat(abs(engine.state.value.positionUs - paused)).isAtMost(50_000)
        onMain { engine.play() }
        waitUntil("reanudar") { engine.state.value.isPlaying }
        assertWithMessage("Reanuda donde pausó, no desde cero").that(engine.state.value.positionUs).isAtLeast(paused - 100_000)
        waitUntil("avance tras reanudar") { engine.state.value.positionUs >= paused + 200_000 }
    }

    private fun centerPixel(): Int {
        val view = activity.surfaceView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val thread = HandlerThread("pixel-copy").apply { start() }
        val done = CountDownLatch(1)
        var result = PixelCopy.ERROR_UNKNOWN
        PixelCopy.request(view, bitmap, { code -> result = code; done.countDown() }, Handler(thread.looper))
        done.await(5, TimeUnit.SECONDS)
        thread.quitSafely()
        check(result == PixelCopy.SUCCESS) { "PixelCopy falló: $result" }
        return bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
    }

    companion object {
        private const val SOURCE_US = 12_000_000L
        private const val SOURCE_START_US = 6_000_000L
        private const val USED_US = 1_500_000L
        private const val USED_ODD_US = 1_500_333L
        private const val AUDIO_US = 2_500_000L
        private const val END_SLACK_US = 250_000L
        private const val SETTLE_MS = 500L
        private const val COLOR_TOLERANCE = 60
        private val VIDEO_COLOR = Color.rgb(230, 40, 40)

        private lateinit var video: MediaRef
        private lateinit var audio: MediaRef

        @JvmStatic
        @BeforeClass
        fun createMedia() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val file: File = runBlocking { SyntheticMedia.solidVideo(context, "fin-video", VIDEO_COLOR, SOURCE_US) }
            video = SyntheticMedia.videoRef("video", file, SOURCE_US)
            audio = SyntheticMedia.audioRef("audio", SyntheticMedia.sineWav(context, "fin-audio", 6_000_000), 6_000_000)
        }
    }
}
