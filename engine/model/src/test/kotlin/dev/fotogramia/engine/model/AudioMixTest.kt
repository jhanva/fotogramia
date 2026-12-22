package dev.fotogramia.engine.model

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.edit.EditException
import dev.fotogramia.engine.model.edit.SetTrackMixer
import dev.fotogramia.engine.model.edit.EditCommand
import org.junit.Assert.assertThrows
import org.junit.Test

class AudioMixTest {

    private val voice = MediaRef("v", "file:///v.wav", MediaKind.AUDIO, durationUs = 10_000_000, hasAudio = true)
    private val music = MediaRef("m", "file:///m.wav", MediaKind.AUDIO, durationUs = 20_000_000, hasAudio = true)

    private fun project(voiceClips: List<Clip> = listOf(Clip("v1", "v", 2_000_000, 0, 3_000_000))) = Project(
        id = "p",
        name = "Mezcla",
        canvas = Canvas(1920, 1080),
        media = listOf(voice, music),
        tracks = listOf(
            Track("musica", TrackKind.AUDIO, listOf(Clip("m1", "m", 0, 0, 10_000_000))),
            Track("voz", TrackKind.AUDIO, voiceClips),
            Track("rotulos", TrackKind.TEXT),
        ),
    )

    @Test
    fun `migra el volumen numerico del esquema 2 a valor animable`() {
        val v2 = """
            {"schemaVersion": 2, "id": "p", "name": "Viejo", "canvas": {"width": 1920, "height": 1080},
             "media": [{"id": "m", "uri": "file:///m.wav", "kind": "AUDIO", "durationUs": 1000000, "hasAudio": true}],
             "tracks": [{"id": "a", "kind": "AUDIO", "clips": [
               {"id": "c", "mediaId": "m", "timelineStartUs": 0, "sourceStartUs": 0, "sourceDurationUs": 1000000, "volume": 0.4},
               {"id": "d", "mediaId": "m", "timelineStartUs": 1000000, "sourceStartUs": 0, "sourceDurationUs": 1000000}
             ]}]}
        """.trimIndent()
        val project = ProjectCodec.decode(v2)
        val clips = project.tracks.single().clips
        assertThat(clips[0].volume).isEqualTo(AnimatedValue.of(0.4f))
        assertThat(clips[1].volume).isEqualTo(AnimatedValue.of(1f))
        assertThat(project.tracks.single().mixer).isEqualTo(TrackMixer.DEFAULT)
        assertThat(project.master).isEqualTo(MasterBus.DEFAULT)
        // Y el documento migrado vuelve igual tras guardarlo.
        assertThat(ProjectCodec.decode(ProjectCodec.encode(project))).isEqualTo(project.copy(schemaVersion = Project.CURRENT_SCHEMA_VERSION))
    }

    @Test
    fun `el volumen animado sigue al contenido al dividir y unir`() {
        val volume = AnimatedValue(keyframes = listOf(Keyframe(0, 0f), Keyframe(10_000_000, 1f)))
        val base = project().let { p ->
            p.copy(tracks = p.tracks.map { t -> if (t.id == "musica") t.copy(clips = t.clips.map { it.copy(volume = volume) }) else t })
        }
        val split = EditCommand.Split("m1", 4_000_000, "m2").apply(base)
        val second = split.tracks.first().clips[1]
        assertThat(second.volume.valueAt(1_000_000)).isWithin(1e-4f).of(0.5f)
        val joined = EditCommand.Join("m1", "m2").apply(split)
        assertThat(joined.tracks.first().clips.single().volume).isEqualTo(volume)
        assertThat(GainEnvelope.of(second).gainAt(1_000_000)).isWithin(1e-4f).of(0.5f)
    }

    @Test
    fun `la atenuacion baja con rampa antes de la voz y vuelve despues`() {
        val ducking = Ducking("voz", amountDb = -12f, attackMs = 500f, releaseMs = 1000f)
        val envelope = DuckingEnvelope.of(project(), ducking)
        assertThat(envelope.gainAt(1_000_000)).isEqualTo(1f)
        assertThat(envelope.depthAt(1_750_000)).isWithin(1e-4f).of(0.5f)
        assertThat(gainToDb(envelope.gainAt(3_000_000))).isWithin(1e-3f).of(-12f)
        assertThat(envelope.depthAt(5_500_000)).isWithin(1e-3f).of(0.5f)
        assertThat(envelope.gainAt(6_500_000)).isEqualTo(1f)
    }

    @Test
    fun `los tramos de voz contiguos se unen y la pista silenciada no atenua`() {
        val clips = listOf(Clip("v1", "v", 2_000_000, 0, 1_000_000), Clip("v2", "v", 3_000_000, 0, 1_000_000))
        val envelope = DuckingEnvelope.of(project(clips), Ducking("voz"))
        assertThat(envelope.intervals).hasSize(1)
        val muted = project(clips).let { p -> p.copy(tracks = p.tracks.map { if (it.id == "voz") it.copy(muted = true) else it }) }
        assertThat(DuckingEnvelope.of(muted, Ducking("voz")).intervals).isEmpty()
        val silent = project(clips.map { it.copy(volume = AnimatedValue.of(0f)) })
        assertThat(DuckingEnvelope.of(silent, Ducking("voz")).intervals).isEmpty()
    }

    @Test
    fun `el compresor aplica la relacion por encima del umbral`() {
        val c = Compressor(thresholdDb = -20f, ratio = 4f, makeupDb = 3f)
        assertThat(c.gainDbFor(-30f)).isEqualTo(3f)
        // 12 dB por encima del umbral salen 3 dB por encima: 9 dB de reducción.
        assertThat(c.gainDbFor(-8f)).isWithin(1e-4f).of(-9f + 3f)
    }

    @Test
    fun `el mezclador valida la pista que dispara la atenuacion`() {
        val p = project()
        val mixed = SetTrackMixer("musica", TrackMixer(gainDb = -6f, pan = -0.5f, ducking = Ducking("voz"))).apply(p)
        assertThat(mixed.tracks.first().mixer.ducking?.triggerTrackId).isEqualTo("voz")
        assertThrows(EditException::class.java) { SetTrackMixer("musica", TrackMixer(ducking = Ducking("musica"))).apply(p) }
        assertThrows(EditException::class.java) { SetTrackMixer("musica", TrackMixer(ducking = Ducking("rotulos"))).apply(p) }
        assertThrows(EditException::class.java) { SetTrackMixer("rotulos", TrackMixer(gainDb = -3f)).apply(p) }
        assertThrows(IllegalArgumentException::class.java) { TrackMixer(pan = 2f) }
        assertThat(p.soundTracks.map { it.id }).containsExactly("musica", "voz").inOrder()
    }
}
