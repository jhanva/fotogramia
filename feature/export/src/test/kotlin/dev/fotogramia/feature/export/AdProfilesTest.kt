package dev.fotogramia.feature.export

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.core.designsystem.SafeZoneGuide
import dev.fotogramia.engine.export.VideoCodec
import org.junit.Test

class AdProfilesTest {

    private fun context(
        canvas: Pair<Int, Int> = 1080 to 1920,
        output: Pair<Int, Int> = canvas,
        durationUs: Long = 30_000_000,
        bitrate: Int = 12_000_000,
        bytes: Long = 50_000_000,
        codec: VideoCodec = VideoCodec.H264,
        rate: FrameRate = FrameRate(30),
        projectRate: FrameRate = FrameRate(30),
    ) = AdContext(canvas.first, canvas.second, output.first, output.second, durationUs, bitrate, bytes, codec, rate, projectRate)

    private fun warnings(profile: AdProfile, context: AdContext) =
        AdProfiles.evaluate(profile, context).filter { it.severity == AdSeverity.WARNING }.map { it.message }

    @Test
    fun `cada perfil usa su guía de zonas seguras`() {
        assertThat(AdProfile.REELS.guide).isEqualTo(SafeZoneGuide.REELS)
        assertThat(AdProfile.TIKTOK.guide).isEqualTo(SafeZoneGuide.TIKTOK)
        assertThat(AdProfile.SHORTS.guide).isEqualTo(SafeZoneGuide.SHORTS)
    }

    @Test
    fun `un 9 16 de 1080 x 1920 de 30 s sin problemas no avisa en ningun perfil`() {
        AdProfile.entries.forEach { profile ->
            val ctx = context(output = if (profile == AdProfile.REELS) 1440 to 2560 else 1080 to 1920)
            assertThat(warnings(profile, ctx)).isEmpty()
        }
    }

    @Test
    fun `Reels pide 9 16 y H264`() {
        assertThat(warnings(AdProfile.REELS, context(canvas = 1920 to 1080, output = 1920 to 1080))).hasSize(1)
        assertThat(warnings(AdProfile.REELS, context(output = 1440 to 2560, codec = VideoCodec.HEVC)).single()).contains("H.264")
    }

    @Test
    fun `Reels avisa de la duración sobre 15 minutos y del tamaño sobre 4 GB`() {
        val ctx = context(output = 1440 to 2560, durationUs = 16 * 60_000_000L, bytes = 4_100_000_000L)
        assertThat(warnings(AdProfile.REELS, ctx)).hasSize(2)
    }

    @Test
    fun `TikTok avisa sobre 10 minutos, 500 MB y bajo 516 kbps`() {
        assertThat(warnings(AdProfile.TIKTOK, context(durationUs = 10 * 60_000_000L + 1))).hasSize(1)
        assertThat(warnings(AdProfile.TIKTOK, context(bytes = 500_000_001L))).hasSize(1)
        assertThat(warnings(AdProfile.TIKTOK, context(bitrate = 515_999)).single()).contains("mínimo")
        assertThat(warnings(AdProfile.TIKTOK, context(bitrate = 516_000))).isEmpty()
    }

    @Test
    fun `TikTok avisa bajo 540 x 960`() {
        assertThat(warnings(AdProfile.TIKTOK, context(canvas = 1080 to 1920, output = 480 to 854)).single()).contains("mínimo")
        assertThat(warnings(AdProfile.TIKTOK, context(canvas = 1080 to 1920, output = 540 to 960))).isEmpty()
    }

    @Test
    fun `Shorts acepta cuadrado y vertical y avisa en horizontal y sobre 3 minutos`() {
        assertThat(warnings(AdProfile.SHORTS, context(canvas = 1080 to 1080, output = 1080 to 1080))).isEmpty()
        assertThat(warnings(AdProfile.SHORTS, context(canvas = 1080 to 1350, output = 1080 to 1350))).isEmpty()
        assertThat(warnings(AdProfile.SHORTS, context(canvas = 1920 to 1080, output = 1920 to 1080)).single()).contains("cuadrado o vertical")
        assertThat(warnings(AdProfile.SHORTS, context(durationUs = 181_000_000)).single()).contains("hasta 3:00")
    }

