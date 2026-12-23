package dev.fotogramia.feature.export

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Project
import org.junit.Test

class ExportFrameRateTest {

    private val project = Project(id = "p", name = "p", canvas = Canvas(1080, 1920, frameRateNum = 30000, frameRateDen = 1001))

    @Test
    fun `la copia lleva la frecuencia elegida y el proyecto original no cambia`() {
        val exported = ExportPlanning.withFrameRate(project, FrameRate(60))
        assertThat(exported.canvas.frameRateNum).isEqualTo(60)
        assertThat(exported.canvas.frameRateDen).isEqualTo(1)
        // Nada más cambia: mismo lienzo, mismas pistas.
        assertThat(exported.canvas.width).isEqualTo(1080)
        assertThat(exported.canvas.height).isEqualTo(1920)
        assertThat(exported.tracks).isEqualTo(project.tracks)
        assertThat(exported).isNotSameInstanceAs(project)
        // El original sigue en 29,97.
        assertThat(project.canvas.frameRateNum).isEqualTo(30000)
        assertThat(project.canvas.frameRateDen).isEqualTo(1001)
    }

    @Test
    fun `sin frecuencia elegida o con la misma se usa el proyecto tal cual`() {
        assertThat(ExportPlanning.withFrameRate(project, null)).isSameInstanceAs(project)
        assertThat(ExportPlanning.withFrameRate(project, FrameRate(30000, 1001))).isSameInstanceAs(project)
        // 60000/2002 es la misma frecuencia que 30000/1001 en forma no reducida.
        assertThat(ExportPlanning.withFrameRate(project, FrameRate.reduce(60000, 2002))).isSameInstanceAs(project)
    }

    @Test
    fun `las frecuencias se reducen y se rotulan`() {
        assertThat(FrameRate.reduce(60, 2)).isEqualTo(FrameRate(30))
        assertThat(FrameRate(30).label).isEqualTo("30")
        assertThat(FrameRate(30000, 1001).label).isEqualTo("29.97")
        assertThat(FrameRate.of(project)).isEqualTo(FrameRate(30000, 1001))
    }

    @Test
    fun `las opciones omiten la frecuencia del proyecto`() {
        assertThat(FrameRate.choices(FrameRate(30)).map { it.label }).containsExactly("24", "25", "50", "60").inOrder()
        assertThat(FrameRate.choices(FrameRate(30000, 1001)).map { it.label }).containsExactly("24", "25", "30", "50", "60").inOrder()
    }

    @Test
    fun `la tasa de video a igual calidad crece con los cuadros`() {
        // Misma calidad y resolución: 60 fps pide el doble de bits que 30 fps (fórmula del motor, ADR-0020).
        val at30 = dev.fotogramia.engine.export.ExportFormat.videoBitrate(1080, 1920, 30.0, dev.fotogramia.engine.export.VideoCodec.H264, dev.fotogramia.engine.export.ExportQuality.HIGH)
        val at60 = dev.fotogramia.engine.export.ExportFormat.videoBitrate(1080, 1920, 60.0, dev.fotogramia.engine.export.VideoCodec.H264, dev.fotogramia.engine.export.ExportQuality.HIGH)
        assertThat(at60).isEqualTo(2 * at30)
        assertThat(ExportPlanning.bitrateLabel(at30)).isEqualTo("12.4 Mbps")
        assertThat(ExportPlanning.bitrateLabel(500_000)).isEqualTo("500 kbps")
    }
}
