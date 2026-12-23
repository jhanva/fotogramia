package dev.fotogramia.feature.export

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.export.ExportFormat
import dev.fotogramia.engine.export.ExportQuality
import dev.fotogramia.engine.export.ExportSettings
import dev.fotogramia.engine.export.VideoCodec
import dev.fotogramia.engine.model.FrameRates
import org.junit.Test

/** Selección de perfiles, cuadros por segundo y tasa de video manual, en JVM y sin dispositivo. */
class ExportSelectionTest {

    private val projectRate = FrameRate(30)
    private val rates = (listOf(projectRate) + FrameRate.OPTIONS).distinct()

    /** Dispositivo que codifica H.264 hasta [h264Max] de lado corto y HEVC hasta [hevcMax]. */
    private fun selection(
        h264Sides: List<Int> = listOf(720, 1080, 1440, 2160),
        hevcSides: List<Int> = listOf(720, 1080, 1440, 2160),
        h264NoSixtyAbove: Int? = null,
        deviceMax: Map<Pair<EncoderKey, Int>, Int> = emptyMap(),
    ): ExportSelection {
        val table = buildMap {
            for (codec in VideoCodec.entries) for (hdr in listOf(false, true)) for (rate in rates) {
                if (hdr && codec != VideoCodec.HEVC) continue
                var sides = if (codec == VideoCodec.H264) h264Sides else hevcSides
                if (codec == VideoCodec.H264 && h264NoSixtyAbove != null && rate.value > 30.5) sides = sides.filter { it <= h264NoSixtyAbove }
                put(EncoderKey(codec, hdr, rate), sides)
            }
        }
        return ExportSelection(table, deviceMax, projectRate)
    }

    private fun opened(selection: ExportSelection, hdr: HdrOption? = null): ExportUiState = selection.withResolutions(
        ExportUiState(
            summary = ExportSummary("Anuncio", 30_000_000, 1080, 1920, 30.0, hasAudio = true, rate = projectRate),
            codecs = listOf(VideoCodec.H264, VideoCodec.HEVC),
            hdr = hdr,
            h264Resolutions = listOf(720, 1080, 1440, 2160),
        ),
    )

    // --- Opciones de cuadros por segundo unificadas con el editor ---

    @Test
    fun `las frecuencias del export son las del editor`() {
        assertThat(FrameRate.OPTIONS.map { it.num }).containsExactlyElementsIn(FrameRates.PRESETS).inOrder()
        assertThat(FrameRate.OPTIONS.all { it.den == 1 }).isTrue()
    }

    // --- 1440p ---

    @Test
    fun `1440p se ofrece y sale 1440 x 2560 en un lienzo vertical de 1080 x 1920`() {
        val state = opened(selection())
        assertThat(state.resolutions).containsExactly(720, 1080, 1440, 2160).inOrder()
        val at1440 = selection().resolution(state, 1440)
        assertThat(at1440.shortSide).isEqualTo(1440)
        assertThat(at1440.outputSize).isEqualTo(1440 to 2560)
        assertThat(ExportPlanning.resolutionLabel(1440)).isEqualTo("1440p")
        assertThat(at1440.settingsLine).startsWith("1440p")
    }

    @Test
    fun `1440p no se puede elegir si el dispositivo no lo codifica`() {
        val sel = selection(h264Sides = listOf(720, 1080))
        val state = opened(sel)
        assertThat(state.resolutions).containsExactly(720, 1080).inOrder()
        assertThat(sel.resolution(state, 1440)).isEqualTo(state)
    }

    @Test
    fun `el perfil Reels elige 1440p si se puede y la mayor por debajo si no`() {
        val full = selection()
        val reels = full.profile(opened(full), AdProfile.REELS)
        assertThat(reels.shortSide).isEqualTo(1440)
        assertThat(reels.codec).isEqualTo(VideoCodec.H264)
        assertThat(reels.quality).isEqualTo(ExportQuality.HIGH)
        assertThat(reels.adChecks.any { it.message.contains("Resolución recomendada (1440p)") }).isTrue()

        val limited = selection(h264Sides = listOf(720, 1080))
        val fallback = limited.profile(opened(limited), AdProfile.REELS)
        assertThat(fallback.shortSide).isEqualTo(1080)
        assertThat(fallback.adChecks.any { it.message.contains("menor que la recomendada (1440p)") }).isTrue()
    }

    @Test
    fun `los perfiles TikTok y Shorts eligen 1080p`() {
        val sel = selection()
        assertThat(sel.profile(opened(sel), AdProfile.TIKTOK).shortSide).isEqualTo(1080)
        assertThat(sel.profile(opened(sel), AdProfile.SHORTS).shortSide).isEqualTo(1080)
    }

