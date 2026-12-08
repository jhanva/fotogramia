package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.core.testing.SyntheticMedia.describe
import dev.fotogramia.core.testing.SyntheticMedia.pixelAt
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.SpeedRamp
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * Velocidad, rampas y reversa (ADR-0015) verificadas en el archivo exportado. La fuente es un
 * video de ocho tramos de color de 0,5 s; cada cuadro exportado debe mostrar el color del tramo
 * que el modelo (`Clip.toSourceTime`) dice que corresponde a ese instante.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class SpeedExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val segmentUs = 500_000L
    private val colors = listOf(
        Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW,
        Color.MAGENTA, Color.CYAN, Color.WHITE, Color.rgb(255, 128, 0),
    )
    private val sourceUs = segmentUs * colors.size

    /** Video de tramos de color con audio: silencio la primera mitad y un tono la segunda. */
    private fun timecodeVideo(): MediaRef {
        val file = File(context.cacheDir, "speed/timecode.mp4")
        if (!file.exists()) {
            val images = colors.mapIndexed { i, color ->
                SyntheticMedia.imageRef("c$i", SyntheticMedia.solidPng(context, "speed-$i", color))
            }
            val tone = SyntheticMedia.audioRef("tone", SyntheticMedia.sineWav(context, "speed-tone", sourceUs / 2), sourceUs / 2)
            val project = Project(
                id = "timecode",
                name = "timecode",
                canvas = SyntheticMedia.canvas(),
                media = images + tone,
                tracks = listOf(
                    Track("main", TrackKind.VIDEO, images.mapIndexed { i, ref -> Clip("v$i", ref.id, i * segmentUs, 0, segmentUs) }),
                    Track("audio", TrackKind.AUDIO, listOf(Clip("a", "tone", sourceUs / 2, 0, sourceUs / 2))),
                ),
            )
            runBlocking { Media3ExportEngine(context).export(project, file) }
        }
        return MediaRef("tc", Uri.fromFile(file).toString(), MediaKind.VIDEO, sourceUs, SyntheticMedia.WIDTH, SyntheticMedia.HEIGHT, hasAudio = true)
    }

    private fun export(name: String, media: MediaRef, clip: Clip): Pair<File, Project> {
        val project = Project(
            id = name,
            name = name,
            canvas = SyntheticMedia.canvas(),
            media = listOf(media),
            tracks = listOf(Track("main", TrackKind.VIDEO, listOf(clip))),
        )
        val output = File(context.cacheDir, "speed/$name.mp4")
        runBlocking { Media3ExportEngine(context).export(project, output) }
        return output to project
    }

    private fun near(a: Int, b: Int) =
        abs(Color.red(a) - Color.red(b)) < 70 && abs(Color.green(a) - Color.green(b)) < 70 && abs(Color.blue(a) - Color.blue(b)) < 70

    /**
     * Comprueba cada instante de [times] cuyo tiempo de fuente según el modelo cae lejos de un
     * cambio de tramo. Devuelve cuántos se comprobaron.
     */
    private fun assertFollowsModel(file: File, clip: Clip, times: List<Long>): Int {
        var checked = 0
        for (t in times) {
            val source = clip.toSourceTime(t)
            val inSegment = source % segmentUs
            if (inSegment < MARGIN_US || inSegment > segmentUs - MARGIN_US || source >= sourceUs) continue
            val expected = colors[(source / segmentUs).toInt()]
            val pixel = pixelAt(file, t, 0.5f, 0.5f)
            assertWithMessage("t=$t us, fuente=$source us: ${describe(pixel)} frente a ${describe(expected)}")
                .that(near(pixel, expected)).isTrue()
            checked++
        }
        return checked
    }

    private fun durationOf(file: File, prefix: String): Long {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.absolutePath)
        try {
            val format = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
                .first { it.getString(MediaFormat.KEY_MIME)!!.startsWith(prefix) }
            return format.getLong(MediaFormat.KEY_DURATION)
        } finally {
            extractor.release()
        }
    }

    @Test
    fun velocidadDobleRecorreLaFuenteAlDoble() {
        val media = timecodeVideo()
        val clip = Clip("c", media.id, 0, 0, sourceUs, speed = 2.0)
        val (file, _) = export("doble", media, clip)
        assertThat(clip.timelineDurationUs).isEqualTo(sourceUs / 2)
        assertThat(abs(durationOf(file, "video/") - clip.timelineDurationUs)).isLessThan(FRAME_US * 2)
        val checked = assertFollowsModel(file, clip, (0 until 16).map { 60_000L + it * 120_000L })
        assertThat(checked).isAtLeast(8)
    }

    @Test
    fun velocidadLentaAlargaElClipYConservaElAudio() {
        val media = timecodeVideo()
        val clip = Clip("c", media.id, 0, 0, sourceUs / 2, speed = 0.5)
        val (file, _) = export("lenta", media, clip)
        assertThat(abs(durationOf(file, "video/") - clip.timelineDurationUs)).isLessThan(FRAME_US * 2)
        assertThat(abs(durationOf(file, "audio/") - clip.timelineDurationUs)).isLessThan(100_000)
        assertThat(assertFollowsModel(file, clip, (0 until 16).map { 100_000L + it * 250_000L })).isAtLeast(8)
    }

    @Test
    fun rampaSigueLaCurvaDelModelo() {
        val media = timecodeVideo()
        val clip = Clip("c", media.id, 0, 0, sourceUs, speedRamp = SpeedRamp.of(0f to 0.5f, 1f to 4f))
        val (file, _) = export("rampa", media, clip)
        assertThat(abs(durationOf(file, "video/") - clip.timelineDurationUs)).isLessThan(FRAME_US * 2)
        val times = (0 until 40).map { 50_000L + it * (clip.timelineDurationUs - 100_000L) / 40 }
        assertThat(assertFollowsModel(file, clip, times)).isAtLeast(12)
    }

    @Test
    fun reversaUsaUnProxyInvertidoConAudio() {
        val media = timecodeVideo()
        val proxy = File(context.cacheDir, "speed/timecode-rev.mp4")
        runBlocking { ReverseProxyBuilder(context).build(Uri.parse(media.uri), proxy) }
        // El proxy dura lo mismo y su audio llega primero: el tono estaba en la segunda mitad.
        assertThat(abs(durationOf(proxy, "video/") - sourceUs)).isLessThan(FRAME_US * 2)
        assertThat(SyntheticMedia.audioRms(proxy, 200_000, 1_800_000)).isGreaterThan(0.1)
        assertThat(SyntheticMedia.audioRms(proxy, 2_200_000, 3_800_000)).isLessThan(0.02)

        val reversed = media.copy(reversedUri = Uri.fromFile(proxy).toString())
        val clip = Clip("c", media.id, 0, 500_000, 3_000_000, reversed = true)
        val (file, _) = export("reversa", reversed, clip)
        assertThat(abs(durationOf(file, "video/") - clip.timelineDurationUs)).isLessThan(FRAME_US * 2)
        assertThat(assertFollowsModel(file, clip, (0 until 12).map { 100_000L + it * 240_000L })).isAtLeast(6)

        // Reversa y velocidad juntas.
        val fast = clip.copy(speed = 2.0)
        val (fastFile, _) = export("reversa-doble", reversed, fast)
        assertThat(assertFollowsModel(fastFile, fast, (0 until 12).map { 60_000L + it * 120_000L })).isAtLeast(6)
    }

    private companion object {
        const val FRAME_US = 33_333L
        const val MARGIN_US = 90_000L
    }
}
