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
        assertThat(text).contains("\"schemaVersion\": 1")
    }

    @Test(expected = UnsupportedSchemaException::class)
    fun `rechaza esquemas futuros`() {
        val text = ProjectCodec.encode(sample()).replace("\"schemaVersion\": 1", "\"schemaVersion\": 99")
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
}