    @Test
    fun `un perfil conserva la frecuencia elegida y su resolucion sigue al dispositivo a esa frecuencia`() {
        // H.264 a 60 cuadros solo hasta 1080p: Reels a 60 baja de 1440p a 1080p.
        val sel = selection(h264NoSixtyAbove = 1080)
        val at60 = sel.frameRate(opened(sel), FrameRate(60))
        assertThat(at60.frameRate).isEqualTo(FrameRate(60))
        val reels = sel.profile(at60, AdProfile.REELS)
        assertThat(reels.frameRate).isEqualTo(FrameRate(60))
        assertThat(reels.shortSide).isEqualTo(1080)
        // A 30 cuadros (el del proyecto) sí hay 1440p.
        assertThat(sel.profile(opened(sel), AdProfile.REELS).shortSide).isEqualTo(1440)
    }

    // --- Cuadros por segundo independientes ---

    @Test
    fun `los cuadros por segundo no cambian la calidad ni la tasa manual pedida`() {
        val sel = selection()
        val manual = sel.customBitrate(sel.manualBitrate(opened(sel), true), 10.0)
        val at60 = sel.frameRate(manual, FrameRate(60))
        assertThat(at60.quality).isEqualTo(manual.quality)
        assertThat(at60.customBitrateMbps).isEqualTo(10.0)
        assertThat(at60.videoBitrate).isEqualTo(10_000_000)
        // La automática sí sube con los cuadros.
        val auto60 = sel.frameRate(opened(sel), FrameRate(60))
        assertThat(auto60.videoBitrate).isEqualTo(2 * opened(sel).videoBitrate)
    }

    @Test
    fun `elegir cuadros por segundo solo acepta los que codifica el dispositivo`() {
        val sel = selection(h264NoSixtyAbove = 0)
        val state = opened(sel)
        assertThat(state.frameRates).doesNotContain(FrameRate(60))
        assertThat(state.frameRates).doesNotContain(FrameRate(50))
        assertThat(sel.frameRate(state, FrameRate(60))).isEqualTo(state)
        // Con HEVC a 60 hay, y al volver a H.264 la frecuencia se descarta.
        val hevc = sel.frameRate(sel.codec(state, VideoCodec.HEVC), FrameRate(60))
        assertThat(hevc.frameRate).isEqualTo(FrameRate(60))
        val back = sel.codec(hevc, VideoCodec.H264)
        assertThat(back.frameRate).isNull()
        // Las resoluciones salen con la frecuencia del proyecto, no con la descartada.
        assertThat(back.resolutions).containsExactly(720, 1080, 1440, 2160).inOrder()
        assertThat(back.shortSide).isNotNull()
    }

    // --- Tasa manual ---

    @Test
    fun `la tasa es automatica por defecto y la manual parte de la automatica`() {
        val sel = selection()
        val state = sel.quality(opened(sel), ExportQuality.HIGH)
        assertThat(state.customBitrateMbps).isNull()
        assertThat(state.settings.customBitrateMbps).isNull()
        val manual = sel.manualBitrate(state, true)
        assertThat(manual.customBitrateMbps).isEqualTo(12.4)
        assertThat(manual.settings.customBitrateMbps).isEqualTo(12.4)
        assertThat(manual.videoBitrate).isEqualTo(12_400_000)
        assertThat(sel.manualBitrate(manual, false).customBitrateMbps).isNull()
        assertThat(sel.manualBitrate(manual, false).videoBitrate).isEqualTo(state.videoBitrate)
    }

    @Test
    fun `la tasa manual se redondea a una decima y se lleva al rango`() {
        val sel = selection()
        val state = sel.manualBitrate(opened(sel), true)
        val range = state.bitrateRange!!
        assertThat(sel.customBitrate(state, 8.04).customBitrateMbps).isEqualTo(8.0)
        assertThat(sel.customBitrate(state, 0.01).customBitrateMbps).isEqualTo(range.minMbps)
        assertThat(sel.customBitrate(state, 5_000.0).customBitrateMbps).isEqualTo(range.maxMbps)
        assertThat(range.minMbps).isEqualTo(1.3)
        assertThat(range.maxMbps).isEqualTo(24.8)
    }

    @Test
    fun `una tasa que no es un numero positivo se ignora`() {
        val sel = selection()
        val state = sel.customBitrate(sel.manualBitrate(opened(sel), true), 9.0)
        for (bad in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            assertThat(sel.customBitrate(state, bad)).isEqualTo(state)
        }
    }

