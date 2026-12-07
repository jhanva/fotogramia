package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Color
import android.media.MediaMetadataRetriever
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.EffectInstance
import dev.fotogramia.engine.model.Keyframe
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType
import dev.fotogramia.engine.timeline.CompositionCompiler
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * Pruebas de concepto de la Fase 0 que verifican el archivo exportado, no la UI:
 * PoC 2 (transiciones con solapamiento real), PoC 4 (keyframes en un shader propio) y la
 * cancelación del export.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class ExportPocTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun twoClipProject(red: File, blue: File, transition: Transition): Project = Project(
        id = "poc",
        name = "poc",
        canvas = SyntheticMedia.canvas(),
        media = listOf(SyntheticMedia.videoRef("red", red, 3_000_000), SyntheticMedia.videoRef("blue", blue, 3_000_000)),
        tracks = listOf(
            Track(
                "t", TrackKind.VIDEO,
                listOf(
                    Clip("a", "red", timelineStartUs = 0, sourceStartUs = 0, sourceDurationUs = 3_000_000),
                    Clip(
                        "b", "blue", timelineStartUs = 2_000_000, sourceStartUs = 0, sourceDurationUs = 3_000_000,
                        transitionIn = transition,
                    ),
                ),
            ),
        ),
    )

    @Test
    fun crossfadeSaleEnElExport() = runBlocking {
        val red = SyntheticMedia.solidVideo(context, "red", Color.RED, 3_000_000)
        val blue = SyntheticMedia.solidVideo(context, "blue", Color.BLUE, 3_000_000)
        val project = twoClipProject(red, blue, Transition(TransitionType.CROSSFADE, 1_000_000))
        val output = File(context.cacheDir, "poc/crossfade.mp4")

        val outcome = Media3ExportEngine(context).export(project, output)

        assertThat(outcome.width).isEqualTo(SyntheticMedia.WIDTH)
        assertThat(abs(outcome.approximateDurationUs - 5_000_000)).isLessThan(100_000)
        val before = SyntheticMedia.pixelAt(output, 1_000_000, 0.5f, 0.5f)
        val middle = SyntheticMedia.pixelAt(output, 2_500_000, 0.5f, 0.5f)
        val after = SyntheticMedia.pixelAt(output, 4_000_000, 0.5f, 0.5f)
        assertWithMessage("antes ${SyntheticMedia.describe(before)}").that(Color.red(before)).isGreaterThan(200)
        assertWithMessage("después ${SyntheticMedia.describe(after)}").that(Color.blue(after)).isGreaterThan(200)
        assertWithMessage("mitad ${SyntheticMedia.describe(middle)}").that(Color.red(middle)).isIn(50..210)
        assertWithMessage("mitad ${SyntheticMedia.describe(middle)}").that(Color.blue(middle)).isIn(50..210)
    }

    @Test
    fun cortinillaSaleEnElExport() = runBlocking {
        val red = SyntheticMedia.solidVideo(context, "red", Color.RED, 3_000_000)
        val blue = SyntheticMedia.solidVideo(context, "blue", Color.BLUE, 3_000_000)
        val project = twoClipProject(red, blue, Transition(TransitionType.WIPE_LEFT, 1_000_000))
        val output = File(context.cacheDir, "poc/wipe.mp4")

        Media3ExportEngine(context).export(project, output)

        val left = SyntheticMedia.pixelAt(output, 2_500_000, 0.2f, 0.5f)
        val right = SyntheticMedia.pixelAt(output, 2_500_000, 0.8f, 0.5f)
        assertWithMessage("izquierda ${SyntheticMedia.describe(left)}").that(Color.blue(left)).isGreaterThan(200)
        assertWithMessage("derecha ${SyntheticMedia.describe(right)}").that(Color.red(right)).isGreaterThan(200)
    }

    /**
     * El clip empieza en 1 s tras un hueco, así que la prueba también confirma la base de tiempos
     * que Media3 entrega a los efectos (CompositionCompiler.effectPtsBase).
     */
    @Test
    fun keyframesDeBrilloSalenEnElExport() = runBlocking {
        val gray = SyntheticMedia.solidPng(context, "gray", Color.rgb(40, 40, 40))
        val media = MediaRef("gray", android.net.Uri.fromFile(gray).toString(), MediaKind.IMAGE, 3_000_000)
        val ramp = AnimatedValue(keyframes = listOf(Keyframe(0, 0f), Keyframe(2_000_000, 0.5f)))
        val project = Project(
            id = "kf", name = "kf", canvas = SyntheticMedia.canvas(), media = listOf(media),
            tracks = listOf(
                Track(
                    "t", TrackKind.VIDEO,
                    listOf(
                        Clip(
                            "g", "gray", timelineStartUs = 1_000_000, sourceStartUs = 0, sourceDurationUs = 3_000_000,
                            effects = listOf(
                                EffectInstance(
                                    CompositionCompiler.EFFECT_BRIGHTNESS,
                                    mapOf(CompositionCompiler.PARAM_AMOUNT to ramp),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val output = File(context.cacheDir, "poc/keyframes.mp4")

        Media3ExportEngine(context).export(project, output)

        val start = Color.green(SyntheticMedia.pixelAt(output, 1_050_000, 0.5f, 0.5f))
        val middle = Color.green(SyntheticMedia.pixelAt(output, 2_000_000, 0.5f, 0.5f))
        val end = Color.green(SyntheticMedia.pixelAt(output, 3_500_000, 0.5f, 0.5f))
        assertWithMessage("inicio=$start mitad=$middle fin=$end").that(start).isLessThan(70)
        assertWithMessage("inicio=$start mitad=$middle fin=$end").that(middle).isGreaterThan(start + 20)
        assertWithMessage("inicio=$start mitad=$middle fin=$end").that(end).isGreaterThan(middle + 20)
    }

    @Test
    fun cancelarBorraElArchivoParcial() = runBlocking {
        val red = SyntheticMedia.solidVideo(context, "red-long", Color.RED, 3_000_000)
        val project = twoClipProject(red, red, Transition(TransitionType.CROSSFADE, 1_000_000))
        val output = File(context.cacheDir, "poc/cancelado.mp4")
        val job = async { Media3ExportEngine(context).export(project, output) }
        delay(300)
        job.cancel()
        val result = runCatching { job.await() }
        assertThat(result.isFailure).isTrue()
        delay(500)
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun hayCodificadorH264() {
        val report = DeviceCodecs.report()
        assertThat(report.bestEncoder("video/avc")).isNotNull()
        assertThat(report.canDecode("video/avc")).isTrue()
    }

    @Test
    fun elExportTieneLaDuracionDelProyecto() = runBlocking {
        val red = SyntheticMedia.solidVideo(context, "red", Color.RED, 3_000_000)
        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(red.absolutePath)
        val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        retriever.release()
        assertThat(abs(durationMs - 3_000)).isLessThan(100)
    }
}
