package dev.fotogramia.engine.export

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Tasa de video manual: rango seguro, validación y relación con la automática (sin Android). */
class ExportBitrateTest {

    private fun range(width: Int, height: Int, fps: Double, codec: VideoCodec = VideoCodec.H264, deviceMax: Int? = null) =
        ExportFormat.safeBitrateRange(width, height, fps, codec, deviceMax)

    @Test
    fun `sin tasa manual la pedida es la automatica de la calidad`() {
        val auto = ExportFormat.videoBitrate(1080, 1920, 30.0, VideoCodec.H264, ExportQuality.HIGH)
        assertThat(ExportFormat.requestedBitrate(1080, 1920, 30.0, ExportSettings(quality = ExportQuality.HIGH))).isEqualTo(auto)
        assertThat(auto).isEqualTo(12_441_600)
    }

    @Test
    fun `con tasa manual la pedida son los Mbps elegidos y la calidad no cuenta`() {
        val manual = ExportSettings(quality = ExportQuality.STANDARD, customBitrateMbps = 18.5)
        assertThat(ExportFormat.requestedBitrate(1080, 1920, 30.0, manual)).isEqualTo(18_500_000)
        assertThat(ExportFormat.requestedBitrate(1080, 1920, 30.0, manual.copy(quality = ExportQuality.HIGH))).isEqualTo(18_500_000)
    }

    @Test
    fun `el rango deja dentro las tasas automaticas de las dos calidades`() {
        for ((w, h, fps) in listOf(Triple(720, 1280, 24.0), Triple(1080, 1920, 30.0), Triple(1440, 2560, 60.0), Triple(2160, 3840, 60.0))) {
            for (codec in VideoCodec.entries) {
                val range = range(w, h, fps, codec)
                for (quality in ExportQuality.entries) {
                    assertThat(ExportFormat.videoBitrate(w, h, fps, codec, quality) in range).isTrue()
                }
            }
        }
    }

    @Test
    fun `1440p vertical a 30 y 60 cuadros incluye lo que YouTube recomienda`() {
        // 1440 x 2560: 16 Mbps a 30 cuadros y 24 Mbps a 60 (AdProfiles.youtubeReferenceBitrate).
        assertThat(ExportFormat.outputSize(1080, 1920, 1440)).isEqualTo(1440 to 2560)
        assertThat(16_000_000 in range(1440, 2560, 30.0)).isTrue()
        assertThat(24_000_000 in range(1440, 2560, 60.0)).isTrue()
        assertThat(16_000_000 in range(1440, 2560, 30.0, VideoCodec.HEVC)).isTrue()
        // 1440p no cabe en el rango de 1080p: pide mas bits.
        assertThat(range(1440, 2560, 30.0).maxBitsPerSecond).isGreaterThan(range(1080, 1920, 30.0).maxBitsPerSecond)
        assertThat(range(1440, 2560, 30.0).minBitsPerSecond).isGreaterThan(range(1080, 1920, 30.0).minBitsPerSecond)
    }

    @Test
    fun `el rango crece con la resolucion y los cuadros y HEVC pide menos`() {
        val base = range(1080, 1920, 30.0)
        assertThat(range(1080, 1920, 60.0).maxBitsPerSecond).isAtLeast(2 * base.maxBitsPerSecond - 100_000)
        assertThat(range(2160, 3840, 30.0).maxBitsPerSecond).isGreaterThan(base.maxBitsPerSecond)
        assertThat(range(1080, 1920, 30.0, VideoCodec.HEVC).maxBitsPerSecond).isLessThan(base.maxBitsPerSecond)
    }