    @Test
    fun `cambiar la resolucion o el codec lleva la tasa manual al rango nuevo`() {
        val sel = selection()
        val at1440 = sel.resolution(opened(sel), 1440)
        val high = sel.customBitrate(sel.manualBitrate(at1440, true), 40.0)
        assertThat(high.customBitrateMbps).isEqualTo(40.0)
        // Con 720p el maximo baja: 720 x 1280 x 30 x 0,4 = 11 Mbps.
        val at720 = sel.resolution(high, 720)
        assertThat(at720.customBitrateMbps).isEqualTo(at720.bitrateRange!!.maxMbps)
        assertThat(at720.customBitrateMbps).isEqualTo(11.0)
        assertThat(at720.videoBitrate).isEqualTo(11_000_000)
        // Con HEVC el rango es 0,6 veces menor y 40 Mbps a 1440p tampoco cabe.
        val hevc = sel.codec(high, VideoCodec.HEVC)
        assertThat(hevc.customBitrateMbps).isEqualTo(hevc.bitrateRange!!.maxMbps)
        assertThat(hevc.customBitrateMbps).isLessThan(40.0)
        // Un valor que sigue cabiendo no se toca.
        val small = sel.customBitrate(sel.manualBitrate(opened(sel), true), 6.0)
        assertThat(sel.codec(small, VideoCodec.HEVC).customBitrateMbps).isEqualTo(6.0)
    }

    @Test
    fun `cambiar los cuadros por segundo lleva la tasa manual al rango de esa frecuencia`() {
        val sel = selection()
        val state = sel.customBitrate(sel.manualBitrate(sel.resolution(opened(sel), 1440), true), 40.0)
        // 1440 x 2560 a 24 cuadros: maximo 35,3 Mbps.
        val at24 = sel.frameRate(state, FrameRate(24))
        assertThat(at24.customBitrateMbps).isEqualTo(at24.bitrateRange!!.maxMbps)
        assertThat(at24.customBitrateMbps).isEqualTo(35.3)
        val at60 = sel.frameRate(state, FrameRate(60))
        assertThat(at60.customBitrateMbps).isEqualTo(40.0)
    }

    @Test
    fun `el maximo del codificador limita el rango y la tasa manual`() {
        val key = EncoderKey(VideoCodec.H264, false, projectRate)
        val sel = selection(deviceMax = mapOf((key to 1440) to 20_000_000, (key to 1080) to 12_000_000))
        val at1440 = sel.resolution(opened(sel), 1440)
        assertThat(at1440.deviceMaxBitrate).isEqualTo(20_000_000)
        assertThat(at1440.bitrateRange!!.maxBitsPerSecond).isEqualTo(20_000_000)
        val manual = sel.customBitrate(sel.manualBitrate(at1440, true), 30.0)
        assertThat(manual.customBitrateMbps).isEqualTo(20.0)
        // Al bajar a 1080p el maximo del codificador es 12 Mbps.
        val at1080 = sel.resolution(manual, 1080)
        assertThat(at1080.deviceMaxBitrate).isEqualTo(12_000_000)
        assertThat(at1080.customBitrateMbps).isEqualTo(12.0)
        // Para 720p el codificador no informa maximo: manda el rango propio.
        assertThat(sel.resolution(manual, 720).deviceMaxBitrate).isNull()
    }

    @Test
    fun `perfiles y formatos rapidos vuelven a la tasa automatica`() {
        val sel = selection()
        val manual = sel.customBitrate(sel.manualBitrate(opened(sel), true), 9.0)
        assertThat(sel.profile(manual, AdProfile.REELS).customBitrateMbps).isNull()
        assertThat(sel.preset(manual, ExportPlanning.PRESETS.first()).customBitrateMbps).isNull()
        // Quitar el perfil no toca la tasa que se haya puesto después.
        val withProfile = sel.customBitrate(sel.manualBitrate(sel.profile(opened(sel), AdProfile.TIKTOK), true), 9.0)
        assertThat(sel.profile(withProfile, null).customBitrateMbps).isEqualTo(9.0)
    }

    @Test
    fun `elegir una calidad vuelve a la tasa automatica`() {
        val sel = selection()
        val manual = sel.customBitrate(sel.manualBitrate(opened(sel), true), 9.0)
        val standard = sel.quality(manual, ExportQuality.STANDARD)
        assertThat(standard.customBitrateMbps).isNull()
        assertThat(standard.videoBitrate).isEqualTo(standard.automaticBitrate)
    }

