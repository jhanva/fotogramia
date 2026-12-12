package dev.fotogramia.app

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.export.DeviceCodecReport
import dev.fotogramia.engine.export.VideoCodecSupport
import org.junit.Test

class CapabilitySummaryTest {

    private fun encoder(mime: String, k60: Boolean, k30: Boolean = k60, fhd60: Boolean = true, hdr: Boolean = false) =
        VideoCodecSupport(mime, "c2.$mime", hardwareAccelerated = true, supports1080p60 = fhd60, supports4k30 = k30, supports4k60 = k60, hdrEditing = hdr)

    @Test
    fun mismosLimitesSeAgrupanYSeMencionaHdr() {
        val report = DeviceCodecReport(
            encoders = listOf(encoder("video/avc", k60 = true), encoder("video/hevc", k60 = true, hdr = true)),
            decoders = emptyList(),
        )
        assertThat(CapabilitySummary.describe(report))
            .isEqualTo("Este teléfono exporta hasta 4K a 60 cuadros/s en H.264 y HEVC, y conserva HDR en HEVC.")
    }

    @Test
    fun limitesDistintosVanDelMayorAlMenor() {
        val report = DeviceCodecReport(
            encoders = listOf(encoder("video/avc", k60 = false, k30 = false), encoder("video/hevc", k60 = false, k30 = true)),
            decoders = emptyList(),
        )
        assertThat(CapabilitySummary.describe(report))
            .isEqualTo("Este teléfono exporta hasta 4K a 30 cuadros/s en HEVC; hasta 1080p a 60 cuadros/s en H.264.")
    }

    @Test
    fun sinCodificadores() {
        assertThat(CapabilitySummary.describe(DeviceCodecReport(emptyList(), emptyList())))
            .isEqualTo("No se encontró un codificador de video compatible.")
    }
}
