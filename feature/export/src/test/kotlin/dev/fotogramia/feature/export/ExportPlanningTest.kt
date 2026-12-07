package dev.fotogramia.feature.export

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDateTime

class ExportPlanningTest {

    @Test
    fun `la estimación crece con la duración y la resolución`() {
        val oneMinute = ExportPlanning.estimatedBytes(60_000_000, 1920, 1080, 30.0)
        // 1920 x 1080 x 30 x 0,25 = 15,55 Mbit/s + 0,19 Mbit/s de audio durante 60 s.
        assertThat(oneMinute).isEqualTo(118_080_000)
        assertThat(ExportPlanning.estimatedBytes(120_000_000, 1920, 1080, 30.0)).isEqualTo(2 * oneMinute)
        assertThat(ExportPlanning.estimatedBytes(60_000_000, 1080, 1080, 30.0)).isLessThan(oneMinute)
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
        assertThat(ExportPlanning.formatBytes(3L * 1024 * 1024 * 1024)).isEqualTo("3.0 GB")
    }
}
