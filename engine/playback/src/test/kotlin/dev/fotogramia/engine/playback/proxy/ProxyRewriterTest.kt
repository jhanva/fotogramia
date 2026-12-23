package dev.fotogramia.engine.playback.proxy

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import org.junit.Test

class ProxyRewriterTest {

    private fun proxy(mediaId: String = "m1", range: ProxyRange = ProxyRange(8_000_000, 16_000_000), uri: String = "file:///cache/p.mp4") =
        ReadyProxy(mediaId, range, uri, 1280, 720, range.durationUs)

    @Test
    fun elClipSoloCambiaDeMedioYDeInicioDeFuente() {
        val clip = videoClip("c1", "m1", 3_000_000, 10_000_000, 5_000_000).copy(
            speed = 2.0,
            volume = AnimatedValue.of(0.5f),
            fadeInUs = 100_000,
            fadeOutUs = 200_000,
            keepPitch = false,
        )
        val project = projectOf(listOf(sourceMedia()), videoTrack("v1", clip))

        val result = ProxyRewriter.apply(project, listOf(proxy()))

        val moved = result.tracks.single().clips.single()
        assertThat(moved).isEqualTo(clip.copy(mediaId = moved.mediaId, sourceStartUs = 2_000_000))
        assertThat(moved.timelineStartUs).isEqualTo(clip.timelineStartUs)
        assertThat(moved.timelineDurationUs).isEqualTo(clip.timelineDurationUs)
        assertThat(result.durationUs).isEqualTo(project.durationUs)
        assertThat(ProjectValidator.validate(result)).isEmpty()
    }

    @Test
    fun elMedioDelProxyConservaTipoAudioYFrecuenciaYTomaElTamanoReal() {
        val original = sourceMedia()
        val result = ProxyRewriter.apply(
            projectOf(listOf(original), videoTrack("v1", videoClip("c1", "m1", 0, 10_000_000, 5_000_000))),
            listOf(proxy(uri = "file:///cache/p.mp4")),
        )
        val ref = result.media.single()
        assertThat(ref.id).isNotEqualTo(original.id)
        assertThat(ref.kind).isEqualTo(original.kind)
        assertThat(ref.hasAudio).isTrue()
        assertThat(ref.frameRateNum).isEqualTo(30)
        assertThat(ref.width).isEqualTo(1280)
        assertThat(ref.height).isEqualTo(720)
        assertThat(ref.uri).isEqualTo("file:///cache/p.mp4")
        assertThat(ref.durationUs).isEqualTo(8_000_000)
        assertThat(ref.reversedUri).isEmpty()
        assertThat(ref.fingerprint).isNotEqualTo(original.fingerprint)
    }

    @Test
    fun unClipFueraDeTodoProxyNoSeToca() {
        val outside = videoClip("c2", "m1", 5_000_000, 30_000_000, 2_000_000)
        val project = projectOf(
            listOf(sourceMedia()),
            videoTrack("v1", videoClip("c1", "m1", 0, 10_000_000, 5_000_000), outside),
        )
        val result = ProxyRewriter.apply(project, listOf(proxy()))
        assertThat(result.tracks.single().clips[1]).isEqualTo(outside)
        // El original sigue porque un clip lo lee.
        assertThat(result.media.map { it.id }).contains("m1")
        assertThat(result.media).hasSize(2)
        assertThat(ProjectValidator.validate(result)).isEmpty()
    }

    @Test
    fun losClipsEnReversaYLosDePistasDeAudioSeQuedanConElOriginal() {
        val reversed = videoClip("cr", "m1", 5_000_000, 10_000_000, 2_000_000, reversed = true)
        val audio = videoClip("ca", "m1", 0, 10_000_000, 5_000_000)
        val project = projectOf(
            listOf(sourceMedia().copy(reversedUri = "file:///rev.mp4")),
            videoTrack("v1", videoClip("c1", "m1", 0, 10_000_000, 5_000_000), reversed),
            Track("a1", TrackKind.AUDIO, listOf(audio)),
        )
        val result = ProxyRewriter.apply(project, listOf(proxy()))
        assertThat(result.tracks[0].clips[0].mediaId).isNotEqualTo("m1")
        assertThat(result.tracks[0].clips[1]).isEqualTo(reversed)
        assertThat(result.tracks[1].clips.single()).isEqualTo(audio)
    }

    @Test
    fun conVariosProxiesCadaClipVaAlMasPequenoQueLoContiene() {
        val big = proxy(range = ProxyRange(0, 60_000_000), uri = "file:///cache/big.mp4")
        val small = proxy(range = ProxyRange(8_000_000, 16_000_000), uri = "file:///cache/small.mp4")
        val project = projectOf(
            listOf(sourceMedia()),
            videoTrack(
                "v1",
                videoClip("c1", "m1", 0, 10_000_000, 5_000_000),
                videoClip("c2", "m1", 5_000_000, 30_000_000, 5_000_000),
            ),
        )
        val result = ProxyRewriter.apply(project, listOf(big, small))
        val uris = result.tracks.single().clips.map { c -> result.mediaById(c.mediaId)!!.uri }
        assertThat(uris).containsExactly("file:///cache/small.mp4", "file:///cache/big.mp4").inOrder()
        assertThat(result.tracks.single().clips[1].sourceStartUs).isEqualTo(30_000_000)
        assertThat(ProjectValidator.validate(result)).isEmpty()
    }

    @Test
    fun laDuracionDeclaradaNuncaQuedaPorDebajoDeLoQueLeenLosClips() {
        // El archivo midió 7 s pero el clip lee hasta el segundo 7,9 del proxy: se declara lo que el clip necesita.
        val short = ReadyProxy("m1", ProxyRange(8_000_000, 16_000_000), "file:///cache/p.mp4", 1280, 720, 7_000_000)
        val project = projectOf(listOf(sourceMedia()), videoTrack("v1", videoClip("c1", "m1", 0, 10_000_000, 5_900_000)))
        val result = ProxyRewriter.apply(project, listOf(short))
        assertThat(result.media.single().durationUs).isEqualTo(7_900_000)
        assertThat(ProjectValidator.validate(result)).isEmpty()
    }

    @Test
    fun elIdNuevoNoChocaConNingunIdDelProyecto() {
        val taken = videoTrack("m1~proxy8000000", videoClip("c1", "m1", 0, 10_000_000, 5_000_000))
        val result = ProxyRewriter.apply(projectOf(listOf(sourceMedia()), taken), listOf(proxy()))
        assertThat(result.media.single().id).isEqualTo("m1~proxy8000000~1")
        assertThat(ProjectValidator.validate(result)).isEmpty()
    }

    @Test
    fun sinProxiesDevuelveElMismoProyecto() {
        val project = projectOf(listOf(sourceMedia()), videoTrack("v1", videoClip("c1", "m1", 0, 10_000_000, 5_000_000)))
        assertThat(ProxyRewriter.apply(project, emptyList())).isSameInstanceAs(project)
        assertThat(ProxyRewriter.apply(project, listOf(proxy(mediaId = "otro")))).isSameInstanceAs(project)
    }
}
