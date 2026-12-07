package dev.fotogramia.core.media

import android.graphics.Color
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.engine.model.MediaKind
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.minutes

@UnstableApi
@RunWith(AndroidJUnit4::class)
class MediaProbeTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val probe = ContentMediaProbe(context)

    @Test
    fun imagen_sin_duracion_con_dimensiones() = runTest {
        val png = SyntheticMedia.solidPng(context, "probe-img", Color.RED)
        val probed = probe.probe(Uri.fromFile(png), "m1")
        assertThat(probed.ref.kind).isEqualTo(MediaKind.IMAGE)
        assertThat(probed.ref.width).isEqualTo(SyntheticMedia.WIDTH)
        assertThat(probed.ref.height).isEqualTo(SyntheticMedia.HEIGHT)
        assertThat(probed.ref.durationUs).isEqualTo(0)
        assertThat(probed.ref.fingerprint).startsWith("v1:${png.length()}:")
    }

    @Test
    fun video_con_duracion_y_sin_audio() = runTest(timeout = 2.minutes) {
        val video = SyntheticMedia.solidVideo(context, "probe-video", Color.BLUE, 2_000_000)
        val probed = probe.probe(Uri.fromFile(video), "m2")
        assertThat(probed.ref.kind).isEqualTo(MediaKind.VIDEO)
        assertThat(probed.ref.width).isEqualTo(SyntheticMedia.WIDTH)
        assertThat(probed.ref.height).isEqualTo(SyntheticMedia.HEIGHT)
        assertThat(probed.ref.durationUs).isIn(com.google.common.collect.Range.closed(1_900_000L, 2_100_000L))
        assertThat(probed.ref.hasAudio).isFalse()
    }

    @Test
    fun medio_borrado_se_detecta_como_faltante() = runTest {
        val png = SyntheticMedia.solidPng(context, "probe-missing", Color.GREEN)
        val ref = probe.probe(Uri.fromFile(png), "m3").ref
        val access = ContentMediaAccess(context)
        assertThat(access.missing(listOf(ref))).isEmpty()
        png.delete()
        assertThat(access.missing(listOf(ref))).containsExactly("m3")
    }
}
