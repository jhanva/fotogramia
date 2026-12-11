package dev.fotogramia.engine.playback

import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.PersonMatte
import dev.fotogramia.engine.model.PersonMatteMode
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.export.Media3ExportEngine
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import kotlinx.coroutines.runBlocking
import android.net.Uri
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cuadros por segundo de la vista previa con recorte de persona (Fase 5, bloque C), según el
 * diagnóstico que registra el propio efecto en modo de tiempo real.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PersonPreviewFpsTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun recorteDePersonaEnVistaPrevia() {
        val durationUs = 8_000_000L
        val file = verticalVideo(durationUs)
        val media = MediaRef("v", Uri.fromFile(file).toString(), MediaKind.VIDEO, durationUs, 1080, 1920)
        val clip = Clip("c", "v", 0, 0, durationUs, person = PersonMatte(PersonMatteMode.BLUR))
        val project = Project(
            id = "fps", name = "fps", canvas = Canvas(1080, 1920),
            media = listOf(media), tracks = listOf(Track("t", TrackKind.VIDEO, listOf(clip))),
        )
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
            val deadline = SystemClock.elapsedRealtime() + 10_000
            while (!engine.state.value.isReady) {
                check(SystemClock.elapsedRealtime() < deadline) { "El preview no quedó listo" }
                SystemClock.sleep(20)
            }
            shell("logcat -c")
            instrumentation.runOnMainSync { engine.play() }
            SystemClock.sleep(PLAY_MS)
            instrumentation.runOnMainSync { engine.release() }
            // El efecto registra cada 2 s los cuadros dibujados y las máscaras calculadas.
            val rates = shell("logcat -d -s FotogramiaIA:I").lines().filter { "Recorte en vista previa" in it }
            rates.forEach { Log.i(TAG, it.substringAfter("FotogramiaIA: ")) }
            assertThat(rates).isNotEmpty()
            // La vista previa no debe frenarse por el segmentador: medido en el S23, 30 cuadros/s.
            val last = Regex("""([\d.]+) cuadros/s""").find(rates.last())!!.groupValues[1].toFloat()
            assertThat(last).isAtLeast(MIN_FPS)
        } finally {
            scenario.close()
        }
    }

    /** Video vertical 1080x1920 de color liso: el caso lento, con el segmentador de 256x256. */
    private fun verticalVideo(durationUs: Long): File {
        val png = SyntheticMedia.solidPng(context, "fps-person", Color.rgb(120, 90, 60))
        val image = MediaRef("img", Uri.fromFile(png).toString(), MediaKind.IMAGE, 0, SyntheticMedia.WIDTH, SyntheticMedia.HEIGHT)
        val source = Project(
            id = "fps-source", name = "fps-source", canvas = Canvas(1080, 1920), media = listOf(image),
            tracks = listOf(Track("t", TrackKind.VIDEO, listOf(Clip("c", "img", 0, 0, durationUs)))),
        )
        val output = File(context.cacheDir, "fps/vertical.mp4")
        runBlocking { Media3ExportEngine(context).export(source, output) }
        return output
    }

    private fun shell(command: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    private companion object {
        const val TAG = "FotogramiaRendimiento"
        const val PLAY_MS = 6_500L
        const val MIN_FPS = 24f
    }
}
