package dev.fotogramia.engine.export

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Background
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.EffectInstance
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType
import org.junit.Test

class ExportFormatTest {

    @Test
    fun `el tamaño de salida conserva la proporción y redondea a pares`() {
        assertThat(ExportFormat.outputSize(1920, 1080, 2160)).isEqualTo(3840 to 2160)
        assertThat(ExportFormat.outputSize(1080, 1920, 720)).isEqualTo(720 to 1280)
        assertThat(ExportFormat.outputSize(1080, 1350, 2160)).isEqualTo(2160 to 2700)
        // 21:9 a 720: 1680 x 720.
        assertThat(ExportFormat.outputSize(2520, 1080, 720)).isEqualTo(1680 to 720)
        assertThat(ExportFormat.outputSize(1920, 1080, null)).isEqualTo(1920 to 1080)
    }

    @Test
    fun `la tasa de bits crece con la calidad y HEVC pide menos`() {
        val h264 = ExportFormat.videoBitrate(1920, 1080, 30.0, VideoCodec.H264, ExportQuality.STANDARD)
        assertThat(h264).isEqualTo(6_220_800)
        assertThat(ExportFormat.videoBitrate(1920, 1080, 30.0, VideoCodec.H264, ExportQuality.HIGH)).isEqualTo(2 * h264)
        assertThat(ExportFormat.videoBitrate(1920, 1080, 30.0, VideoCodec.HEVC, ExportQuality.STANDARD)).isEqualTo((h264 * 0.6).toInt())
    }
}

class HdrPolicyTest {

    private val second = 1_000_000L
    private val hdr = MediaRef("h", "content://h", MediaKind.VIDEO, 10 * second)
    private val sdr = MediaRef("s", "content://s", MediaKind.VIDEO, 10 * second)
    private val photo = MediaRef("p", "content://p", MediaKind.IMAGE, 0)
    private val ids = setOf("h")

    private fun project(vararg tracks: Track, background: Background = Background.DEFAULT) =
        Project(id = "p", name = "p", canvas = Canvas(1920, 1080), media = listOf(hdr, sdr, photo), tracks = tracks.toList(), background = background)

    private fun main(vararg clips: Clip) = Track("main", TrackKind.VIDEO, clips.toList())
    private fun clip(id: String, media: String = "h", start: Long = 0) = Clip(id, media, start, 0, 2 * second)

    @Test
    fun `un carril de videos HDR con cortes se puede conservar`() {
        assertThat(HdrPolicy.blocker(project(main(clip("a"), clip("b", start = 2 * second))), ids)).isNull()
    }

    @Test
    fun `cada caso no compatible da su motivo`() {
        val cases = mapOf(
            project(main(clip("a", "s"))) to "El proyecto no tiene videos HDR",
            project(main(clip("a")), Track("t", TrackKind.TEXT, listOf(Clip("t1", "", 0, 0, second, text = TextSpec("Hola"))))) to "Los textos no admiten HDR",
            project(main(clip("a"), clip("b", "p", 2 * second))) to "Las fotos no admiten HDR",
            project(main(clip("a"), clip("b", "s", 2 * second))) to "Todos los videos deben ser HDR",
            project(main(clip("a")), Track("o", TrackKind.VIDEO, listOf(clip("o")))) to "Las capas de video no admiten HDR",
            project(main(clip("a"), clip("b", start = 1_500_000).copy(transitionIn = Transition(TransitionType.CROSSFADE, 500_000)))) to "Las transiciones no admiten HDR",
            project(main(clip("a").copy(reversed = true))) to "Los clips en reversa no admiten HDR",
            project(main(clip("a").copy(effects = listOf(EffectInstance("brightness", mapOf("amount" to AnimatedValue.of(0.1f))))))) to "Los efectos y las claves de color no admiten HDR",
            project(main(clip("a")), background = Background.Blur()) to "El fondo desenfocado no admite HDR",
            project(main(clip("a")), background = Background.Solid(0xFFFFFFFF.toInt())) to "Solo el fondo negro admite HDR",
        )
        for ((project, reason) in cases) assertThat(HdrPolicy.blocker(project, ids)).isEqualTo(reason)
    }

    @Test
    fun `las pistas ocultas no cuentan`() {
        val hidden = Track("t", TrackKind.TEXT, listOf(Clip("t1", "", 0, 0, second, text = TextSpec("Hola"))), hidden = true)
        assertThat(HdrPolicy.blocker(project(main(clip("a")), hidden), ids)).isNull()
    }
}
