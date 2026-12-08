package dev.fotogramia.engine.model.edit

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.ClipKey
import dev.fotogramia.engine.model.ClipMask
import dev.fotogramia.engine.model.MaskShape
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectCodec
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionCategory
import dev.fotogramia.engine.model.TransitionType
import org.junit.Assert.assertThrows
import org.junit.Test

class MatteCommandsTest {

    private val video = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 10_000_000, hasAudio = true)

    private val base = EditCommand.InsertMedia("main", listOf(video), listOf("a")).apply(
        Project(id = "p", name = "p", canvas = Canvas(1080, 1920), tracks = listOf(Track("main", TrackKind.VIDEO))),
    )

    private val mask = ClipMask(MaskShape.RECTANGLE, centerX = 0.3f, width = 0.4f, height = 0.5f, rotationDegrees = 20f, inverted = true)
    private val chroma = ClipKey.Chroma(ClipKey.BLUE, similarity = 0.3f)

    @Test
    fun `mascara y clave se fijan, se quitan y se deshacen como un paso`() {
        val masked = SetMatte("a", mask, chroma).apply(base)
        val clip = masked.tracks.single().clips.single()
        assertThat(clip.mask).isEqualTo(mask)
        assertThat(clip.key).isEqualTo(chroma)
        assertThat(ProjectValidator.validate(masked)).isEmpty()
        val cleared = SetMatte("a", null, null).apply(masked)
        assertThat(cleared).isEqualTo(base)
    }

    @Test
    fun `el texto no admite mascara`() {
        val withText = AddToLayer.text("t", "tx", 0, 1_000_000, TextSpec("Hola")).apply(base)
        assertThrows(EditException::class.java) { SetMatte("t", mask, null).apply(withText) }
        val forced = withText.copy(tracks = withText.tracks.map { track -> track.copy(clips = track.clips.map { if (it.id == "t") it.copy(mask = mask) else it }) })
        assertThat(ProjectValidator.validate(forced).map { it::class.simpleName }).contains("WrongContent")
    }

    @Test
    fun `el codec conserva mascara, chroma y luma`() {
        val chromaProject = SetMatte("a", mask, chroma).apply(base)
        assertThat(ProjectCodec.decode(ProjectCodec.encode(chromaProject))).isEqualTo(chromaProject)
        val lumaProject = SetMatte("a", null, ClipKey.Luma(threshold = 0.4f, keepDark = true)).apply(base)
        assertThat(ProjectCodec.decode(ProjectCodec.encode(lumaProject))).isEqualTo(lumaProject)
    }

    @Test
    fun `solo se unen partes con la misma mascara`() {
        val split = EditCommand.Split("a", atProjectUs = 4_000_000, newClipId = "b").apply(base)
        val masked = SetMatte("b", mask, null).apply(split)
        assertThrows(EditException::class.java) { EditCommand.Join("a", "b").apply(masked) }
        val joined = EditCommand.Join("a", "b").apply(SetMatte("a", mask, null).apply(masked))
        assertThat(joined.tracks.single().clips.single().mask).isEqualTo(mask)
    }

    @Test
    fun `parametros fuera de rango se rechazan`() {
        assertThrows(IllegalArgumentException::class.java) { ClipMask(width = 0f) }
        assertThrows(IllegalArgumentException::class.java) { ClipMask(feather = 0.9f) }
        assertThrows(IllegalArgumentException::class.java) { ClipKey.Chroma(similarity = 1.5f) }
        assertThrows(IllegalArgumentException::class.java) { ClipKey.Luma(threshold = -0.1f) }
    }

    @Test
    fun `cada transicion pertenece a una sola categoria`() {
        val listed = TransitionCategory.entries.flatMap { it.types }
        assertThat(listed).containsExactlyElementsIn(TransitionType.entries)
        assertThat(listed.toSet()).hasSize(listed.size)
        assertThat(TransitionCategory.of(TransitionType.CROSSFADE)).isEqualTo(TransitionCategory.BASIC)
    }

    @Test
    fun `los tipos nuevos se serializan con su nombre`() {
        val two = EditCommand.Split("a", atProjectUs = 5_000_000, newClipId = "b").apply(base)
        val withTransition = two.copy(
            tracks = two.tracks.map { track ->
                track.copy(clips = track.clips.map { if (it.id == "b") it.copy(timelineStartUs = 4_000_000, transitionIn = Transition(TransitionType.PUSH_UP, 1_000_000)) else it })
            },
        )
        val json = ProjectCodec.encode(withTransition)
        assertThat(json).contains("\"PUSH_UP\"")
        assertThat(ProjectCodec.decode(json)).isEqualTo(withTransition)
    }

    @Test
    fun `las transiciones de entrada y salida de un clip no se solapan`() {
        val three = EditCommand.Split("b", atProjectUs = 7_000_000, newClipId = "c").apply(
            EditCommand.Split("a", atProjectUs = 4_000_000, newClipId = "b").apply(base),
        )
        // El clip b dura 3 s: 2 s de entrada y 1,5 s de salida no caben.
        val withIn = EditCommand.SetTransition("b", Transition(TransitionType.WIPE_LEFT, 2_000_000)).apply(three)
        assertThrows(EditException::class.java) {
            EditCommand.SetTransition("c", Transition(TransitionType.WIPE_LEFT, 1_500_000)).apply(withIn)
        }
        val fits = EditCommand.SetTransition("c", Transition(TransitionType.WIPE_LEFT, 500_000)).apply(withIn)
        assertThat(ProjectValidator.validate(fits)).isEmpty()
        val forced = fits.copy(
            tracks = fits.tracks.map { track ->
                track.copy(clips = track.clips.map { if (it.id == "c") it.copy(timelineStartUs = it.timelineStartUs - 1_000_000, transitionIn = Transition(TransitionType.WIPE_LEFT, 1_500_000)) else it })
            },
        )
        assertThat(ProjectValidator.validate(forced).map { it::class.simpleName }).contains("TransitionsOverlap")
    }
}
