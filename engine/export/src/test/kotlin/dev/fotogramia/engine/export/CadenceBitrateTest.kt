package dev.fotogramia.engine.export

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.FrameGrid
import org.junit.Test

/**
 * La tasa de bits se calcula con la frecuencia del lienzo, que es la que el control de cadencia
 * impone al archivo, y no con la que entrega la fuente (149 cuadros por segundo en el caso medido).
 */
class CadenceBitrateTest {

    private fun bitrate(grid: FrameGrid, codec: VideoCodec = VideoCodec.H264) =
        ExportFormat.videoBitrate(1080, 1920, grid.fps, codec, ExportQuality.STANDARD)

    @Test
    fun `la tasa sigue a la rejilla y no a la fuente`() {
        val at30 = bitrate(FrameGrid(30, 1))
        val at60 = bitrate(FrameGrid(60, 1))
        assertThat(at60.toDouble() / at30).isWithin(0.0001).of(2.0)
        // Con la fuente a 149 cuadros por segundo la tasa habría sido casi cinco veces la de 30.
        val raw = ExportFormat.videoBitrate(1080, 1920, 59.65 * 2.5, VideoCodec.H264, ExportQuality.STANDARD)
        assertThat(raw.toDouble() / at30).isWithin(0.01).of(4.97)
    }

    @Test
    fun `las fracciones dan tasas continuas con sus enteras`() {
        assertThat(bitrate(FrameGrid(30000, 1001)).toDouble() / bitrate(FrameGrid(30, 1))).isWithin(0.0011).of(1.0)
        assertThat(bitrate(FrameGrid(60000, 1001)).toDouble() / bitrate(FrameGrid(60, 1))).isWithin(0.0011).of(1.0)
        assertThat(bitrate(FrameGrid(24000, 1001))).isLessThan(bitrate(FrameGrid(24, 1)))
    }

    @Test
    fun `cada frecuencia del editor da una tasa positiva y creciente`() {
        val rates = listOf(24, 25, 30, 50, 60).map { bitrate(FrameGrid(it, 1)) }
        assertThat(rates).isInStrictOrder()
        assertThat(rates.first()).isGreaterThan(0)
        // HEVC a 60 sigue necesitando menos que H.264 a 60.
        assertThat(bitrate(FrameGrid(60, 1), VideoCodec.HEVC)).isLessThan(bitrate(FrameGrid(60, 1)))
    }
}
