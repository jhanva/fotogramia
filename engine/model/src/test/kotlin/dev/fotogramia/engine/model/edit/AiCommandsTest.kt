package dev.fotogramia.engine.model.edit

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.KaraokeStyle
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.PersonMatte
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.SpokenWord
import dev.fotogramia.engine.model.SubtitleBuilder
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import org.junit.Assert.assertThrows
import org.junit.Test

class AiCommandsTest {

    private val video = MediaRef("v", "file:///v.mp4", MediaKind.VIDEO, 10_000_000, 1920, 1080, hasAudio = true)
    private val image = MediaRef("i", "file:///i.png", MediaKind.IMAGE, 0, 320, 240)

    private fun project() = Project(
        id = "p",
        name = "p",
        canvas = Canvas(1920, 1080),
        media = listOf(video, image),
        tracks = listOf(
            Track("main", TrackKind.VIDEO, listOf(Clip("a", "v", 0, 0, 10_000_000))),
            Track("over", TrackKind.VIDEO, listOf(Clip("img", "i", 0, 0, 3_000_000))),
            Track("text", TrackKind.TEXT, listOf(Clip("t", "", 0, 0, 1_000_000, text = TextSpec("Título")))),
        ),
    )

    @Test
    fun `los subtitulos van a una pista de texto nueva y valida`() {
        val cues = SubtitleBuilder.cues(listOf(SpokenWord(0, 400_000, "Hola."), SpokenWord(500_000, 900_000, "Adiós")))
        val result = AddSubtitles("subs", cues, listOf("s1", "s2"), karaoke = KaraokeStyle.WORD).apply(project())
        val track = result.tracks.last()
        assertThat(track.kind).isEqualTo(TrackKind.TEXT)
        assertThat(track.clips.map { it.text!!.content }).containsExactly("Hola.", "Adiós").inOrder()
        assertThat(track.clips[1].text!!.karaoke!!.words.single().startUs).isEqualTo(0)
        assertThat(ProjectValidator.validate(result)).isEmpty()
    }

    @Test
    fun `editar el texto descarta el karaoke`() {
        val cues = SubtitleBuilder.cues(listOf(SpokenWord(0, 400_000, "Hola")))
        val withSubs = AddSubtitles("subs", cues, listOf("s1"), karaoke = KaraokeStyle.FILL).apply(project())
        val spec = withSubs.tracks.last().clips.single().text!!
        val restyled = SetText("s1", spec.copy(bold = false)).apply(withSubs)
        assertThat(restyled.tracks.last().clips.single().text!!.karaoke).isNotNull()
        val edited = SetText("s1", spec.copy(content = "Hola a todos")).apply(withSubs)
        assertThat(edited.tracks.last().clips.single().text!!.karaoke).isNull()
    }

    @Test
    fun `el recorte de persona solo va en clips de video`() {
        val result = SetPersonMatte("a", PersonMatte()).apply(project())
        assertThat(result.tracks[0].clips[0].person).isEqualTo(PersonMatte())
        assertThrows(EditException::class.java) { SetPersonMatte("t", PersonMatte()).apply(project()) }
    }

    @Test
    fun `reencuadrar cambia el lienzo y las transformaciones en un paso`() {
        val transform = ClipTransform(scale = AnimatedValue.of(3.16f))
        val (w, h) = project().canvas.vertical()
        val result = Reframe(w, h, mapOf("a" to transform)).apply(project())
        assertThat(result.canvas.width to result.canvas.height).isEqualTo(1080 to 1920)
        assertThat(result.tracks[0].clips[0].transform).isEqualTo(transform)
    }

    @Test
    fun `reemplazar una imagen quita el medio que ya no se usa`() {
        val better = MediaRef("i4", "file:///i4.png", MediaKind.IMAGE, 0, 1280, 960)
        val result = ReplaceImage("img", better).apply(project())
        assertThat(result.tracks[1].clips[0].mediaId).isEqualTo("i4")
        assertThat(result.media.map { it.id }).containsExactly("v", "i4")
        assertThrows(EditException::class.java) { ReplaceImage("a", better).apply(project()) }
    }
}
