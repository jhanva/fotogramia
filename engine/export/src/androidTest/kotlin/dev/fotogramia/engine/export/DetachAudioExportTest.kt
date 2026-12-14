package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.edit.DetachAudio
import dev.fotogramia.engine.model.edit.EditCommand
import dev.fotogramia.engine.model.edit.EditHistory
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Audio separado y anclado (ADR-0024) medido en el archivo exportado. La fuente es un video de 4 s
 * con silencio los dos primeros segundos y un tono los dos últimos: dónde aparece el tono en la
 * salida dice si el audio quedó sincronizado con su video, y su nivel, si suena una sola vez.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class DetachAudioExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val sourceUs = 4_000_000L

    /** Nivel de un seno de amplitud 0,5 (el de [SyntheticMedia.sineWav]). */
    private val toneRms = 0.5 / Math.sqrt(2.0)

    private fun toneVideo(): MediaRef {
        val file = File(context.cacheDir, "detach/tone-video.mp4")
        if (!file.exists()) {
            val green = SyntheticMedia.imageRef("g", SyntheticMedia.solidPng(context, "detach-green", Color.GREEN))
            val tone = SyntheticMedia.audioRef("tone", SyntheticMedia.sineWav(context, "detach-tone", sourceUs / 2), sourceUs / 2)
            val project = Project(
                id = "tone-video",
                name = "tone-video",
                canvas = SyntheticMedia.canvas(),
                media = listOf(green, tone),
                tracks = listOf(
                    Track("main", TrackKind.VIDEO, listOf(Clip("v", "g", 0, 0, sourceUs))),
                    Track("audio", TrackKind.AUDIO, listOf(Clip("a", "tone", sourceUs / 2, 0, sourceUs / 2))),
                ),
            )
            runBlocking { Media3ExportEngine(context).export(project, file) }
        }
        return MediaRef("tv", Uri.fromFile(file).toString(), MediaKind.VIDEO, sourceUs, SyntheticMedia.WIDTH, SyntheticMedia.HEIGHT, hasAudio = true)
    }

    /** Pista principal [rojo 0-3 s][video 3-7 s] con el audio del video separado. */
    private fun detached(): EditHistory {
        val red = SyntheticMedia.imageRef("r", SyntheticMedia.solidPng(context, "detach-red", Color.RED))
        val video = toneVideo()
        val project = Project(
            id = "detach",
            name = "detach",
            canvas = SyntheticMedia.canvas(),
            media = listOf(red, video),
            tracks = listOf(Track("main", TrackKind.VIDEO, listOf(Clip("rc", "r", 0, 0, 3_000_000), Clip("b", "tv", 3_000_000, 0, sourceUs)))),
        )
        return EditHistory(project).execute(DetachAudio("b", "b-audio", "au"))
    }

    private fun export(name: String, project: Project): File {
        val output = File(context.cacheDir, "detach/$name.mp4")
        runBlocking { Media3ExportEngine(context).export(project, output) }
        return output
    }

    private fun hasAudioTrack(file: File): Boolean {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.absolutePath)
        try {
            return (0 until extractor.trackCount).any { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
        } finally {
            extractor.release()
        }
    }

    private fun rms(file: File, fromUs: Long, toUs: Long) = SyntheticMedia.audioRms(file, fromUs, toUs)

    @Test
    fun elAudioSeparadoSuenaUnaVezYEnSuSitio() {
        val output = export("separado", detached().current)
        val before = rms(output, 3_200_000, 4_800_000)
        val tone = rms(output, 5_200_000, 6_800_000)
        assertWithMessage("silencio=$before tono=$tone").that(before).isLessThan(0.02)
        // Si el video siguiera sonando, el tono sumaría dos veces y pasaría de este nivel.
        assertWithMessage("silencio=$before tono=$tone").that(tone).isWithin(toneRms * 0.3).of(toneRms)
    }

    @Test
    fun alBorrarElClipAnteriorElAudioSigueAlVideo() {
        val output = export("ripple", detached().execute(EditCommand.Delete("rc")).current)
        val silence = rms(output, 200_000, 1_800_000)
        val tone = rms(output, 2_200_000, 3_800_000)
        assertWithMessage("silencio=$silence tono=$tone").that(silence).isLessThan(0.02)
        assertWithMessage("silencio=$silence tono=$tone").that(tone).isWithin(toneRms * 0.3).of(toneRms)
    }

    @Test
    fun alBorrarElAudioSeparadoElVideoQuedaMudo() {
        val project = detached().execute(EditCommand.Delete("b-audio")).current
        assertWithMessage("el proyecto no debería tener sonido").that(project.hasAudibleAudio).isFalse()
        val output = export("sin-audio", project)
        // Sin sonido el export puede salir sin pista de audio; si la tiene, debe ser silencio.
        if (hasAudioTrack(output)) {
            val tone = rms(output, 5_200_000, 6_800_000)
            assertWithMessage("tono=$tone").that(tone).isLessThan(0.02)
        }
    }
}