    @Test
    fun `reintentar con lo compatible quita la tasa manual y la frecuencia elegida`() {
        val sel = selection()
        val manual = sel.customBitrate(sel.manualBitrate(sel.frameRate(sel.resolution(opened(sel), 2160), FrameRate(60)), true), 60.0)
        val retry = sel.retryCompatible(manual, 1080)
        assertThat(retry.codec).isEqualTo(VideoCodec.H264)
        assertThat(retry.shortSide).isEqualTo(1080)
        assertThat(retry.frameRate).isNull()
        assertThat(retry.customBitrateMbps).isNull()
    }

    @Test
    fun `la tasa manual no cuenta en solo audio`() {
        val sel = selection()
        val state = sel.customBitrate(sel.manualBitrate(opened(sel), true), 9.0).copy(audioOnly = true)
        assertThat(state.settings.customBitrateMbps).isNull()
        assertThat(sel.customBitrate(state, 5.0)).isEqualTo(state)
    }

    // --- Estimación y ficha ---

    @Test
    fun `la estimacion usa la tasa manual con el margen de siempre`() {
        val auto = ExportSettings(VideoCodec.H264, shortSide = 1080, quality = ExportQuality.HIGH)
        val manual = auto.copy(customBitrateMbps = 8.0)
        // 8 Mbps x 1,25 + 0,192 Mbps de audio durante 60 s.
        assertThat(ExportPlanning.estimatedBytes(60_000_000, 1080, 1920, 30.0, manual)).isEqualTo(((8_000_000 * 1.25 + 192_000) * 60 / 8).toLong())
        assertThat(ExportPlanning.estimatedBytes(60_000_000, 1080, 1920, 30.0, manual))
            .isLessThan(ExportPlanning.estimatedBytes(60_000_000, 1080, 1920, 30.0, auto))
        // Doblar la tasa casi dobla el tamano.
        val doubled = ExportPlanning.estimatedBytes(60_000_000, 1080, 1920, 30.0, manual.copy(customBitrateMbps = 16.0))
        assertThat(doubled.toDouble() / ExportPlanning.estimatedBytes(60_000_000, 1080, 1920, 30.0, manual)).isWithin(0.02).of(1.97)
        // Solo audio ignora la tasa de video.
        assertThat(ExportPlanning.estimatedBytes(60_000_000, 1080, 1920, 30.0, manual.copy(audioOnly = true)))
            .isEqualTo(ExportPlanning.estimatedBytes(60_000_000, 1080, 1920, 30.0, ExportSettings(audioOnly = true)))
    }

    @Test
    fun `la ficha muestra la tasa manual en lugar de la calidad y la automatica no cambia`() {
        val auto = ExportSettings(VideoCodec.H264, 1440, ExportQuality.HIGH)
        assertThat(ExportPlanning.settingsLine(auto, 1080, 30.0)).isEqualTo("1440p · H.264 · 30 fps · Calidad alta")
        assertThat(ExportPlanning.settingsLine(auto.copy(customBitrateMbps = 16.0), 1080, 60.0))
            .isEqualTo("1440p · H.264 · 60 fps · Tasa manual 16.0 Mbps")
    }

    @Test
    fun `los avisos del perfil usan la tasa manual`() {
        val sel = selection()
        val shorts = sel.profile(opened(sel), AdProfile.SHORTS)
        // 1080p a 30 cuadros: YouTube recomienda 8 Mbps; la automatica alta (12,4) la supera.
        assertThat(shorts.adChecks.any { it.message.contains("YouTube recomienda") }).isFalse()
        val low = sel.customBitrate(sel.manualBitrate(shorts, true), 3.0)
        assertThat(low.adChecks.any { it.message.contains("YouTube recomienda 8.0 Mbps a 1080p; sale 3.0 Mbps") }).isTrue()
        // TikTok pide 516 kbps o más: el mínimo seguro propio (1,3 Mbps a 1080p) no cae por debajo.
        val tiktok = sel.profile(opened(sel), AdProfile.TIKTOK)
        val lowest = sel.customBitrate(sel.manualBitrate(tiktok, true), 0.1)
        assertThat(lowest.videoBitrate).isEqualTo(1_300_000)
        assertThat(lowest.adChecks.none { it.message.contains("bajo el mínimo") }).isTrue()
    }

    @Test
    fun `la tasa pedida coincide con la que usa el motor`() {
        val sel = selection()
        val state = sel.customBitrate(sel.manualBitrate(sel.resolution(opened(sel), 1440), true), 22.5)
        val (w, h) = state.outputSize!!
        assertThat(ExportFormat.requestedBitrate(w, h, state.effectiveRate.value, state.settings)).isEqualTo(state.videoBitrate)
        assertThat(state.videoBitrate).isEqualTo(22_500_000)
    }
}