    @Test
    fun `Shorts compara con la tasa de referencia de YouTube segun la frecuencia`() {
        assertThat(AdProfiles.youtubeReferenceBitrate(1080, highFrameRate = false)).isEqualTo(8_000_000)
        assertThat(AdProfiles.youtubeReferenceBitrate(1080, highFrameRate = true)).isEqualTo(12_000_000)
        assertThat(AdProfiles.youtubeReferenceBitrate(1440, highFrameRate = false)).isEqualTo(16_000_000)
        assertThat(AdProfiles.youtubeReferenceBitrate(2160, highFrameRate = true)).isEqualTo(53_000_000)
        assertThat(AdProfiles.youtubeReferenceBitrate(720, highFrameRate = false)).isNull()
        val low = AdProfiles.evaluate(AdProfile.SHORTS, context(bitrate = 6_000_000))
        assertThat(low.any { it.severity == AdSeverity.NOTE && it.message.contains("recomienda 8.0 Mbps") }).isTrue()
        // A 60 fps la referencia sube a 12 Mbps.
        val high = AdProfiles.evaluate(AdProfile.SHORTS, context(bitrate = 10_000_000, rate = FrameRate(60), projectRate = FrameRate(60)))
        assertThat(high.any { it.message.contains("recomienda 12.0 Mbps") }).isTrue()
    }

    @Test
    fun `subir los cuadros por segundo sobre el proyecto se avisa como nota`() {
        val checks = AdProfiles.evaluate(AdProfile.TIKTOK, context(rate = FrameRate(60)))
        val note = checks.single { it.message.contains("Objetivo de 60 fps sobre los 30 del proyecto") }
        assertThat(note.severity).isEqualTo(AdSeverity.NOTE)
        assertThat(note.message).contains("no asegura")
        val lower = AdProfiles.evaluate(AdProfile.TIKTOK, context(rate = FrameRate(24)))
        assertThat(lower.none { it.message.contains("sobre los 30 del proyecto") }).isTrue()
        val same = AdProfiles.evaluate(AdProfile.TIKTOK, context(rate = FrameRate(30)))
        assertThat(same.none { it.message.contains("sobre los 30 del proyecto") }).isTrue()
    }

    @Test
    fun `subir los cuadros por segundo no afirma que se repitan ni que se creen cuadros`() {
        val messages = AdProfiles.evaluate(AdProfile.TIKTOK, context(rate = FrameRate(60))).map { it.message.lowercase() }
        assertThat(messages.none { it.contains("repite") || it.contains("duplica") || it.contains("se crea") }).isTrue()
    }

    @Test
    fun `Reels presenta el fps fijo como objetivo pendiente de verificar y no como cumplido`() {
        val checks = AdProfiles.evaluate(AdProfile.REELS, context(output = 1440 to 2560))
        val fixed = checks.single { it.message.contains("fps fijo") }
        assertThat(fixed.severity).isNotEqualTo(AdSeverity.OK)
        assertThat(fixed.message).contains("objetivo es 30 fps")
        assertThat(fixed.message).contains("solo se confirma midiendo el archivo exportado")
        assertThat(checks.none { it.severity == AdSeverity.OK && it.message.contains("fps") }).isTrue()
        assertThat(warnings(AdProfile.REELS, context(output = 1440 to 2560))).isEmpty()
    }

    @Test
    fun `el aviso de fps fijo usa la frecuencia elegida y solo aparece en Reels`() {
        val at60 = AdProfiles.evaluate(AdProfile.REELS, context(output = 1440 to 2560, rate = FrameRate(60), projectRate = FrameRate(60)))
        assertThat(at60.single { it.message.contains("fps fijo") }.message).contains("objetivo es 60 fps")
        assertThat(AdProfiles.evaluate(AdProfile.TIKTOK, context()).none { it.message.contains("fps fijo") }).isTrue()
        assertThat(AdProfiles.evaluate(AdProfile.SHORTS, context()).none { it.message.contains("fps fijo") }).isTrue()
    }

    @Test
    fun `las resoluciones recomendadas siguen lo publicado`() {
        assertThat(AdProfile.REELS.preferredShortSide).isEqualTo(1440)
        assertThat(AdProfile.TIKTOK.preferredShortSide).isEqualTo(1080)
        assertThat(AdProfile.SHORTS.preferredShortSide).isEqualTo(1080)
    }
}
