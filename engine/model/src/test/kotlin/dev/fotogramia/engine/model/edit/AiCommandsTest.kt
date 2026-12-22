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
import dev.fotogramia.engine.model.SubtitleStyle
import dev.fotogramia.engine.model.SubtitleStyles
import dev.fotogramia.engine.model.SubtitleTracks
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
        val result = AddSubtitles("subs", cues, listOf("s1", "s2"), SubtitleStyle(karaoke = KaraokeStyle.WORD)).apply(project())
        val track = result.tracks.last()
        assertThat(track.kind).isEqualTo(TrackKind.TEXT)
        assertThat(track.clips.map { it.text!!.content }).containsExactly("Hola.", "Adiós").inOrder()
        assertThat(track.clips[1].text!!.karaoke!!.words.single().startUs).isEqualTo(0)
        assertThat(ProjectValidator.validate(result)).isEmpty()
    }

    @Test
    fun `editar el texto descarta el karaoke`() {
        val cues = SubtitleBuilder.cues(listOf(SpokenWord(0, 400_000, "Hola")))
        val withSubs = AddSubtitles("subs", cues, listOf("s1"), SubtitleStyle(karaoke = KaraokeStyle.FILL)).apply(project())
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

    private val spoken = listOf(
        SpokenWord(1_000_000, 1_300_000, "Hola"),
        SpokenWord(1_400_000, 1_700_000, "a"),
        SpokenWord(1_800_000, 2_100_000, "todos"),
        SpokenWord(2_200_000, 2_500_000, "los"),
        SpokenWord(2_600_000, 2_900_000, "que"),
        SpokenWord(3_000_000, 3_300_000, "miran"),
    )

    private fun withSubtitles(style: SubtitleStyle = SubtitleStyle.DEFAULT): Project {
        val cues = style.cues(spoken)
        return AddSubtitles("subs", cues, cues.indices.map { "s$it" }, style).apply(project())
    }

    private fun subtitleTrack(project: Project) = project.tracks.first { it.id == "subs" }

    @Test
    fun `los subtitulos normales conservan el tiempo de cada palabra`() {
        val track = subtitleTrack(withSubtitles())
        val karaoke = track.clips.first().text!!.karaoke!!
        assertThat(karaoke.style).isEqualTo(KaraokeStyle.NONE)
        assertThat(karaoke.highlightedRanges(1_500_000, 30)).isEmpty()
        assertThat(SubtitleBuilder.wordsOf(track)).isEqualTo(spoken)
    }

    @Test
    fun `cambiar el estilo no retranscribe y conserva texto tiempos y clips`() {
        val original = withSubtitles()
        val style = SubtitleStyles.byId("pastilla")!!
        val restyled = RestyleSubtitles("subs", style).apply(original)
        assertThat(ProjectValidator.validate(restyled)).isEmpty()
        val before = subtitleTrack(original).clips
        val after = subtitleTrack(restyled).clips
        assertThat(after.map { it.id }).isEqualTo(before.map { it.id })
        assertThat(after.map { it.timelineStartUs to it.timelineEndUs }).isEqualTo(before.map { it.timelineStartUs to it.timelineEndUs })
        assertThat(after.map { it.text!!.content }).isEqualTo(before.map { it.text!!.content })
        assertThat(after.map { it.text!!.karaoke!!.words }).isEqualTo(before.map { it.text!!.karaoke!!.words })
        val spec = after.first().text!!
        assertThat(spec.karaoke!!.style).isEqualTo(KaraokeStyle.WORD)
        assertThat(spec.karaoke!!.highlightBackground).isEqualTo(style.highlightBackground)
        assertThat(spec.sizeFraction).isEqualTo(style.text.sizeFraction)
        assertThat(after.first().transform.offsetY.valueAt(0)).isEqualTo(style.offsetY)
    }

    @Test
    fun `volver a normal conserva las palabras para poder activar el karaoke despues`() {
        val karaoke = RestyleSubtitles("subs", SubtitleStyles.byId("karaoke")!!).apply(withSubtitles())
        val plain = RestyleSubtitles("subs", SubtitleStyles.byId("clasico")!!).apply(karaoke)
        assertThat(subtitleTrack(plain).clips.first().text!!.karaoke!!.style).isEqualTo(KaraokeStyle.NONE)
        assertThat(SubtitleBuilder.wordsOf(subtitleTrack(plain))).isEqualTo(spoken)
    }

    @Test
    fun `restilizar conserva las animaciones que el usuario puso al clip`() {
        val animated = TextSpec("Hola", animationIn = dev.fotogramia.engine.model.TextAnimation(dev.fotogramia.engine.model.TextAnimationType.POP, 300_000))
        val restyled = SubtitleStyles.byId("clasico")!!.restyle(animated)
        assertThat(restyled.animationIn).isEqualTo(animated.animationIn)
        assertThat(restyled.karaoke).isNull()
    }

    @Test
    fun `agrupar con otras palabras por linea usa los mismos tiempos`() {
        val original = withSubtitles()
        val style = SubtitleStyle(karaoke = KaraokeStyle.WORD, maxLines = 1, maxWordsPerLine = 2)
        val words = SubtitleBuilder.wordsOf(subtitleTrack(original))!!
        val cues = style.cues(words)
        val regrouped = RegroupSubtitles("subs", cues, cues.indices.map { "g$it" }, style).apply(original)
        assertThat(ProjectValidator.validate(regrouped)).isEmpty()
        val clips = subtitleTrack(regrouped).clips
        assertThat(clips.map { it.text!!.content }).containsExactly("Hola a", "todos los", "que miran").inOrder()
        assertThat(SubtitleBuilder.wordsOf(subtitleTrack(regrouped))).isEqualTo(spoken)
        assertThat(clips.first().timelineStartUs).isEqualTo(1_000_000)
    }

    @Test
    fun `un texto editado a mano impide agrupar pero no restilizar`() {
        val original = withSubtitles()
        val first = subtitleTrack(original).clips.first()
        val edited = SetText(first.id, first.text!!.copy(content = "Otro texto")).apply(original)
        assertThat(SubtitleBuilder.wordsOf(subtitleTrack(edited))).isNull()
        val restyled = RestyleSubtitles("subs", SubtitleStyles.byId("impacto")!!).apply(edited)
        assertThat(subtitleTrack(restyled).clips.first().text!!.content).isEqualTo("Otro texto")
        assertThat(subtitleTrack(restyled).clips.first().text!!.karaoke).isNull()
    }

    @Test
    fun `restilizar una pista que no es de subtitulos falla`() {
        assertThrows(EditException::class.java) { RestyleSubtitles("main", SubtitleStyle.DEFAULT).apply(project()) }
        assertThrows(EditException::class.java) { RestyleSubtitles("nada", SubtitleStyle.DEFAULT).apply(project()) }
    }

    @Test
    fun `la pista de subtitulos se reconoce entre los textos del proyecto`() {
        val project = withSubtitles()
        assertThat(SubtitleTracks.find(project, null)!!.id).isEqualTo("subs")
        assertThat(SubtitleTracks.find(project, "text")!!.id).isEqualTo("text")
        assertThat(SubtitleTracks.find(project(), null)!!.id).isEqualTo("text")
    }

    // --- Pistas mixtas: subtítulos transcritos junto a títulos del usuario ---

    private val threeCues = SubtitleStyle(maxLines = 1, maxWordsPerLine = 2)

    /** Subtítulos en tres clips ("Hola a", "todos los", "que miran") con un título propio entre el primero y el segundo. */
    private fun mixedProject(): Project {
        val subtitles = withSubtitles(threeCues)
        val title = Clip(
            "titulo", "", 1_700_000, 0, 100_000,
            text = TextSpec("Título", color = 0xFF112233.toInt(), sizeFraction = 0.09f),
            transform = ClipTransform(offsetY = AnimatedValue.of(0.3f)),
        )
        return subtitles.copy(tracks = subtitles.tracks.map { if (it.id == "subs") it.copy(clips = (it.clips + title).sortedBy { c -> c.timelineStartUs }) else it })
    }

    @Test
    fun `agrupar una pista mixta conserva el titulo con su contenido, aspecto y tiempo`() {
        val mixed = mixedProject()
        val track = subtitleTrack(mixed)
        val title = track.clips.first { it.id == "titulo" }
        val style = SubtitleStyle(karaoke = KaraokeStyle.WORD, maxLines = 1, maxWordsPerLine = 3)
        val cues = SubtitleBuilder.regrouped(track, style)
        assertThat(cues.map { it.text }).containsExactly("Hola a", "todos los que", "miran").inOrder()
        val regrouped = RegroupSubtitles("subs", cues, cues.indices.map { "g$it" }, style).apply(mixed)
        assertThat(ProjectValidator.validate(regrouped)).isEmpty()
        val clips = subtitleTrack(regrouped).clips
        assertThat(clips.first { it.id == "titulo" }).isEqualTo(title)
        assertThat(clips.filter { it.id != "titulo" }.map { it.text!!.content }).containsExactly("Hola a", "todos los que", "miran").inOrder()
        // Ningún subtítulo nuevo pisa al título.
        assertThat(clips.zipWithNext().all { (a, b) -> a.timelineEndUs <= b.timelineStartUs }).isTrue()
        // Los tiempos de las palabras no cambian: son los mismos de la transcripción.
        val words = clips.filter { it.id != "titulo" }.flatMap { SubtitleBuilder.wordsOf(it).orEmpty() }
        assertThat(words).isEqualTo(spoken)
    }

    @Test
    fun `el primer subtitulo agrupado no pasa del titulo que le sigue`() {
        val mixed = mixedProject()
        // Con una palabra por línea el primer tramo ("Hola", "a") queda justo antes del título.
        val style = SubtitleStyle(maxLines = 1, maxWordsPerLine = 1)
        val cues = SubtitleBuilder.regrouped(subtitleTrack(mixed), style)
        assertThat(cues.map { it.text }).containsExactly("Hola", "a", "todos", "los", "que", "miran").inOrder()
        assertThat(cues.first { it.text == "a" }.endUs).isAtMost(1_700_000)
        val regrouped = RegroupSubtitles("subs", cues, cues.indices.map { "w$it" }, style).apply(mixed)
        assertThat(ProjectValidator.validate(regrouped)).isEmpty()
        assertThat(subtitleTrack(regrouped).clips.map { it.id }).contains("titulo")
    }

    @Test
    fun `restilizar una pista mixta no cambia el titulo y si los subtitulos`() {
        val mixed = mixedProject()
        val title = subtitleTrack(mixed).clips.first { it.id == "titulo" }
        val restyled = RestyleSubtitles("subs", SubtitleStyles.byId("neon")!!).apply(mixed)
        val clips = subtitleTrack(restyled).clips
        assertThat(clips.first { it.id == "titulo" }).isEqualTo(title)
        val subs = clips.filter { it.id != "titulo" }
        assertThat(subs.map { it.text!!.color }.toSet()).containsExactly(SubtitleStyles.byId("neon")!!.text.color)
        assertThat(subs.map { it.timelineStartUs to it.timelineEndUs })
            .isEqualTo(subtitleTrack(mixed).clips.filter { it.id != "titulo" }.map { it.timelineStartUs to it.timelineEndUs })
    }

    @Test
    fun `un subtitulo editado a mano conserva su sitio y sigue el estilo, el titulo no`() {
        val mixed = mixedProject()
        val second = subtitleTrack(mixed).clips.first { it.text?.content == "todos los" }
        val edited = SetText(second.id, second.text!!.copy(content = "todos los demás")).apply(mixed)
        val style = SubtitleStyles.byId("neon")!!
        val restyled = RestyleSubtitles("subs", style).apply(edited)
        val clips = subtitleTrack(restyled).clips
        assertThat(clips.first { it.id == second.id }.text!!.content).isEqualTo("todos los demás")
        assertThat(clips.first { it.id == second.id }.text!!.color).isEqualTo(style.text.color)
        assertThat(clips.first { it.id == "titulo" }.text!!.color).isEqualTo(0xFF112233.toInt())

        // Al agrupar, el texto editado no se vuelve a transcribir: parte la pista en dos tramos.
        val cues = SubtitleBuilder.regrouped(subtitleTrack(edited), style)
        val regrouped = RegroupSubtitles("subs", cues, cues.indices.map { "e$it" }, style).apply(edited)
        assertThat(ProjectValidator.validate(regrouped)).isEmpty()
        val after = subtitleTrack(regrouped).clips
        assertThat(after.first { it.id == second.id }.timelineStartUs).isEqualTo(second.timelineStartUs)
        assertThat(after.first { it.id == second.id }.text!!.content).isEqualTo("todos los demás")
        assertThat(after.first { it.id == "titulo" }).isEqualTo(subtitleTrack(edited).clips.first { it.id == "titulo" })
    }

    @Test
    fun `una pista mixta cuenta como pista de subtitulos y una de solo titulos no`() {
        val mixed = mixedProject()
        assertThat(SubtitleTracks.find(mixed, null, onlyTranscribed = true)!!.id).isEqualTo("subs")
        val onlyTitles = project()
        assertThat(SubtitleTracks.find(onlyTitles, null, onlyTranscribed = true)).isNull()
    }

    @Test
    fun `una pista bloqueada rechaza restilizar y agrupar sin cambiar nada`() {
        val locked = SetTrackLocked("subs", true).apply(mixedProject())
        val cues = SubtitleBuilder.regrouped(subtitleTrack(locked), threeCues)
        val restyle = assertThrows(EditException::class.java) { RestyleSubtitles("subs", SubtitleStyles.byId("neon")!!).apply(locked) }
        val regroup = assertThrows(EditException::class.java) { RegroupSubtitles("subs", cues, cues.indices.map { "l$it" }, threeCues).apply(locked) }
        assertThat(restyle).hasMessageThat().isEqualTo("La pista está bloqueada")
        assertThat(regroup).hasMessageThat().isEqualTo("La pista está bloqueada")
        // Desbloqueada vuelve a admitirlos.
        val unlocked = SetTrackLocked("subs", false).apply(locked)
        assertThat(RestyleSubtitles("subs", SubtitleStyles.byId("neon")!!).apply(unlocked)).isNotEqualTo(unlocked)
    }
}