    @Test
    fun `los extremos son multiplos de 100 kbps y el minimo nunca baja de 500 kbps`() {
        val tiny = range(160, 90, 24.0)
        assertThat(tiny.minBitsPerSecond).isEqualTo(500_000)
        assertThat(tiny.maxBitsPerSecond).isAtLeast(tiny.minBitsPerSecond)
        val normal = range(1080, 1920, 30.0)
        assertThat(normal.minBitsPerSecond % 100_000).isEqualTo(0)
        assertThat(normal.maxBitsPerSecond % 100_000).isEqualTo(0)
        // 1080 x 1920 x 30 x 0,02 = 1,24 Mbps, que sube a 1,3; el maximo es 24,88 Mbps, que baja a 24,8.
        assertThat(normal.minBitsPerSecond).isEqualTo(1_300_000)
        assertThat(normal.maxBitsPerSecond).isEqualTo(24_800_000)
    }

    @Test
    fun `el maximo del codificador recorta el rango y lo mantiene valido`() {
        assertThat(range(1440, 2560, 30.0, deviceMax = 20_000_000).maxBitsPerSecond).isEqualTo(20_000_000)
        // Un maximo mayor que el propio no lo agranda.
        assertThat(range(1080, 1920, 30.0, deviceMax = 500_000_000).maxBitsPerSecond).isEqualTo(24_800_000)
        // Un maximo menor que el minimo propio baja tambien el minimo: el rango sigue siendo valido.
        val squeezed = range(1080, 1920, 30.0, deviceMax = 1_000_000)
        assertThat(squeezed).isEqualTo(BitrateRange(1_000_000, 1_000_000))
        // Un valor sin sentido del codificador se ignora.
        assertThat(range(1080, 1920, 30.0, deviceMax = 0)).isEqualTo(range(1080, 1920, 30.0))
    }

    @Test
    fun `la validacion rechaza lo que no es numero positivo o sale del rango`() {
        val range = range(1080, 1920, 30.0)
        assertThat(ExportFormat.bitrateError(null, range)).isNull()
        assertThat(ExportFormat.bitrateError(12.0, range)).isNull()
        assertThat(ExportFormat.bitrateError(1.3, range)).isNull()
        assertThat(ExportFormat.bitrateError(24.8, range)).isNull()
        assertThat(ExportFormat.bitrateError(0.0, range)).contains("positivo")
        assertThat(ExportFormat.bitrateError(-3.0, range)).contains("positivo")
        assertThat(ExportFormat.bitrateError(Double.NaN, range)).contains("positivo")
        assertThat(ExportFormat.bitrateError(Double.POSITIVE_INFINITY, range)).contains("positivo")
        assertThat(ExportFormat.bitrateError(0.4, range)).contains("mínima")
        assertThat(ExportFormat.bitrateError(24.9, range)).contains("máxima")
        assertThat(ExportFormat.bitrateError(24.9, range)).contains("24.8 Mbps")
    }

    @Test
    fun `la conversion entre Mbps y bits por segundo es redonda y no desborda`() {
        assertThat(ExportFormat.mbpsToBps(12.4)).isEqualTo(12_400_000)
        assertThat(ExportFormat.mbpsToBps(0.1 + 0.2)).isEqualTo(300_000)
        assertThat(ExportFormat.mbpsToBps(1e12)).isEqualTo(Int.MAX_VALUE)
        assertThat(ExportFormat.mbpsToBps(-5.0)).isEqualTo(0)
        assertThat(ExportFormat.bpsToMbps(18_500_000)).isEqualTo(18.5)
    }

    @Test
    fun `el rango rechaza extremos invalidos y recorta valores`() {
        val range = BitrateRange(1_000_000, 5_000_000)
        assertThat(range.coerce(10)).isEqualTo(1_000_000)
        assertThat(range.coerce(9_000_000)).isEqualTo(5_000_000)
        assertThat(range.coerce(3_000_000)).isEqualTo(3_000_000)
        assertThat(range.minMbps).isEqualTo(1.0)
        assertThat(range.maxMbps).isEqualTo(5.0)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { BitrateRange(5_000_000, 1_000_000) }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { BitrateRange(0, 1_000_000) }
    }
}
