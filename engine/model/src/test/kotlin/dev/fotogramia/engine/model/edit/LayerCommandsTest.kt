package dev.fotogramia.engine.model.edit

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Background
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectCodec
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType
import org.junit.Test

class LayerCommandsTest {

    private val video = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 10_000_000, hasAudio = true)
    private val image = MediaRef("i", "content://i", MediaKind.IMAGE, durationUs = 0)
    private val song = MediaRef("s", "content://s", MediaKind.AUDIO, durationUs = 20_000_000)

    private val base = EditCommand.InsertMedia("main", listOf(video), listOf("a")).apply(
        Project(id = "p", name = "p", canvas = Canvas(1080, 1920), tracks = listOf(Track("main", TrackKind.VIDEO))),
    )

    private fun Project.track(id: String) = tracks.first { it.id == id }

    @Test
    fun `una superposicion crea una pista libre encima`() {
        val project = AddToLayer.media(TrackKind.VIDEO, image, "o", "t2", startUs = 2_000_000).apply(base)
        assertThat(project.tracks.map { it.id }).containsExactly("main", "t2").inOrder()
        assertThat(project.track("t2").clips.single().timelineStartUs).isEqualTo(2_000_000)
        assertThat(project.mainTrack?.id).isEqualTo("main")
        assertThat(ProjectValidator.validate(project)).isEmpty()
    }

    @Test
    fun `reutiliza una pista libre donde cabe y crea otra si se solapa`() {
        val one = AddToLayer.media(TrackKind.VIDEO, image, "o1", "t2", startUs = 0).apply(base)
        val two = AddToLayer.media(TrackKind.VIDEO, image, "o2", "t3", startUs = 4_000_000).apply(one)
        assertThat(two.tracks.map { it.id }).containsExactly("main", "t2").inOrder()
        val three = AddToLayer.media(TrackKind.VIDEO, image, "o3", "t3", startUs = 1_000_000).apply(two)
        assertThat(three.tracks.map { it.id }).containsExactly("main", "t2", "t3").inOrder()
    }

    @Test
    fun `la pista principal sigue siendo magnetica y las libres conservan posiciones`() {
        val withLayer = AddToLayer.media(TrackKind.VIDEO, image, "o", "t2", startUs = 5_000_000).apply(base)
        val split = EditCommand.Split("o", atProjectUs = 6_000_000, newClipId = "o2").apply(withLayer)
        assertThat(split.track("t2").clips.map { it.timelineStartUs }).containsExactly(5_000_000L, 6_000_000L).inOrder()
        val deleted = EditCommand.Delete("o").apply(split)
        assertThat(deleted.track("t2").clips.single().timelineStartUs).isEqualTo(6_000_000)
        val empty = EditCommand.Delete("o2").apply(deleted)
        assertThat(empty.tracks.map { it.id }).containsExactly("main")
    }

    @Test
    fun `recortar el inicio en una pista libre deja quieto el final`() {
        val project = AddToLayer.media(TrackKind.AUDIO, song, "m", "au", startUs = 1_000_000).apply(base)
        val trimmed = EditCommand.Trim("m", sourceStartUs = 2_000_000, sourceDurationUs = 18_000_000).apply(project)
        val clip = trimmed.track("au").clips.single()
        assertThat(clip.timelineStartUs).isEqualTo(3_000_000)
        assertThat(clip.timelineEndUs).isEqualTo(21_000_000)
    }

    @Test
    fun `mover en el tiempo y entre pistas libres`() {
        val one = AddToLayer.media(TrackKind.VIDEO, image, "o1", "t2", startUs = 0).apply(base)
        val two = AddToLayer.media(TrackKind.VIDEO, image, "o2", "t3", startUs = 1_000_000).apply(one)
        val moved = MoveInTime("o2", 4_000_000, toTrackId = "t2").apply(two)
        assertThat(moved.tracks.map { it.id }).containsExactly("main", "t2")
        assertThat(moved.track("t2").clips.map { it.id }).containsExactly("o1", "o2").inOrder()
    }

    @Test(expected = EditException::class)
    fun `mover a un hueco ocupado se rechaza`() {
        val one = AddToLayer.media(TrackKind.VIDEO, image, "o1", "t2", startUs = 0).apply(base)
        val two = AddToLayer.media(TrackKind.VIDEO, image, "o2", "t2b", startUs = 3_000_000).apply(one)
        MoveInTime("o2", 1_000_000).apply(two)
    }

    @Test
    fun `texto en su pista con estilo editable`() {
        val project = AddToLayer.text("x", "tx", startUs = 0, durationUs = 2_000_000, spec = TextSpec("Hola")).apply(base)
        val edited = SetText("x", TextSpec("Hola mundo", bold = true)).apply(project)
        val clip = edited.track("tx").clips.single()
        assertThat(clip.text?.content).isEqualTo("Hola mundo")
        assertThat(clip.mediaId).isEmpty()
        assertThat(ProjectValidator.validate(edited)).isEmpty()
        val longer = SetLayerDuration("x", 5_000_000).apply(edited)
        assertThat(longer.track("tx").clips.single().timelineEndUs).isEqualTo(5_000_000)
    }

    @Test
    fun `audio por clip con fundidos que caben`() {
        val project = SetClipAudio("a", volume = AnimatedValue.of(0.5f), fadeInUs = 1_000_000, fadeOutUs = 2_000_000).apply(base)
        val clip = project.track("main").clips.single()
        assertThat(clip.volume).isEqualTo(AnimatedValue.of(0.5f))
        assertThat(clip.fadeOutUs).isEqualTo(2_000_000)
    }

    @Test(expected = EditException::class)
    fun `fundidos mas largos que el clip se rechazan`() {
        SetClipAudio("a", volume = AnimatedValue.of(1f), fadeInUs = 6_000_000, fadeOutUs = 6_000_000).apply(base)
    }

    @Test(expected = EditException::class)
    fun `las pistas libres no admiten transiciones`() {
        val project = AddToLayer.media(TrackKind.VIDEO, image, "o1", "t2", startUs = 0).apply(base)
        val two = AddToLayer.media(TrackKind.VIDEO, image, "o2", "t3", startUs = 3_000_000).apply(project)
        EditCommand.SetTransition("o2", Transition(TransitionType.CROSSFADE, 500_000)).apply(two)
    }

    @Test
    fun `transformaciones de varios clips en un paso`() {
        val project = AddToLayer.media(TrackKind.VIDEO, image, "o", "t2", startUs = 0).apply(base)
        val left = ClipTransform(scale = AnimatedValue.of(0.5f), offsetX = AnimatedValue.of(-0.25f))
        val right = ClipTransform(scale = AnimatedValue.of(0.5f), offsetX = AnimatedValue.of(0.25f))
        val split = SetTransforms(mapOf("a" to left, "o" to right), "Pantalla dividida").apply(project)
        assertThat(split.track("main").clips.single().transform).isEqualTo(left)
        assertThat(split.track("t2").clips.single().transform).isEqualTo(right)
    }

    @Test
    fun `fondo y lienzo`() {
        val project = SetCanvasSize(1080, 1080).apply(SetBackground(Background.Blur(30f)).apply(base))
        assertThat(project.canvas.width).isEqualTo(1080)
        assertThat(project.canvas.height).isEqualTo(1080)
        assertThat(project.background).isEqualTo(Background.Blur(30f))
    }

    @Test
    fun `el audio de una pista de audio cuenta como sonido`() {
        val muted = EditCommand.SetTrackMuted("main", true).apply(base)
        assertThat(muted.hasAudibleAudio).isFalse()
        val withSong = AddToLayer.media(TrackKind.AUDIO, song, "m", "au", startUs = 0).apply(muted)
        assertThat(withSong.hasAudibleAudio).isTrue()
    }

    @Test
    fun `el codec conserva capas y migra el esquema 1`() {
        val project = SetBackground(Background.Gradient(0xFF112233.toInt(), 0xFF445566.toInt(), 45f)).apply(
            AddToLayer.text("x", "tx", 0, 2_000_000, TextSpec("Hola", strokeWidth = 0.1f)).apply(base),
        )
        assertThat(ProjectCodec.decode(ProjectCodec.encode(project))).isEqualTo(project)
        val v1 = ProjectCodec.encode(base).replace("\"schemaVersion\": 2", "\"schemaVersion\": 1")
        assertThat(ProjectCodec.decode(v1)).isEqualTo(base)
    }

    @Test
    fun `el validador rechaza contenido en la pista equivocada`() {
        val wrong = base.copy(
            media = base.media + song,
            tracks = base.tracks.map { it.copy(clips = it.clips + it.clips.single().copy(id = "z", mediaId = "s", timelineStartUs = 10_000_000)) },
        )
        assertThat(ProjectValidator.validate(wrong).map { it::class.simpleName }).contains("WrongContent")
    }
}
