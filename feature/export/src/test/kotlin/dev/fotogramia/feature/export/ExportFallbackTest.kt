package dev.fotogramia.feature.export

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.export.ExportQuality
import dev.fotogramia.engine.export.ExportSettings
import dev.fotogramia.engine.export.VideoCodec
import org.junit.Test

class ExportFallbackTest {

    private val sides = listOf(720, 1080, 1440, 2160)

    @Test
    fun `4K en HEVC baja a 1080p en H264`() {
        assertThat(ExportPlanning.safeFallback(ExportSettings(VideoCodec.HEVC, 2160), 1080, sides)).isEqualTo(1080)
    }

    @Test
    fun `HDR a 1080p pasa a H264 sin cambiar la resolucion`() {
        assertThat(ExportPlanning.safeFallback(ExportSettings(VideoCodec.HEVC, 1080, keepHdr = true), 1080, sides)).isEqualTo(1080)
    }

    @Test
    fun `sin resolucion fija cuenta el lienzo`() {
        assertThat(ExportPlanning.safeFallback(ExportSettings(VideoCodec.H264, null), 2160, sides)).isEqualTo(1080)
    }

    @Test
    fun `ya compatible o solo audio no propone nada`() {
        assertThat(ExportPlanning.safeFallback(ExportSettings(VideoCodec.H264, 1080), 1080, sides)).isNull()
        assertThat(ExportPlanning.safeFallback(ExportSettings(VideoCodec.H264, 720), 1080, sides)).isNull()
        assertThat(ExportPlanning.safeFallback(ExportSettings(audioOnly = true), 1080, sides)).isNull()
        assertThat(ExportPlanning.safeFallback(ExportSettings(VideoCodec.HEVC, 2160), 1080, emptyList())).isNull()
    }

    @Test
    fun `sin 1080p usa la mayor por debajo`() {
        assertThat(ExportPlanning.safeFallback(ExportSettings(VideoCodec.HEVC, 2160), 1080, listOf(480, 720, 2160))).isEqualTo(720)
    }

    @Test
    fun `pistas tras un fallo`() {
        assertThat(failureHint("Falta 1 medio del proyecto: vuelve a enlazarlos en el editor", 1080)).contains("enlazar")
        assertThat(failureHint("Espacio insuficiente: se necesitan 2 GB", 1080)).isEqualTo("Libera espacio o exporta a 1080p, que ocupa menos.")
        assertThat(failureHint("Espacio insuficiente: se necesitan 2 GB", null)).isEqualTo("Libera espacio en el teléfono y vuelve a intentarlo.")
        assertThat(failureHint("El codificador falló", 1080)).startsWith("Prueba con 1080p y H.264")
        assertThat(failureHint("El codificador falló", null)).isNull()
    }

    @Test
    fun `linea de ajustes`() {
        assertThat(ExportPlanning.settingsLine(ExportSettings(VideoCodec.H264, 1080, ExportQuality.HIGH), 1080, 30.0))
            .isEqualTo("1080p · H.264 · 30 fps · Calidad alta")
        assertThat(ExportPlanning.settingsLine(ExportSettings(VideoCodec.HEVC, null, keepHdr = true), 2160, 29.97))
            .isEqualTo("4K · HEVC · 29.97 fps · Calidad normal · HDR")
        assertThat(ExportPlanning.settingsLine(ExportSettings(audioOnly = true), 1080, 30.0)).isEqualTo("M4A · AAC estéreo")
    }
}
