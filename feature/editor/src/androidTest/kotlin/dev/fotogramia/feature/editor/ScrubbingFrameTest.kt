package dev.fotogramia.feature.editor

import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fotogramia.core.designsystem.FotogramiaRoot
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.core.media.WaveformCache
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.playback.PlaybackState
import java.util.Collections
import java.util.Locale
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Medición del arrastre de la línea de tiempo (Fase 6, bloque G; ADR-0023): fotogramas de la
 * interfaz mientras se arrastra con eventos reales sobre una actividad normal (sin el reloj de
 * prueba de Compose). Los medios no existen, así que mide el costo de la interfaz y no el de
 * decodificar video, que la Fase 6 no tocó. No falla por tiempos: deja los números en el registro
 * con la etiqueta SCRUB.
 */
@RunWith(AndroidJUnit4::class)
class ScrubbingFrameTest {

    private val project = Project(
        id = "p", name = "Medición", canvas = Canvas(1080, 1920),
        media = listOf(
            MediaRef("v", "file:///no-existe/video.mp4", MediaKind.VIDEO, 3_000_000, 1920, 1080, hasAudio = true),
            MediaRef("a", "file:///no-existe/musica.m4a", MediaKind.AUDIO, 90_000_000, hasAudio = true),
        ),
        tracks = listOf(
            Track("main", TrackKind.VIDEO, List(30) { Clip("c$it", "v", it * 3_000_000L, 0, 3_000_000) }),
            Track("txt", TrackKind.TEXT, List(15) { Clip("t$it", "", it * 6_000_000L, 0, 2_000_000, text = TextSpec("Texto $it")) }),
            Track("music", TrackKind.AUDIO, listOf(Clip("m", "a", 0, 0, 90_000_000))),
        ),
    )

    @Test
    fun arrastrarLaLineaDeTiempo() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val playback = mutableStateOf(PlaybackState(positionUs = 45_000_000, durationUs = 90_000_000, isReady = true))
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var window: Window
            scenario.onActivity { activity ->
                window = activity.window
                activity.setContent {
                    FotogramiaRoot {
                        EditorScreen(
                            state = EditorUiState(project = project, canUndo = true, missingMediaIds = setOf("v", "a")),
                            playback = playback,
                            thumbnails = ThumbnailCache(context), waveforms = WaveformCache(context),
                            onBack = {}, onExport = {}, onAddMedia = {}, onAddOverlay = {}, onAddAudio = {}, onRelink = {},
                            actions = noopActions(),
                        )
                    }
                }
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            SystemClock.sleep(500)

            // Centro de la pista principal, en coordenadas de pantalla.
            var x = 0f
            var y = 0f
            var width = 0f
            scenario.onActivity { activity ->
                val root = findRoot(activity.window.decorView) ?: error("Sin raíz de Compose")
                val node = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).first {
                    it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Línea de tiempo") == true
                }
                val bounds = node.boundsInWindow
                val location = IntArray(2)
                activity.window.decorView.getLocationOnScreen(location)
                x = location[0] + bounds.left
                width = bounds.width
                y = location[1] + bounds.top + 76 * activity.resources.displayMetrics.density
            }

            val frames = Collections.synchronizedList(mutableListOf<Long>())
            val thread = HandlerThread("fotogramas").apply { start() }
            val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
                if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 0L) frames += metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            }
            scenario.onActivity { window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper)) }

            drag(x + width * 0.85f, x + width * 0.15f, y, passes = 6)

            SystemClock.sleep(300)
            scenario.onActivity { window.removeOnFrameMetricsAvailableListener(listener) }
            thread.quitSafely()
            report(frames.toList())
        }
    }

    /** Arrastre de ida y vuelta entre [from] y [to] con eventos cada 8 ms (pantalla de 120 Hz). */
    private fun drag(from: Float, to: Float, y: Float, passes: Int) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int, px: Float) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, px, y, 0)
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, from)
        val steps = 90
        var current = from
        repeat(passes) { pass ->
            val (a, b) = if (pass % 2 == 0) from to to else to to from
            for (i in 1..steps) {
                current = a + (b - a) * i / steps
                send(MotionEvent.ACTION_MOVE, current)
                SystemClock.sleep(8)
            }
        }
        send(MotionEvent.ACTION_UP, current)
    }

    private fun report(frames: List<Long>) {
        val ms = frames.map { it / 1_000_000.0 }.sorted()
        fun percentile(p: Double) = if (ms.isEmpty()) 0.0 else ms[((ms.size - 1) * p).toInt()]
        val over120 = ms.count { it > 1000.0 / 120 }
        val over60 = ms.count { it > 1000.0 / 60 }
        Log.w(
            "SCRUB",
            String.format(
                Locale.ROOT,
                "cuadros=%d p50=%.2fms p90=%.2fms p99=%.2fms max=%.2fms >8.3ms=%d (%.1f%%) >16.7ms=%d (%.1f%%)",
                ms.size, percentile(0.5), percentile(0.9), percentile(0.99), ms.lastOrNull() ?: 0.0,
                over120, 100.0 * over120 / ms.size.coerceAtLeast(1), over60, 100.0 * over60 / ms.size.coerceAtLeast(1),
            ),
        )
    }

    private fun findRoot(view: View): RootForTest? {
        if (view is RootForTest) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findRoot(view.getChildAt(i))?.let { return it }
        return null
    }
}
