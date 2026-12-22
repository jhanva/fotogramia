package dev.fotogramia.engine.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ProjectTest {

    private fun sample(): Project {
        val a = MediaRef("ma", "content://a", MediaKind.VIDEO, durationUs = 5_000_000, width = 1920, height = 1080)
        val b = MediaRef("mb", "content://b", MediaKind.VIDEO, durationUs = 5_000_000, width = 1920, height = 1080)
        return Project(
            id = "p1",
            name = "Prueba",
            canvas = Canvas(1080, 1920),
            media = listOf(a, b),
            tracks = listOf(
                Track(
                    id = "t1",
                    kind = TrackKind.VIDEO,
                    clips = listOf(
                        Clip("c1", "ma", timelineStartUs = 0, sourceStartUs = 0, sourceDurationUs = 3_000_000),
                        Clip(
                            "c2", "mb",
                            timelineStartUs = 2_000_000, sourceStartUs = 0, sourceDurationUs = 3_000_000,
                            transitionIn = Transition(TransitionType.CROSSFADE, 1_000_000),
                            effects = listOf(
                                EffectInstance(
                                    "brightness",
                                    mapOf(
                                        "amount" to AnimatedValue(
                                            keyframes = listOf(
                                                Keyframe(0, 0f, Interpolation.EaseInOut),
                                                Keyframe(1_000_000, 0.5f, Interpolation.Spring()),
                                                Keyframe(2_000_000, 0f),
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
    }

    @Test
    fun `la serializacion es reversible`() {
        val project = sample()
        val text = ProjectCodec.encode(project)
        assertThat(ProjectCodec.decode(text)).isEqualTo(project)
        assertThat(text).contains("\"schemaVersion\": ${Project.CURRENT_SCHEMA_VERSION}")
    }

    @Test(expected = UnsupportedSchemaException::class)
    fun `rechaza esquemas futuros`() {
        val text = ProjectCodec.encode(sample()).replace("\"schemaVersion\": ${Project.CURRENT_SCHEMA_VERSION}", "\"schemaVersion\": 99")
        ProjectCodec.decode(text)
    }

    @Test
    fun `un proyecto con transicion solapada es valido`() {
        assertThat(ProjectValidator.validate(sample())).isEmpty()
        assertThat(sample().durationUs).isEqualTo(5_000_000)
    }

    @Test
    fun `detecta transicion sin solapamiento y medios faltantes`() {
        val project = sample()
        val track = project.tracks.single()
        val broken = project.copy(
            tracks = listOf(
                track.copy(
                    clips = listOf(
                        track.clips[0],
                        track.clips[1].copy(timelineStartUs = 3_000_000, mediaId = "nada"),
                    ),
                ),
            ),
        )
        val errors = ProjectValidator.validate(broken)
        assertThat(errors).contains(ValidationError.TransitionWithoutOverlap("c2"))
        assertThat(errors).contains(ValidationError.MissingMedia("c2", "nada"))
    }

    @Test
    fun `detecta solapamiento sin transicion`() {
        val project = sample()
        val track = project.tracks.single()
        val broken = project.copy(
            tracks = listOf(track.copy(clips = listOf(track.clips[0], track.clips[1].copy(transitionIn = null)))),
        )
        assertThat(ProjectValidator.validate(broken)).containsExactly(ValidationError.UnexpectedOverlap("t1", "c2"))
    }

    @Test
    fun `la portada es el primer cuadro del primer clip visible`() {
        val project = sample()
        assertThat(project.cover).isEqualTo(Cover(project.media[0], 0))
        val track = project.tracks.single()
        val reordered = project.copy(
            tracks = listOf(
                track.copy(
                    clips = listOf(
                        track.clips[1].copy(timelineStartUs = 0, sourceStartUs = 700_000, transitionIn = null),
                        track.clips[0].copy(timelineStartUs = 3_000_000),
                    ),
                ),
            ),
        )
        assertThat(reordered.cover).isEqualTo(Cover(project.media[1], 700_000))
        assertThat(project.copy(tracks = listOf(track.copy(hidden = true))).cover).isNull()
        assertThat(project.copy(tracks = emptyList()).cover).isNull()
    }

    @Test
    fun `solo hay audio audible con medios con sonido en una pista visible sin silenciar`() {
        val project = sample()
        assertThat(project.hasAudibleAudio).isFalse()
        val withSound = project.copy(media = project.media.map { if (it.id == "mb") it.copy(hasAudio = true) else it })
        assertThat(withSound.hasAudibleAudio).isTrue()
        val track = withSound.tracks.single()
        assertThat(withSound.copy(tracks = listOf(track.copy(muted = true))).hasAudibleAudio).isFalse()
        assertThat(withSound.copy(tracks = listOf(track.copy(hidden = true))).hasAudibleAudio).isFalse()
    }

    @Test
    fun `un documento del esquema 4 sin nombre ni marca de pista se abre en el 5 con los valores por defecto`() {
        // Escrito a mano, tal como lo guardaba la versión 0.8.1: la pista no tiene "name" ni "manual".
        val v4 = """
            {"schemaVersion": 4, "id": "p", "name": "Viejo", "canvas": {"width": 1920, "height": 1080},
             "media": [{"id": "m", "uri": "file:///m.mp4", "kind": "VIDEO", "durationUs": 3000000}],
             "tracks": [
               {"id": "main", "kind": "VIDEO", "locked": true, "clips": [
                 {"id": "c", "mediaId": "m", "timelineStartUs": 0, "sourceStartUs": 0, "sourceDurationUs": 3000000}]},
               {"id": "t", "kind": "TEXT", "clips": [
                 {"id": "x", "mediaId": "", "timelineStartUs": 500000, "sourceStartUs": 0, "sourceDurationUs": 1000000,
                  "text": {"content": "Título"}}]}
             ]}
        """.trimIndent()
        val decoded = ProjectCodec.decode(v4)
        assertThat(decoded.schemaVersion).isEqualTo(Project.CURRENT_SCHEMA_VERSION)
        assertThat(decoded.tracks.map { it.id }).containsExactly("main", "t").inOrder()
        assertThat(decoded.tracks.map { it.name }).containsExactly("", "").inOrder()
        assertThat(decoded.tracks.map { it.manual }).containsExactly(false, false).inOrder()
        assertThat(decoded.tracks.first().locked).isTrue()
        assertThat(decoded.tracks.last().clips.single().text!!.content).isEqualTo("Título")
        assertThat(ProjectValidator.validate(decoded)).isEmpty()
        assertThat(ProjectSanity.problems(decoded)).isEmpty()
        assertThat(ProjectCodec.decode(ProjectCodec.encode(decoded))).isEqualTo(decoded)
    }

    @Test
    fun `el nombre y la marca de pista manual sobreviven al guardar y abrir`() {
        val base = sample()
        val project = base.copy(tracks = base.tracks + Track("libre", TrackKind.TEXT, name = "Rótulos", manual = true))
        val reopened = ProjectCodec.decode(ProjectCodec.encode(project))
        assertThat(reopened).isEqualTo(project)
        assertThat(reopened.tracks.last().name).isEqualTo("Rótulos")
        assertThat(reopened.tracks.last().manual).isTrue()
    }
}
