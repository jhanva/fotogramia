package dev.fotogramia.core.media

import android.graphics.Color
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.engine.model.FrameRates
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.time.Duration.Companion.minutes

/** La sonda mide la frecuencia real de cada video con los tiempos de sus muestras. */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class FrameRateProbeTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val probe = ContentMediaProbe(context)

    @Test
    fun mideLasFrecuenciasDelEditor() = runTest(timeout = 5.minutes) {
        for (fps in FrameRates.PRESETS) {
            val video = SyntheticMedia.solidVideo(context, "probe-fps-$fps", Color.BLUE, 2_000_000, frameRate = fps)
            val ref = probe.probe(Uri.fromFile(video), "fps$fps").ref
            assertWithMessage("$fps: medida ${ref.frameRateNum}/${ref.frameRateDen}").that(ref.frameRateKnown).isTrue()
            assertWithMessage("$fps: medida ${ref.frameRate}").that(abs(ref.frameRate - fps) / fps).isLessThan(0.02)
            assertThat(FrameRates.nearestPreset(ref.frameRate)).isEqualTo(fps)
        }
    }

    @Test
    fun midePorSeparadoUnVideoYaGuardadoSinFrecuencia() = runTest(timeout = 5.minutes) {
        val video = SyntheticMedia.solidVideo(context, "probe-fps-stored", Color.GREEN, 2_000_000, frameRate = 25)
        // Como un medio importado antes de medir: la referencia no trae frecuencia.
        val stored = probe.probe(Uri.fromFile(video), "stored").ref.copy(frameRateNum = 0, frameRateDen = 1)
        assertThat(stored.frameRateKnown).isFalse()
        val rate = probe.probeFrameRate(stored)
        assertThat(rate).isNotNull()
        assertThat(abs(rate!!.fps - 25) / 25).isLessThan(0.02)
    }

    @Test
    fun midePorSeparadoFallaSinPistaDeVideoOSinArchivo() = runTest {
        val png = SyntheticMedia.solidPng(context, "probe-fps-img2", Color.RED)
        val image = probe.probe(Uri.fromFile(png), "img2").ref
        assertThrows(MediaProbeException::class.java) { runBlocking { probe.probeFrameRate(image) } }
        val missing = image.copy(kind = dev.fotogramia.engine.model.MediaKind.VIDEO, uri = Uri.fromFile(java.io.File(context.cacheDir, "no-existe.mp4")).toString())
        assertThrows(MediaProbeException::class.java) { runBlocking { probe.probeFrameRate(missing) } }
    }

    @Test
    fun unaImagenNoTieneFrecuencia() = runTest {
        val png = SyntheticMedia.solidPng(context, "probe-fps-img", Color.RED)
        val ref = probe.probe(Uri.fromFile(png), "img").ref
        assertThat(ref.frameRateKnown).isFalse()
        assertThat(ref.frameRate).isEqualTo(0.0)
    }
}
