package dev.fotogramia.feature.export

import android.content.Context
import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.engine.export.ExportQuality
import dev.fotogramia.engine.export.ExportSettings
import dev.fotogramia.engine.export.Media3ExportEngine
import dev.fotogramia.engine.export.VideoCodec
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Perfiles publicitarios y frecuencia de salida (Fase 5): se exporta una copia del proyecto con
 * cada frecuencia elegida y se mide el archivo con [ExportTimingReader]. Comprueba que la
 * cadencia sea constante a la frecuencia pedida y que el audio quede sincronizado, que es lo que
 * [ExportController] informa al terminar. La fuente (imagen y seno) la genera el propio test.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class ExportCadenceSyncTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val durationUs = 4_000_000L

    /** Vertical 9:16 con una imagen de 4 s y un seno de la misma duración. */
    private fun project(): Project {
        val image = SyntheticMedia.imageRef("img", SyntheticMedia.solidPng(context, "cadence-img", Color.MAGENTA, 1080, 1920), 1080, 1920)
        val tone = SyntheticMedia.audioRef("tone", SyntheticMedia.sineWav(context, "cadence-tone", durationUs), durationUs)
        return Project(
            id = "cadence", name = "cadence",
            canvas = dev.fotogramia.engine.model.Canvas(1080, 1920, 30, 1),
            media = listOf(image, tone),
            tracks = listOf(
                Track("main", TrackKind.VIDEO, listOf(Clip("v", "img", 0, 0, durationUs))),
                Track("audio", TrackKind.AUDIO, listOf(Clip("a", "tone", 0, 0, durationUs))),
            ),
        )
    }

    private fun exportFile(copy: Project, name: String, shortSide: Int = 720): File {
        val output = File(context.cacheDir, "cadence/$name.mp4")
        runBlocking {
            Media3ExportEngine(context).export(copy, output, ExportSettings(VideoCodec.H264, shortSide = shortSide, quality = ExportQuality.HIGH))
        }
        return output
    }

    private fun exportAt(rate: FrameRate?, shortSide: Int = 720): Pair<ExportValidation, Project> {
        val original = project()
        val copy = ExportPlanning.withFrameRate(original, rate)
        val output = exportFile(copy, rate?.label ?: "proyecto", shortSide)
        val target = copy.canvas.frameRateNum.toDouble() / copy.canvas.frameRateDen
        val validation = ExportTimingReader.validate(output, target, expectAudio = true)
        // El export no toca el proyecto original.
        assertThat(original.canvas.frameRateNum).isEqualTo(30)
        return validation to copy
    }

    private fun assertValid(rate: FrameRate?) {
        val (validation, copy) = exportAt(rate)
        val label = rate?.label ?: "proyecto"
        val cadence = validation.cadence
        assertWithMessage("$label: sin cadencia medida").that(cadence).isNotNull()
        assertWithMessage("$label: ${validation.lines()}").that(cadence!!.constant).isTrue()
        assertThat(cadence.effectiveFps).isWithin(copy.canvas.frameRateNum * 0.01 / copy.canvas.frameRateDen).of(copy.canvas.frameRateNum.toDouble() / copy.canvas.frameRateDen)
        assertWithMessage("$label: ${validation.lines()}").that(validation.sync?.inSync).isTrue()
    }

    /**
     * El lector devuelve todas las muestras de cada pista: un AAC con cebado empieza en un tiempo
     * negativo y eso no es el final (antes se leían 0 muestras y se informaba "falta el audio").
     */
    @Test
    fun elLectorLeeCadaPistaCompleta() {
        val copy = ExportPlanning.withFrameRate(project(), FrameRate(25))
        val times = ExportTimingReader.read(exportFile(copy, "lectura-completa"))
        val seconds = durationUs / 1_000_000.0
        assertWithMessage("cuadros de video").that(times.videoUs.size).isEqualTo((25 * seconds).toInt())
        val minAudioFrames = (seconds * times.audioSampleRate / ExportValidator.AAC_SAMPLES_PER_FRAME).toInt()
        assertWithMessage("cuadros de audio").that(times.audioUs.size).isAtLeast(minAudioFrames)
        assertWithMessage("audio ordenado").that(times.audioUs).isInStrictOrder()
        // El cebado, si el archivo lo trae, queda declarado por el formato y no pasa del retardo.
        if (times.audioUs.first() < 0) {
            assertWithMessage("cebado sin retardo declarado: ${times.audioUs.first()} us").that(times.audioDelayUs).isGreaterThan(0)
            assertThat(times.audioUs.first() + times.audioDelayUs).isAtMost(0)
        }
    }

    @Test
    fun treintaCuadrosDelProyecto() = assertValid(null)

    @Test
    fun veinticuatroCuadros() = assertValid(FrameRate(24))

    @Test
    fun veinticincoCuadros() = assertValid(FrameRate(25))

    @Test
    fun sesentaCuadros() = assertValid(FrameRate(60))
}
