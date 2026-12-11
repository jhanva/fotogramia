package dev.fotogramia.feature.export

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.export.ExportQuality
import dev.fotogramia.engine.export.ExportSettings
import dev.fotogramia.engine.export.VideoCodec
import org.junit.Test
import java.time.LocalDateTime

class ExportPlanningTest {

    @Test
    fun `la estimación sigue la tasa de bits con margen`() {
        val settings = ExportSettings(VideoCodec.H264, shortSide = 1080, quality = ExportQuality.STANDARD)
        val oneMinute = ExportPlanning.estimatedBytes(60_000_000, 1920, 1080, 30.0, settings)
        // 6,22 Mbit/s x 1,25 + 0,19 Mbit/s de audio durante 60 s.
        assertThat(oneMinute).isEqualTo(59_760_000)
        assertThat(ExportPlanning.estimatedBytes(120_000_000, 1920, 1080, 30.0, settings)).isEqualTo(2 * oneMinute)
        assertThat(ExportPlanning.estimatedBytes(60_000_000, 1920, 1080, 30.0, settings.copy(shortSide = 2160))).isGreaterThan(3 * oneMinute)
        assertThat(ExportPlanning.estimatedBytes(60_000_000, 1920, 1080, 30.0, settings.copy(videoCodec = VideoCodec.HEVC))).isLessThan(oneMinute)
    }

    @Test
    fun `resoluciones según lo que admite el codificador`() {
        // Un codificador de hasta 1920 x 1080 en cualquier orientación.
        val upTo1080 = { w: Int, h: Int -> maxOf(w, h) <= 1920 && minOf(w, h) <= 1080 }
        assertThat(ExportPlanning.resolutions(1920, 1080, upTo1080)).containsExactly(720, 1080).inOrder()
        assertThat(ExportPlanning.resolutions(1080, 1920, upTo1080)).containsExactly(720, 1080).inOrder()
        // Un lienzo propio añade su lado corto.
        assertThat(ExportPlanning.resolutions(1000, 1000) { _, _ -> true }).containsExactly(720, 1000, 1080, 1440, 2160).inOrder()
        assertThat(ExportPlanning.defaultShortSide(1920, 1080, listOf(720, 1080, 2160))).isEqualTo(1080)
        assertThat(ExportPlanning.defaultShortSide(1920, 1080, listOf(1440, 2160))).isEqualTo(1440)
        assertThat(ExportPlanning.resolutionLabel(2160)).isEqualTo("4K")
    }

    @Test
    fun `el espacio requerido cubre temporal y copia`() {
        assertThat(ExportPlanning.requiredBytes(100)).isEqualTo(200 + 64L * 1024 * 1024)
    }

    @Test
    fun `nombre de archivo con fecha y hora`() {
        assertThat(ExportPlanning.displayName(LocalDateTime.of(2026, 12, 7, 9, 5, 3))).isEqualTo("fotogramia_20261207_090503.mp4")
    }

    @Test
    fun `tamaños legibles`() {
        assertThat(ExportPlanning.formatBytes(150L * 1024 * 1024)).isEqualTo("150 MB")
        assertThat(ExportPlanning.formatBytes(400_000)).isEqualTo("menos de 1 MB")
        assertThat(ExportPlanning.formatBytes(3L * 1024 * 1024 * 1024)).isEqualTo("3.0 GB")
    }

    @Test
    fun `solo audio estima la tasa de AAC y se guarda como m4a`() {
        val bytes = ExportPlanning.estimatedBytes(10_000_000, 1920, 1080, 30.0, ExportSettings(audioOnly = true))
        assertThat(bytes).isEqualTo(240_000L)
        assertThat(ExportPlanning.displayName(java.time.LocalDateTime.of(2026, 12, 11, 9, 5, 7), audioOnly = true)).isEqualTo("fotogramia_20261211_090507.m4a")
    }

    @Test
    fun `los formatos rapidos avisan si el lienzo no encaja`() {
        val vertical = ExportPlanning.PRESETS.first { it.aspectWidth == 9 }
        assertThat(ExportPlanning.presetMismatch(vertical, 1080, 1920)).isNull()
        assertThat(ExportPlanning.presetMismatch(vertical, 1920, 1080)).contains("16:9")
        val any = ExportPlanning.PRESETS.first { it.aspectWidth == 0 }
        assertThat(ExportPlanning.presetMismatch(any, 1000, 333)).isNull()
        assertThat(ExportPlanning.aspectLabel(2520, 1080)).isEqualTo("7:3")
    }
}
