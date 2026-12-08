package dev.fotogramia.engine.export

import android.content.Context
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticHdr
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipMask
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.EffectCatalog
import dev.fotogramia.engine.model.EffectInstance
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Fase 3, bloque F (ADR-0020): conservar HDR o convertirlo a SDR con un clip HLG sintético. */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class HdrExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val durationUs = 1_000_000L

    private fun hdrSource(): MediaRef {
        assumeTrue("Sin codificador HEVC de 10 bits", SyntheticHdr.encoderName() != null)
        val file = SyntheticHdr.hlgVideo(context, "hlg", durationUs)
        return MediaRef("hdr", Uri.fromFile(file).toString(), MediaKind.VIDEO, durationUs, SyntheticHdr.WIDTH, SyntheticHdr.HEIGHT)
    }

    private fun project(name: String, media: MediaRef, effects: List<EffectInstance> = emptyList(), text: Boolean = false) = Project(
        id = name, name = name, canvas = SyntheticMedia.canvas(), media = listOf(media),
        tracks = buildList {
            add(Track("main", TrackKind.VIDEO, listOf(Clip("c", media.id, 0, 0, durationUs, effects = effects))))
            if (text) add(Track("txt", TrackKind.TEXT, listOf(Clip("t", "", 0, 0, durationUs, text = TextSpec("HDR", sizeFraction = 0.2f)))))
        },
    )

    private fun export(project: Project, settings: ExportSettings): Pair<File, ExportOutcome> {
        val output = File(context.cacheDir, "hdr/${project.id}.mp4")
        val outcome = runBlocking { Media3ExportEngine(context).export(project, output, settings) }
        return output to outcome
    }

    private val keep = ExportSettings(videoCodec = VideoCodec.HEVC, keepHdr = true)

    @Test
    fun elClipSinteticoEsHlg() {
        val file = File(Uri.parse(hdrSource().uri).path!!)
        assertThat(SyntheticHdr.colorTransfer(file)).isEqualTo(MediaFormat.COLOR_TRANSFER_HLG)
    }

    @Test
    fun conservarHdrSaleEnHlgDeDiezBits() {
        val (file, outcome) = export(project("keep", hdrSource()), keep)
        val format = SyntheticHdr.videoFormat(file)
        Log.i("FotogramiaPoc", "HDR conservado: $format, codificador ${outcome.videoEncoderName}")
        assertThat(outcome.hdr).isTrue()
        assertThat(SyntheticHdr.colorTransfer(file)).isEqualTo(MediaFormat.COLOR_TRANSFER_HLG)
    }

    @Test
    fun convertirASdrQuitaElHdr() {
        val (file, outcome) = export(project("tonemap", hdrSource()), ExportSettings(videoCodec = VideoCodec.H264))
        assertThat(outcome.hdr).isFalse()
        val transfer = SyntheticHdr.colorTransfer(file)
        assertWithMessage("transferencia $transfer").that(transfer == null || transfer == MediaFormat.COLOR_TRANSFER_SDR_VIDEO).isTrue()
        val pixel = SyntheticMedia.pixelAt(file, 500_000, 0.5f, 0.5f)
        // El clip es rojizo (croma U baja, V alta): tras convertir a SDR debe seguir siéndolo.
        assertWithMessage("SDR tras convertir: ${SyntheticMedia.describe(pixel)}")
            .that(android.graphics.Color.red(pixel) > 150 && android.graphics.Color.green(pixel) < 100).isTrue()
    }

    /**
     * Los casos que Media3 no admite se rechazan antes de empezar: con capas, el relleno SDR de los
     * huecos cerraría el proceso entero en lugar de fallar.
     */
    @Test
    fun losCasosNoCompatiblesSeRechazanSinCerrarLaApp() {
        val source = hdrSource()
        val layered = project("keep-layers", source).let { p ->
            p.copy(media = listOf(source, source.copy(id = "hdr2")), tracks = p.tracks + Track("over", TrackKind.VIDEO, listOf(Clip("o", "hdr2", 0, 0, durationUs))))
        }
        val cases = listOf(
            project("keep-text", source, text = true) to "Los textos no admiten HDR",
            project("keep-effect", source, effects = listOf(EffectInstance(EffectCatalog.BRIGHTNESS, mapOf("amount" to AnimatedValue.of(0.1f))))) to "Los efectos y las claves de color no admiten HDR",
            layered to "Las capas de video no admiten HDR",
        )
        for ((project, reason) in cases) {
            val error = runCatching { export(project, keep) }.exceptionOrNull()
            assertWithMessage(project.id).that(error).isInstanceOf(ExportFailedException::class.java)
            assertThat(error!!.message).isEqualTo(reason)
        }
        val h264 = runCatching { export(project("keep-h264", source), keep.copy(videoCodec = VideoCodec.H264)) }.exceptionOrNull()
        assertThat(h264?.message).isEqualTo("El HDR necesita HEVC")
    }

    @Test
    fun conservarHdrConEscalaYMascara() {
        val source = hdrSource()
        val clip = Clip("c", source.id, 0, 0, durationUs, transform = ClipTransform(scale = AnimatedValue.of(0.5f)), mask = ClipMask())
        val (file, outcome) = export(project("keep-geometry", source).copy(tracks = listOf(Track("main", TrackKind.VIDEO, listOf(clip)))), keep.copy(shortSide = 720))
        assertThat(outcome.hdr).isTrue()
        assertThat(outcome.width to outcome.height).isEqualTo(1280 to 720)
        assertThat(SyntheticHdr.colorTransfer(file)).isEqualTo(MediaFormat.COLOR_TRANSFER_HLG)
    }
}
