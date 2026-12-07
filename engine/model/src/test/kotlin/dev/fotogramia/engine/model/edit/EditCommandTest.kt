package dev.fotogramia.engine.model.edit

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType
import org.junit.Test

class EditCommandTest {

    private val video = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 10_000_000, hasAudio = true)
    private val image = MediaRef("i", "content://i", MediaKind.IMAGE, durationUs = 0)

    private val empty = Project(
        id = "p", name = "p", canvas = Canvas(1080, 1920),
        tracks = listOf(Track("main", TrackKind.VIDEO)),
    )

    private fun withTwoClips(): Project =
        EditCommand.InsertMedia("main", listOf(video, image), listOf("a", "b")).apply(empty)

    private fun Project.clips() = tracks.single().clips

    @Test
    fun `insertar coloca los clips seguidos`() {
        val project = withTwoClips()
        assertThat(project.media.map { it.id }).containsExactly("v", "i")
        assertThat(project.clips().map { it.timelineStartUs }).containsExactly(0L, 10_000_000L).inOrder()
        assertThat(project.durationUs).isEqualTo(13_000_000)
        assertThat(ProjectValidator.validate(project)).isEmpty()
    }

    @Test
    fun `insertar tras un clip y sin duplicar medios`() {
        val project = EditCommand.InsertMedia("main", listOf(video), listOf("c"), afterClipId = "a").apply(withTwoClips())
        assertThat(project.clips().map { it.id }).containsExactly("a", "c", "b").inOrder()
        assertThat(project.media).hasSize(2)
    }

    @Test
    fun `dividir conserva el rango de fuente`() {
        val project = EditCommand.Split("a", atProjectUs = 4_000_000, newClipId = "a2").apply(withTwoClips())
        val (first, second, third) = project.clips()
        assertThat(first.sourceDurationUs).isEqualTo(4_000_000)
        assertThat(second.sourceStartUs).isEqualTo(4_000_000)
        assertThat(second.sourceDurationUs).isEqualTo(6_000_000)
        assertThat(second.timelineStartUs).isEqualTo(4_000_000)
        assertThat(third.timelineStartUs).isEqualTo(10_000_000)
    }

    @Test(expected = EditException::class)
    fun `no divide pegado a un extremo`() {
        EditCommand.Split("a", atProjectUs = 10_000, newClipId = "x").apply(withTwoClips())
    }

    @Test
    fun `unir deshace una division`() {
        val original = withTwoClips()
        val split = EditCommand.Split("a", 4_000_000, "a2").apply(original)
        val joined = EditCommand.Join("a", "a2").apply(split)
        assertThat(joined).isEqualTo(original)
    }

    @Test(expected = EditException::class)
    fun `no une medios distintos`() {
        EditCommand.Join("a", "b").apply(withTwoClips())
    }

    @Test
    fun `recortar mueve los siguientes clips`() {
        val project = EditCommand.Trim("a", sourceStartUs = 1_000_000, sourceDurationUs = 5_000_000).apply(withTwoClips())
        assertThat(project.clips()[1].timelineStartUs).isEqualTo(5_000_000)
    }

    @Test(expected = EditException::class)
    fun `no recorta mas alla del medio`() {
        EditCommand.Trim("a", sourceStartUs = 6_000_000, sourceDurationUs = 5_000_000).apply(withTwoClips())
    }

    @Test
    fun `las imagenes pueden alargarse`() {
        val project = EditCommand.Trim("b", 0, 8_000_000).apply(withTwoClips())
        assertThat(project.durationUs).isEqualTo(18_000_000)
    }

    @Test
    fun `borrar cierra el hueco`() {
        val project = EditCommand.Delete("a").apply(withTwoClips())
        assertThat(project.clips().single().timelineStartUs).isEqualTo(0)
    }

    @Test
    fun `duplicar y mover`() {
        val duplicated = EditCommand.Duplicate("b", "b2").apply(withTwoClips())
        assertThat(duplicated.clips().map { it.id }).containsExactly("a", "b", "b2").inOrder()
        val moved = EditCommand.Move("b2", 0).apply(duplicated)
        assertThat(moved.clips().map { it.id }).containsExactly("b2", "a", "b").inOrder()
        assertThat(moved.clips().map { it.timelineStartUs }).containsExactly(0L, 3_000_000L, 13_000_000L).inOrder()
    }

    @Test
    fun `la transicion solapa los clips y se quita si deja de caber`() {
        val crossfade = Transition(TransitionType.CROSSFADE, 1_000_000)
        val project = EditCommand.SetTransition("b", crossfade).apply(withTwoClips())
        assertThat(project.clips()[1].timelineStartUs).isEqualTo(9_000_000)
        assertThat(ProjectValidator.validate(project)).isEmpty()
        val shortened = EditCommand.Trim("b", 0, 500_000).apply(project)
        assertThat(shortened.clips()[1].transitionIn).isNull()
        assertThat(ProjectValidator.validate(shortened)).isEmpty()
    }

    @Test
    fun `aplicar a todos pone la transicion en cada union y la acorta si no cabe`() {
        val three = EditCommand.InsertMedia("main", listOf(video, image, image.copy(id = "i2")), listOf("a", "b", "c")).apply(empty)
        val one = EditCommand.ApplyTransitionToAll("main", Transition(TransitionType.WIPE_LEFT, 1_000_000)).apply(three)
        assertThat(one.clips().map { it.transitionIn?.durationUs }).containsExactly(null, 1_000_000L, 1_000_000L).inOrder()
        assertThat(ProjectValidator.validate(one)).isEmpty()
        // Cada transición ocupa como mucho la mitad del clip más corto: las de entrada y salida no se pisan.
        val long = EditCommand.ApplyTransitionToAll("main", Transition(TransitionType.CROSSFADE, 5_000_000)).apply(three)
        val half = long.clips()[1].timelineDurationUs / 2
        assertThat(long.clips().drop(1).map { it.transitionIn?.durationUs }).containsExactly(half, half)
        assertThat(ProjectValidator.validate(long)).isEmpty()
        val none = EditCommand.ApplyTransitionToAll("main", null).apply(long)
        assertThat(none.clips().map { it.transitionIn }).containsExactly(null, null, null)
    }

    @Test(expected = EditException::class)
    fun `el primer clip no admite transicion`() {
        EditCommand.SetTransition("a", Transition(TransitionType.CROSSFADE, 500_000)).apply(withTwoClips())
    }

    @Test(expected = EditException::class)
    fun `una pista bloqueada no se edita`() {
        val project = withTwoClips()
        val locked = project.copy(tracks = project.tracks.map { it.copy(locked = true) })
        EditCommand.Delete("a").apply(locked)
    }

    @Test
    fun `silenciar la pista cambia solo esa bandera`() {
        val project = EditCommand.SetTrackMuted("main", true).apply(withTwoClips())
        assertThat(project.tracks.single().muted).isTrue()
        assertThat(project.clips()).isEqualTo(withTwoClips().clips())
    }

    @Test
    fun `reemplazar un medio conserva su identificador y exige cubrir los clips`() {
        val project = withTwoClips()
        val longer = MediaRef("otro", "content://nuevo", MediaKind.VIDEO, durationUs = 12_000_000, hasAudio = false)
        val replaced = EditCommand.ReplaceMedia("v", longer).apply(project)
        assertThat(replaced.mediaById("v")!!.uri).isEqualTo("content://nuevo")
        assertThat(replaced.mediaById("otro")).isNull()
        assertThat(replaced.clips()).isEqualTo(project.clips())

        val shorter = longer.copy(durationUs = 5_000_000)
        val failure = runCatching { EditCommand.ReplaceMedia("v", shorter).apply(project) }.exceptionOrNull()
        assertThat(failure).isInstanceOf(EditException::class.java)
        val wrongKind = runCatching { EditCommand.ReplaceMedia("i", longer).apply(project) }.exceptionOrNull()
        assertThat(wrongKind).isInstanceOf(EditException::class.java)
    }
}
