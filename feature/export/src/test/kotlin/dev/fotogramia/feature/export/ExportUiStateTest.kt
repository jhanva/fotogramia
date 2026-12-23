package dev.fotogramia.feature.export

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.export.ExportQuality
import dev.fotogramia.engine.export.VideoCodec
import org.junit.Test

class ExportUiStateTest {

    private val base = ExportUiState(
        summary = ExportSummary("Viaje", 60_000_000, 1080, 1920, 30.0, hasAudio = true, rate = FrameRate(30)),
        codecs = listOf(VideoCodec.H264, VideoCodec.HEVC),
        resolutions = listOf(720, 1080, 1440, 2160),
        shortSide = 1080,
        quality = ExportQuality.HIGH,
        frameRates = FrameRate.choices(FrameRate(30)),
    )

    @Test
    fun `sin frecuencia elegida se usa la del proyecto`() {
        assertThat(base.effectiveRate).isEqualTo(FrameRate(30))
        assertThat(base.videoBitrate).isEqualTo(12_441_600)
        assertThat(base.settingsLine).contains("30 fps")
    }

    @Test
    fun `la frecuencia elegida cambia la tasa de video y la ficha sin tocar la calidad`() {
        val at60 = base.copy(frameRate = FrameRate(60))
        assertThat(at60.quality).isEqualTo(base.quality)
        assertThat(at60.videoBitrate).isEqualTo(2 * base.videoBitrate)
        assertThat(at60.settingsLine).contains("60 fps")
        assertThat(at60.settingsLine).contains("Calidad alta")
        assertThat(at60.estimatedBytes).isGreaterThan(base.estimatedBytes)
    }

    @Test
    fun `la calidad cambia la tasa de video sin tocar la frecuencia`() {
        val standard = base.copy(quality = ExportQuality.STANDARD)
        assertThat(standard.effectiveRate).isEqualTo(base.effectiveRate)
        assertThat(standard.videoBitrate).isEqualTo(base.videoBitrate / 2)
    }

    @Test
    fun `sin perfil o en solo audio no hay avisos de perfil`() {
        assertThat(base.adChecks).isEmpty()
        assertThat(base.copy(adProfile = AdProfile.TIKTOK, audioOnly = true).adChecks).isEmpty()
    }

    @Test
    fun `los avisos del perfil siguen los ajustes actuales`() {
        val reels = base.copy(adProfile = AdProfile.REELS)
        // A 1080p queda por debajo de los 1440p que recomienda Meta.
        assertThat(AdProfiles.evaluate(AdProfile.REELS, contextOf(reels)).any { it.message.contains("menor que la recomendada (1440p)") }).isTrue()
        assertThat(reels.adChecks.any { it.message.contains("menor que la recomendada (1440p)") }).isTrue()
        val at1440 = reels.copy(shortSide = 1440)
        assertThat(at1440.adChecks.any { it.message.contains("Resolución recomendada (1440p)") }).isTrue()
        assertThat(at1440.copy(codec = VideoCodec.HEVC).adChecks.any { it.severity == AdSeverity.WARNING && it.message.contains("H.264") }).isTrue()
    }

    private fun contextOf(state: ExportUiState): AdContext {
        val (w, h) = state.outputSize!!
        return AdContext(1080, 1920, w, h, state.summary!!.durationUs, state.videoBitrate, state.estimatedBytes, state.codec, state.effectiveRate, FrameRate(30))
    }
}
