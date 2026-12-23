package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.core.testing.SyntheticMedia.describe
import dev.fotogramia.core.testing.SyntheticMedia.pixelAt
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.FrameGrid
import dev.fotogramia.engine.model.FrameRates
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
import kotlin.math.roundToLong

/**
 * Control de cadencia en el archivo exportado (Fase 1 de fluidez). La fuente es un video de 60
 * cuadros por segundo de 21 s con un color por segundo y un tono; el caso medido era una fuente de
 * 59,65 que a velocidad 2,5 entregaba unos 149 cuadros por segundo al codificador. Siete recortes
 * de 2,5 s de fuente, separados 3 s entre sí, a velocidad 2,5, dan 1 s de línea de tiempo cada uno.
 *
 * Con el lienzo en 30 o en 60, los tiempos de presentación del archivo deben ser los de la rejilla
 * del lienzo (sin cuadros de más ni deriva), la duración y el audio deben conservarse y el color
 * de cada instante debe seguir al modelo.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class CadenceExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val colors = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW, Color.MAGENTA, Color.CYAN, Color.WHITE)
    private val segmentUs = 1_000_000L
    private val sourceUs = 21 * segmentUs
    private val cuts = 7
    private val cutSourceUs = 2_500_000L
    private val cutStrideUs = 3_000_000L
    private val cutTimelineUs = 1_000_000L

    /** 21 s a 60 cuadros por segundo: un color por segundo (cíclico de siete) y un tono de 440 Hz. */
    private fun source60(): MediaRef {
        val file = File(context.cacheDir, "cadence/source-60.mp4")
        if (!file.exists()) {
            val images = colors.mapIndexed { i, color ->
                SyntheticMedia.imageRef("c$i", SyntheticMedia.solidPng(context, "cadence-$i", color))
            }
            val tone = SyntheticMedia.audioRef("tone", SyntheticMedia.sineWav(context, "cadence-tone", sourceUs), sourceUs)
            val project = Project(
                id = "cadence-source",
                name = "cadence-source",
                canvas = SyntheticMedia.canvas(frameRate = 60),
                media = images + tone,
                tracks = listOf(
                    Track("main", TrackKind.VIDEO, (0 until 21).map { i -> Clip("v$i", images[i % colors.size].id, i * segmentUs, 0, segmentUs) }),
                    Track("audio", TrackKind.AUDIO, listOf(Clip("a", "tone", 0, 0, sourceUs))),
                ),
            )
            runBlocking { Media3ExportEngine(context).export(project, file) }
        }
        // La frecuencia es la que mide la sonda de la app sobre este archivo.
        return MediaRef(
            "src", Uri.fromFile(file).toString(), MediaKind.VIDEO, sourceUs, SyntheticMedia.WIDTH, SyntheticMedia.HEIGHT,
            hasAudio = true, frameRateNum = 60, frameRateDen = 1,
        )
    }

    private fun cutsProject(name: String, canvas: Canvas): Project {
        val clips = (0 until cuts).map { i ->
            Clip("cut$i", "src", i * cutTimelineUs, i * cutStrideUs, cutSourceUs, speed = 2.5)
        }
        return Project(id = name, name = name, canvas = canvas, media = listOf(source60()), tracks = listOf(Track("main", TrackKind.VIDEO, clips)))
    }

    private fun export(name: String, project: Project): Pair<File, ExportOutcome> {
        val output = File(context.cacheDir, "cadence/$name.mp4")
        val outcome = runBlocking { Media3ExportEngine(context).export(project, output) }
        return output to outcome
    }

    /** Tiempos de presentación de las muestras de video del archivo, ordenados. */
    private fun videoTimesUs(file: File): List<Long> {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.absolutePath)
        try {
            val index = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
            extractor.selectTrack(index)
            val times = ArrayList<Long>()
            while (true) {
                val t = extractor.sampleTime
                if (t < 0) break
                times += t
                if (!extractor.advance()) break
            }
            return times.sorted()
        } finally {
            extractor.release()
        }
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

    private fun near(a: Int, b: Int) =
        abs(Color.red(a) - Color.red(b)) < 70 && abs(Color.green(a) - Color.green(b)) < 70 && abs(Color.blue(a) - Color.blue(b)) < 70

    private fun maxInWindow(times: List<Long>, windowUs: Long): Int {
        var best = 0
        var start = 0
        for (end in times.indices) {
            while (times[end] - times[start] >= windowUs) start++
            best = maxOf(best, end - start + 1)
        }
        return best
    }

    /**
     * Tiempos del archivo frente a la rejilla del lienzo. El contenedor guarda los tiempos con su
     * propia escala (decenas de microsegundos como mucho), de ahí la tolerancia.
     */
    private fun assertOnGrid(label: String, times: List<Long>, grid: FrameGrid, expectedDurationUs: Long) {
        assertWithMessage("$label: cuadros").that(times).isNotEmpty()
        val frameUs = grid.frameDurationUs
        val expectedCount = (expectedDurationUs * grid.num / (1_000_000L * grid.den)).toInt()
        assertWithMessage("$label: cantidad de cuadros (${times.size}) frente a la rejilla ($expectedCount)")
            .that(abs(times.size - expectedCount)).isAtMost(3)
        val strictlyIncreasing = times.zipWithNext().all { (a, b) -> b > a }
        assertWithMessage("$label: tiempos estrictamente crecientes").that(strictlyIncreasing).isTrue()
        var worst = 0L
        for (t in times) {
            val slot = grid.slotAt(t, frameUs / 2)
            worst = maxOf(worst, abs(t - grid.timeUs(slot)))
        }
        Log.i("FotogramiaCadence", "$label: ${times.size} cuadros, desvío máximo de la rejilla $worst us, rejilla $grid")
        assertWithMessage("$label: desvío máximo de la rejilla").that(worst).isAtMost(TIMESCALE_TOLERANCE_US)
        // Sin huecos ni cuadros pegados: la separación es la de la rejilla en todo el archivo.
        val gaps = times.zipWithNext { a, b -> b - a }
        assertWithMessage("$label: separación mínima ${gaps.min()} us").that(gaps.min()).isAtLeast(frameUs - TIMESCALE_TOLERANCE_US)
        assertWithMessage("$label: separación máxima ${gaps.max()} us").that(gaps.max()).isAtMost(frameUs + TIMESCALE_TOLERANCE_US)
        // Nunca más cuadros por segundo que la rejilla (el export observado superaba 149).
        assertWithMessage("$label: cuadros en cualquier ventana de 1 s").that(maxInWindow(times, 1_000_000)).isAtMost(grid.roundedFps + 1)
        val observed = (times.size - 1) * 1_000_000.0 / (times.last() - times.first())
        assertWithMessage("$label: frecuencia observada $observed").that(abs(observed - grid.fps) / grid.fps).isLessThan(0.01)
    }

    private fun assertDurationAndAudio(label: String, file: File, expectedUs: Long, frameUs: Long) {
        assertWithMessage("$label: duración del video").that(abs(durationOf(file, "video/") - expectedUs)).isAtMost(frameUs * 2)
        assertWithMessage("$label: duración del audio").that(abs(durationOf(file, "audio/") - expectedUs)).isAtMost(100_000L)
        assertWithMessage("$label: hay sonido").that(SyntheticMedia.audioRms(file, 100_000, expectedUs - 100_000)).isGreaterThan(0.05)
    }

    /** El color de cada corte sigue al modelo: segundo de fuente `3 i + desfase`, un color por segundo. */
    private fun assertColorsFollowCuts(label: String, file: File) {
        var checked = 0
        for (cut in 0 until cuts) {
            for (inCut in listOf(0.15, 0.5, 0.9)) {
                val timelineUs = (cut * cutTimelineUs + inCut * cutTimelineUs).roundToLong()
                val sourceSeconds = cut * 3 + inCut * 2.5
                val expected = colors[sourceSeconds.toInt() % colors.size]
                val pixel = pixelAt(file, timelineUs, 0.5f, 0.5f)
                assertWithMessage("$label: corte $cut en $timelineUs us (fuente ${sourceSeconds}s): ${describe(pixel)} frente a ${describe(expected)}")
                    .that(near(pixel, expected)).isTrue()
                checked++
            }
        }
        assertThat(checked).isEqualTo(21)
    }

    private fun assertBitrate(label: String, file: File, outcome: ExportOutcome, project: Project, grid: FrameGrid) {
        val targetBps = ExportFormat.videoBitrate(project.canvas.width, project.canvas.height, grid.fps, VideoCodec.H264, ExportQuality.STANDARD)
        val durationS = durationOf(file, "video/") / 1_000_000.0
        val observedBps = outcome.averageVideoBitrate?.toDouble() ?: (file.length() * 8 / durationS)
        Log.i("FotogramiaCadence", "$label: tasa de video $observedBps bps frente al objetivo $targetBps bps (${grid.fps} cuadros por segundo)")
        // La tasa se calcula con la frecuencia del lienzo y no con la que entregaba la fuente.
        assertWithMessage("$label: tasa de video").that(observedBps).isAtMost(targetBps * 1.5)
    }

    private fun assertCanEncode(grid: FrameGrid, project: Project) {
        assertWithMessage("el dispositivo debe codificar H.264 ${project.canvas.width}x${project.canvas.height} a ${grid.fps}")
            .that(DeviceCodecs.canEncode("video/avc", project.canvas.width, project.canvas.height, grid.fps)).isTrue()
        // Informativo: el caso real es HEVC 4K vertical a 60.
        Log.i(
            "FotogramiaCadence",
            "capacidad HEVC 2160x3840 a ${grid.fps}: ${DeviceCodecs.canEncode("video/hevc", 2160, 3840, grid.fps)}; " +
                "H.264 1080x1920 a ${grid.fps}: ${DeviceCodecs.canEncode("video/avc", 1080, 1920, grid.fps)}",
        )
    }

    private fun runSevenCuts(label: String, canvas: Canvas) {
        val grid = FrameGrid(canvas.frameRateNum, canvas.frameRateDen)
        val project = cutsProject(label, canvas)
        assertThat(FrameRates.needsCadence(project)).isTrue()
        assertThat(project.durationUs).isEqualTo(cuts * cutTimelineUs)
        assertCanEncode(grid, project)
        val (file, outcome) = export(label, project)
        assertOnGrid(label, videoTimesUs(file), grid, project.durationUs)
        assertDurationAndAudio(label, file, project.durationUs, grid.frameDurationUs)
        assertColorsFollowCuts(label, file)
        assertBitrate(label, file, outcome, project, grid)
    }

    @Test
    fun sieteCortesDe60A2punto5EnUnLienzoDe30() = runSevenCuts("cortes-30", SyntheticMedia.canvas(frameRate = 30))

    @Test
    fun sieteCortesDe60A2punto5EnUnLienzoDe60() = runSevenCuts("cortes-60", SyntheticMedia.canvas(frameRate = 60))

    @Test
    fun sieteCortesEnUnLienzoDe29punto97SiguenLaRejillaFraccionaria() {
        val canvas = Canvas(SyntheticMedia.WIDTH, SyntheticMedia.HEIGHT, 30000, 1001)
        val grid = FrameGrid(30000, 1001)
        val project = cutsProject("cortes-fraccion", canvas)
        val (file, _) = export("cortes-fraccion", project)
        val times = videoTimesUs(file)
        assertOnGrid("cortes-fraccion", times, grid, project.durationUs)
        assertDurationAndAudio("cortes-fraccion", file, project.durationUs, grid.frameDurationUs)
        // Sin deriva: el último cuadro cae en el cuadro n de 30000/1001, no en n * 33 333 us.
        val last = times.last()
        val slot = grid.slotAt(last, grid.frameDurationUs / 2)
        assertThat(abs(last - grid.timeUs(slot))).isAtMost(TIMESCALE_TOLERANCE_US)
    }

    @Test
    fun unaRampaDeVelocidadNoSuperaLaRejillaYSigueElModelo() {
        val media = source60()
        val ramp = SpeedRamp.of(0f to 1f, 0.4f to 3f, 0.6f to 3f, 1f to 0.5f)
        val clip = Clip("ramp", media.id, 0, 2_000_000, 8_000_000, speedRamp = ramp)
        listOf(30, 60).forEach { fps ->
            val canvas = SyntheticMedia.canvas(frameRate = fps)
            val project = Project(
                id = "rampa-$fps", name = "rampa-$fps", canvas = canvas, media = listOf(media),
                tracks = listOf(Track("main", TrackKind.VIDEO, listOf(clip))),
            )
            val grid = FrameGrid(canvas.frameRateNum, canvas.frameRateDen)
            val (file, _) = export("rampa-$fps", project)
            val times = videoTimesUs(file)
            val label = "rampa a $fps"
            assertThat(times).isNotEmpty()
            assertWithMessage("$label: cuadros en cualquier ventana de 1 s").that(maxInWindow(times, 1_000_000)).isAtMost(grid.roundedFps + 1)
            for (t in times) {
                assertWithMessage("$label: $t us fuera de la rejilla")
                    .that(abs(t - grid.timeUs(grid.slotAt(t, grid.frameDurationUs / 2)))).isAtMost(TIMESCALE_TOLERANCE_US)
            }
            // La duración es la del modelo. A 60, el tramo lento (0,5x sobre 60 son 30 por segundo) deja
            // huecos de dos cuadros de rejilla; tres es el margen por el desvío entre fuente y rejilla.
            val gaps = times.zipWithNext { a, b -> b - a }
            assertWithMessage("$label: hueco máximo ${gaps.max()} us").that(gaps.max()).isAtMost(grid.frameDurationUs * 3 + TIMESCALE_TOLERANCE_US)
            assertWithMessage("$label: duración").that(abs(durationOf(file, "video/") - clip.timelineDurationUs)).isAtMost(grid.frameDurationUs * 3)
            // El color sigue la curva: tiempo de fuente según el modelo, un color por segundo.
            var checked = 0
            for (i in 0 until 24) {
                val t = 100_000L + i * (clip.timelineDurationUs - 200_000L) / 24
                val source = clip.toSourceTime(t)
                val inSegment = source % segmentUs
                if (inSegment < 150_000 || inSegment > segmentUs - 150_000) continue
                val expected = colors[(source / segmentUs).toInt() % colors.size]
                val pixel = pixelAt(file, t, 0.5f, 0.5f)
                assertWithMessage("$label: t=$t us fuente=$source us: ${describe(pixel)} frente a ${describe(expected)}")
                    .that(near(pixel, expected)).isTrue()
                checked++
            }
            assertThat(checked).isAtLeast(8)
        }
    }

    @Test
    fun unaFuenteDe30EnUnLienzoDe30NoPasaPorElLimitador() {
        // Regresión: sin cuadros de más no hay cadencia, y la salida conserva sus tiempos y su duración.
        val file30 = File(context.cacheDir, "cadence/source-30.mp4")
        val source = runBlocking { SyntheticMedia.solidVideo(context, "cadence-30", Color.BLUE, 3_000_000) }
        source.copyTo(file30, overwrite = true)
        val media = MediaRef(
            "s30", Uri.fromFile(file30).toString(), MediaKind.VIDEO, 3_000_000, SyntheticMedia.WIDTH, SyntheticMedia.HEIGHT,
            frameRateNum = 30, frameRateDen = 1,
        )
        val project = Project(
            id = "normal", name = "normal", canvas = SyntheticMedia.canvas(frameRate = 30), media = listOf(media),
            tracks = listOf(Track("main", TrackKind.VIDEO, listOf(Clip("c", "s30", 0, 0, 3_000_000)))),
        )
        assertThat(FrameRates.needsCadence(project)).isFalse()
        val (file, _) = export("normal-30", project)
        val times = videoTimesUs(file)
        assertThat(abs(times.size - 90)).isAtMost(2)
        assertThat(abs(durationOf(file, "video/") - 3_000_000L)).isAtMost(66_666L)
    }

    private companion object {
        /** Tolerancia por la escala de tiempo del contenedor y el redondeo al microsegundo. */
        const val TIMESCALE_TOLERANCE_US = 300L
    }
}
