package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Export de solo sonido (Fase 5): un M4A con la mezcla del proyecto y sin pista de video. */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class AudioOnlyExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun exportaSoloElSonidoConSusSilencios() = runBlocking {
        val durationUs = 3_000_000L
        val image = SyntheticMedia.imageRef("img", SyntheticMedia.solidPng(context, "audio-only-img", Color.GRAY))
        val tone = SyntheticMedia.audioRef("tone", SyntheticMedia.sineWav(context, "audio-only-tone", 1_000_000), 1_000_000)
        val project = Project(
            id = "audio-only",
            name = "audio-only",
            canvas = SyntheticMedia.canvas(),
            media = listOf(image, tone),
            tracks = listOf(
                Track("main", TrackKind.VIDEO, listOf(Clip("m", "img", 0, 0, durationUs))),
                Track("music", TrackKind.AUDIO, listOf(Clip("a", "tone", 1_000_000, 0, 1_000_000))),
            ),
        )
        val output = File(context.cacheDir, "audio-only/out.m4a")
        val outcome = Media3ExportEngine(context).export(project, output, ExportSettings(audioOnly = true))
        assertThat(outcome.file.length()).isGreaterThan(0L)

        val mimes = MediaExtractor().run {
            setDataSource(output.absolutePath)
            val list = (0 until trackCount).map { getTrackFormat(it).getString(MediaFormat.KEY_MIME) }
            release()
            list
        }
        assertThat(mimes).containsExactly("audio/mp4a-latm")

        // Silencio donde solo hay imagen y tono donde suena la pista de audio.
        assertThat(SyntheticMedia.audioRms(output, 200_000, 800_000)).isLessThan(0.01)
        assertThat(SyntheticMedia.audioRms(output, 1_200_000, 1_800_000)).isGreaterThan(0.2)
    }
}
