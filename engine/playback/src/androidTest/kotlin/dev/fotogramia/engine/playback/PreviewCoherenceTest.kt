package dev.fotogramia.engine.playback

import android.graphics.Bitmap
import android.graphics.Color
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
import dev.fotogramia.engine.export.Media3ExportEngine
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * PoC 3: lo que muestra el preview tras un salto coincide con el cuadro exportado en el mismo
 * instante. También cubre la PoC 1 (preview de una y dos secuencias, ver CompositionPreviewEngine).
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PreviewCoherenceTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun project(name: String, transitions: Boolean): Project {
        val colors = listOf(Color.rgb(230, 40, 40), Color.rgb(40, 200, 60), Color.rgb(50, 70, 230))
        val media = colors.mapIndexed { i, color ->
            val png = SyntheticMedia.solidPng(context, "$name-$i", color)
            MediaRef("m$i", android.net.Uri.fromFile(png).toString(), MediaKind.IMAGE, 0, SyntheticMedia.WIDTH, SyntheticMedia.HEIGHT)
        }
        val step = if (transitions) 1_500_000L else 2_000_000L
        val clips = media.indices.map { i ->
            Clip(
                "c$i", "m$i", timelineStartUs = i * step, sourceStartUs = 0, sourceDurationUs = 2_000_000,
                transitionIn = if (transitions && i > 0) Transition(TransitionType.CROSSFADE, 500_000) else null,
            )
        }
        return Project(id = name, name = name, canvas = Canvas(SyntheticMedia.WIDTH, SyntheticMedia.HEIGHT), media = media, tracks = listOf(Track("t", TrackKind.VIDEO, clips)))
    }

    private fun previewPixel(project: Project, positionUs: Long): Int {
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
            waitUntil("preview listo") { engine.state.value.isReady }
            // Primero un salto lejos y luego al destino: reproduce el caso que bloqueaba el grafo.
            instrumentation.runOnMainSync { engine.seekTo(project.durationUs - 100_000) }
            SystemClock.sleep(300)
            instrumentation.runOnMainSync { engine.seekTo(positionUs) }
            waitUntil("preview listo tras el salto") { engine.state.value.isReady }
            SystemClock.sleep(SETTLE_MS)
            val pixel = copyCenterPixel(activity)
            instrumentation.runOnMainSync { engine.release() }
            return pixel
        } finally {
            scenario.close()
        }
    }

    private fun copyCenterPixel(activity: PreviewHostActivity): Int {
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

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Tiempo agotado esperando: $what" }
            SystemClock.sleep(20)
        }
    }

    private fun exportedPixel(project: Project, positionUs: Long): Int {
        val output = File(context.cacheDir, "coherence/${project.id}.mp4")
        runBlocking { Media3ExportEngine(context).export(project, output) }
        return SyntheticMedia.pixelAt(output, positionUs, 0.5f, 0.5f)
    }

    private fun assertCoherent(project: Project, positionUs: Long) {
        val preview = previewPixel(project, positionUs)
        val exported = exportedPixel(project, positionUs)
        Log.i("FotogramiaPoc", "${project.id} t=$positionUs preview=${SyntheticMedia.describe(preview)} export=${SyntheticMedia.describe(exported)}")
        for ((channel, f) in listOf("rojo" to Color::red, "verde" to Color::green, "azul" to Color::blue)) {
            assertWithMessage("Canal $channel en ${project.id} a $positionUs us")
                .that(abs(f(preview) - f(exported)))
                .isAtMost(TOLERANCE)
        }
    }

    @Test
    fun unCarrilPreviewIgualAlExport() = assertCoherent(project("coherencia-1carril", transitions = false), 3_000_000)

    @Test
    fun fundidoPreviewIgualAlExport() = assertCoherent(project("coherencia-fundido", transitions = true), 1_750_000)

    private companion object {
        /** Diferencia por canal admitida: cubre la compresión del export y la conversión de color. */
        const val TOLERANCE = 16
        const val SETTLE_MS = 700L
    }
}
