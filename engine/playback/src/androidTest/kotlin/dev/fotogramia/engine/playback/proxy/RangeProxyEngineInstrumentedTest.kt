package dev.fotogramia.engine.playback.proxy

import android.content.Context
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.engine.export.Media3ExportEngine
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.timeline.CompositionCompiler
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [RangeProxyEngine] con codificadores y archivos reales. Fuente sintética de 1080p generada con el
 * propio export: 12 s en bandas de color de 2 s (rojo, verde, azul, rojo, verde, azul) y una
 * senoidal de audio, para poder comprobar tiempo, orientación y audio del proxy contra el original.
 * Nunca se versiona un medio; todo se crea en `cacheDir`.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class RangeProxyEngineInstrumentedTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var engine: RangeProxyEngine
    private val colors = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.RED, Color.GREEN, Color.BLUE)

    @Before
    fun setUp() {
        engine = RangeProxyEngine(context)
        runBlocking {
            engine.release()
            engine.clear()
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            engine.release()
            engine.clear()
        }
    }

    private fun source(): File = runBlocking {
        val output = File(context.cacheDir, "synthetic/proxy-source.mp4")
        if (output.length() > 0) return@runBlocking output
        val clips = colors.mapIndexed { i, color ->
            val png = SyntheticMedia.solidPng(context, "proxy-band-$i", color, 1920, 1080)
            MediaRef("img$i", android.net.Uri.fromFile(png).toString(), MediaKind.IMAGE, BAND_US, 1920, 1080) to
                Clip("clip$i", "img$i", i * BAND_US, 0, BAND_US)
        }
        val wav = SyntheticMedia.sineWav(context, "proxy-tone", TOTAL_US)
        val project = Project(
            id = "proxy-source",
            name = "fuente",
            canvas = Canvas(1920, 1080, 30, 1),
            media = clips.map { it.first } + SyntheticMedia.audioRef("tone", wav, TOTAL_US),
            tracks = listOf(
                Track("v", TrackKind.VIDEO, clips.map { it.second }),
                Track("a", TrackKind.AUDIO, listOf(Clip("tone-clip", "tone", 0, 0, TOTAL_US))),
            ),
        )
        output.parentFile!!.mkdirs()
        Media3ExportEngine(context).export(project, output)
        output
    }

    private fun mediaOf(file: File, width: Int = 1920, height: Int = 1080) =
        MediaRef("src", android.net.Uri.fromFile(file).toString(), MediaKind.VIDEO, TOTAL_US, width, height, hasAudio = true, frameRateNum = 30, frameRateDen = 1)

    private fun projectOf(media: MediaRef, sourceStartUs: Long = 5_000_000, durationUs: Long = 2_000_000, width: Int = 1920, height: Int = 1080) = Project(
        id = "p",
        name = "p",
        canvas = Canvas(width, height, 30, 1),
        media = listOf(media),
        tracks = listOf(Track("v", TrackKind.VIDEO, listOf(Clip("c", media.id, 0, sourceStartUs, durationUs)))),
    )

    private fun fileOf(media: MediaRef): File = File(android.net.Uri.parse(media.uri).path!!)

    @Test
    fun elProxyEsMasPequenoConservaTiemposYAudioYCompila() = runBlocking<Unit> {
        val original = projectOf(mediaOf(source()))
        val progress = ArrayList<Float>()

        val result = engine.prepare(original, 480) { progress += it }

        val clip = result.tracks.single().clips.single()
        val proxy = result.mediaById(clip.mediaId)!!
        assertThat(proxy.id).isNotEqualTo("src")
        assertThat(proxy.height).isEqualTo(480)
        assertThat(proxy.width).isEqualTo(854)
        assertThat(proxy.hasAudio).isTrue()
        assertThat(progress.first()).isEqualTo(0f)
        assertThat(progress.last()).isEqualTo(1f)
        assertThat(ProjectValidator.validate(result)).isEmpty()
        // Solo el rango usado con margen, no el medio entero.
        assertThat(proxy.durationUs).isLessThan(TOTAL_US)
        assertThat(clip.sourceStartUs).isAtLeast(0)
        assertThat(clip.sourceStartUs).isAtMost(original.tracks.single().clips.single().sourceStartUs)

        // El tiempo del proxy es el del original menos el inicio del rango: las bandas caen donde deben.
        val rangeStartUs = 5_000_000 - clip.sourceStartUs
        val file = fileOf(proxy)
        fun colorAt(sourceUs: Long) = SyntheticMedia.pixelAt(file, sourceUs - rangeStartUs, 0.5f, 0.5f)
        assertWithMessage("5,5 s del original es azul").that(isNear(colorAt(5_500_000), Color.BLUE)).isTrue()
        assertWithMessage("6,5 s del original es rojo").that(isNear(colorAt(6_500_000), Color.RED)).isTrue()

        // El audio sigue ahí y suena.
        assertThat(SyntheticMedia.audioRms(file, 500_000, 1_500_000)).isGreaterThan(0.1)

        // La composición del preview compila con el proyecto sustituido.
        CompositionCompiler.compile(result, realtime = true)
    }

    @Test
    fun unVideoVerticalPorRotacionSigueVertical() = runBlocking<Unit> {
        val rotated = rotated(source(), 90)
        // Se ve de 1080 x 1920: es el tamaño que guarda el proyecto.
        val original = projectOf(mediaOf(rotated, width = 1080, height = 1920), width = 1080, height = 1920)

        val result = engine.prepare(original, 480) {}

        val proxy = result.mediaById(result.tracks.single().clips.single().mediaId)!!
        assertThat(proxy.width).isEqualTo(480)
        assertThat(proxy.height).isEqualTo(854)
        val frame = SyntheticMedia.frameAt(fileOf(proxy), 500_000)
        assertThat(frame.height).isGreaterThan(frame.width)
        CompositionCompiler.compile(result, realtime = true)
    }

    @Test
    fun laSegundaPreparacionSale_DeLaCacheYUnMedioInexistenteQuedaConElOriginal() = runBlocking {
        val original = projectOf(mediaOf(source()))
        val first = engine.prepare(original, 480) {}
        val second = engine.prepare(original, 480) {}
        assertThat(second).isEqualTo(first)

        val missing = projectOf(mediaOf(File(context.cacheDir, "synthetic/no-existe.mp4")))
        assertThat(engine.prepare(missing, 480) {}).isEqualTo(missing)
    }

    @Test
    fun unMedioQueYaEsPequenoNoSeConvierte() = runBlocking {
        // El origen es de 1080p: con el perfil de 1080 no hay nada que reducir.
        val original = projectOf(mediaOf(source()))
        assertThat(engine.prepare(original, 1080) {}).isEqualTo(original)
    }

    @Test
    fun cancelarNoDejaParcialesYElMotorSigueFuncionando() = runBlocking {
        val original = projectOf(mediaOf(source()), sourceStartUs = 1_000_000, durationUs = 10_000_000)
        val started = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.Default) {
            engine.prepare(original, 480) { started.complete(Unit) }
        }
        started.await()
        job.cancelAndJoin()

        val folder = File(context.cacheDir, "fotogramia-proxies")
        assertThat(folder.listFiles().orEmpty().filter { it.name.endsWith(".parcial") }).isEmpty()

        val result = engine.prepare(original, 480) {}
        assertThat(result.mediaById(result.tracks.single().clips.single().mediaId)!!.height).isEqualTo(480)
    }

    @Test
    fun vaciarLaCacheBorraLosProxiesSoloSinoSeUsan() = runBlocking {
        val original = projectOf(mediaOf(source()))
        val result = engine.prepare(original, 480) {}
        val file = fileOf(result.mediaById(result.tracks.single().clips.single().mediaId)!!)

        assertThat(engine.clear()).isEqualTo(0)
        assertThat(file.exists()).isTrue()

        engine.release()
        assertThat(engine.clear()).isGreaterThan(0)
        assertThat(file.exists()).isFalse()
        // El original no se toca.
        assertThat(fileOf(mediaOf(source())).exists()).isTrue()
    }

    private fun isNear(actual: Int, expected: Int): Boolean =
        listOf(Color.red(actual) - Color.red(expected), Color.green(actual) - Color.green(expected), Color.blue(actual) - Color.blue(expected))
            .all { kotlin.math.abs(it) <= 48 }

    /** Copia [file] sin recodificar con una indicación de rotación de [degrees], como hace una cámara en vertical. */
    private fun rotated(file: File, degrees: Int): File {
        val output = File(context.cacheDir, "synthetic/proxy-source-rot$degrees.mp4")
        output.delete()
        val extractor = MediaExtractor().apply { setDataSource(file.absolutePath) }
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer.setOrientationHint(degrees)
        val tracks = (0 until extractor.trackCount).associateWith { muxer.addTrack(extractor.getTrackFormat(it)) }
        muxer.start()
        tracks.keys.forEach(extractor::selectTrack)
        val buffer = ByteBuffer.allocate(2 shl 20)
        val info = MediaCodec.BufferInfo()
        while (true) {
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            info.set(0, size, extractor.sampleTime, extractor.sampleFlags)
            muxer.writeSampleData(tracks.getValue(extractor.sampleTrackIndex), buffer, info)
            extractor.advance()
        }
        muxer.stop()
        muxer.release()
        extractor.release()
        return output
    }

    private companion object {
        const val BAND_US = 2_000_000L
        const val TOTAL_US = 12_000_000L
    }
}
