package dev.fotogramia.engine.model.edit

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipAnchor
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectCodec
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import org.junit.Test

/** Clips anclados (ADR-0024): el audio separado acompaña a su video en las ediciones de la pista principal. */
class AnchorsTest {

    private val video = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 10_000_000, hasAudio = true)
    private val other = MediaRef("w", "content://w", MediaKind.VIDEO, durationUs = 4_000_000, hasAudio = true)
    private val song = MediaRef("s", "content://s", MediaKind.AUDIO, durationUs = 20_000_000)

    /** Pista principal: [w 0-4 s][v 4-14 s], con el audio de v separado y anclado. */
    private fun detached(): EditHistory = EditHistory(
        Project(id = "p", name = "p", canvas = Canvas(1080, 1920), tracks = listOf(Track("main", TrackKind.VIDEO))),
    )
        .execute(EditCommand.InsertMedia("main", listOf(other, video), listOf("a", "b")))
        .execute(DetachAudio("b", "b-audio", "au"))

    private val EditHistory.audio: Clip get() = current.tracks.flatMap { it.clips }.first { it.id == "b-audio" }
    private val EditHistory.videoB: Clip get() = current.tracks.first { it.id == "main" }.clips.first { it.id == "b" }

    /** El audio suena en el mismo instante en que el video muestra ese contenido. */
    private fun EditHistory.assertInSync(offsetUs: Long = 0) {
        assertThat(audio.timelineStartUs).isEqualTo(videoB.projectTimeOfSource(audio.sourceStartUs) + offsetUs)
        assertThat(ProjectValidator.validate(current)).isEmpty()
    }

    @Test
    fun `al borrar un clip anterior el audio se corre con su video`() {
        val history = detached().execute(EditCommand.Delete("a"))
        assertThat(history.videoB.timelineStartUs).isEqualTo(0)
        assertThat(history.audio.timelineStartUs).isEqualTo(0)
        history.assertInSync()
    }

    @Test
    fun `al reordenar o insertar antes el audio sigue al video`() {
        val moved = detached().execute(EditCommand.Move("b", 0))
        assertThat(moved.audio.timelineStartUs).isEqualTo(0)
        moved.assertInSync()
        val inserted = detached().execute(EditCommand.InsertMedia("main", listOf(other), listOf("c"), afterClipId = "a"))
        assertThat(inserted.audio.timelineStartUs).isEqualTo(8_000_000)
        inserted.assertInSync()
    }

    @Test
    fun `al recortar el inicio del video el audio conserva la sincronia`() {
        val history = detached().execute(EditCommand.Trim("b", sourceStartUs = 1_000_000, sourceDurationUs = 9_000_000))
        // El video sigue empezando en 4 s, ahora desde el segundo 1 del medio; el audio que empieza
        // en el segundo 0 debe sonar un segundo antes.
        assertThat(history.videoB.timelineStartUs).isEqualTo(4_000_000)
        assertThat(history.audio.timelineStartUs).isEqualTo(3_000_000)
        history.assertInSync()
    }

    @Test
    fun `si el contenido caeria antes del cero se recorta el inicio del audio`() {
        val history = detached().execute(EditCommand.Delete("a"))
            .execute(EditCommand.Trim("b", sourceStartUs = 1_500_000, sourceDurationUs = 8_500_000))
        assertThat(history.audio.timelineStartUs).isEqualTo(0)
        assertThat(history.audio.sourceStartUs).isEqualTo(1_500_000)
        assertThat(history.audio.sourceDurationUs).isEqualTo(8_500_000)
        assertThat(history.audio.anchor).isEqualTo(ClipAnchor("b"))
        history.assertInSync()
    }

    @Test
    fun `mover el audio a mano guarda el desfase y resincronizar lo quita`() {
        val shifted = detached().execute(MoveInTime("b-audio", 4_500_000))
        assertThat(shifted.audio.anchor).isEqualTo(ClipAnchor("b", 500_000))
        val rippled = shifted.execute(EditCommand.Delete("a"))
        assertThat(rippled.audio.timelineStartUs).isEqualTo(500_000)
        rippled.assertInSync(offsetUs = 500_000)
        val resynced = rippled.execute(SetAnchorOffset("b-audio", 0))
        assertThat(resynced.audio.timelineStartUs).isEqualTo(0)
        resynced.assertInSync()
        assertThat(resynced.undoLabel).isEqualTo("Resincronizar")
    }

    @Test
    fun `si choca con otro clip pasa a otra pista de audio`() {
        // Una canción ocupa de 0 a 3 s en la pista del audio separado: al correrse a 0 no cabe.
        val withSong = detached().execute(AddToLayer.media(TrackKind.AUDIO, song, "m", "music", startUs = 0).let { it.copy(clip = it.clip.copy(sourceDurationUs = 3_000_000)) })
        assertThat(withSong.current.tracks.first { t -> t.clips.any { it.id == "m" } }.id).isEqualTo("au")
        val history = withSong.execute(EditCommand.Delete("a"))
        val audioTrack = history.current.tracks.first { t -> t.clips.any { it.id == "b-audio" } }
        assertThat(audioTrack.id).isEqualTo("au-2")
        assertThat(audioTrack.kind).isEqualTo(TrackKind.AUDIO)
        assertThat(history.current.tracks.map { it.id }).containsExactly("main", "au", "au-2").inOrder()
        history.assertInSync()
    }

    @Test
    fun `borrar el video deja el audio en su sitio y sin ancla`() {
        val history = detached().execute(EditCommand.Delete("b"))
        assertThat(history.audio.timelineStartUs).isEqualTo(4_000_000)
        assertThat(history.audio.anchor).isNull()
        assertThat(ProjectValidator.validate(history.current)).isEmpty()
    }

    @Test
    fun `borrar el audio deja el video mudo`() {
        val history = detached().execute(EditCommand.Delete("b-audio"))
        assertThat(history.current.tracks.map { it.id }).containsExactly("main")
        assertThat(history.current.clipHasSound(history.videoB)).isFalse()
    }

    @Test
    fun `dividir el audio deja ambas partes ancladas y duplicar no`() {
        val split = detached().execute(EditCommand.Split("b-audio", 7_000_000, "b-audio-2"))
        val rippled = split.execute(EditCommand.Delete("a"))
        val parts = rippled.current.tracks.first { it.id == "au" }.clips
        assertThat(parts.map { it.timelineStartUs }).containsExactly(0L, 3_000_000L).inOrder()
        assertThat(parts.map { it.anchor?.clipId }).containsExactly("b", "b").inOrder()
        val duplicated = detached().execute(EditCommand.Duplicate("b-audio", "copia"))
        val copy = duplicated.current.tracks.flatMap { it.clips }.first { it.id == "copia" }
        assertThat(copy.anchor).isNull()
        assertThat(copy.timelineStartUs).isEqualTo(14_000_000)
    }

    @Test
    fun `cambiar la velocidad del video no mueve el inicio sincronizado`() {
        val history = detached().execute(SetSpeed("b", 2.0, ramp = null, keepPitch = true)).execute(EditCommand.Delete("a"))
        assertThat(history.audio.timelineStartUs).isEqualTo(0)
        assertThat(history.audio.speed).isEqualTo(1.0)
        history.assertInSync()
    }

    @Test
    fun `una pista bloqueada no se mueve`() {
        val locked = detached().let { h ->
            EditHistory(h.current.copy(tracks = h.current.tracks.map { if (it.id == "au") it.copy(locked = true) else it }))
        }
        val history = locked.execute(EditCommand.Delete("a"))
        assertThat(history.audio.timelineStartUs).isEqualTo(4_000_000)
    }

    @Test
    fun `deshacer devuelve el audio a su sitio`() {
        val history = detached().execute(EditCommand.Delete("a")).undo()
        assertThat(history.audio.timelineStartUs).isEqualTo(4_000_000)
        assertThat(history.undo().current.tracks.map { it.id }).containsExactly("main")
    }

    @Test
    fun `el ancla se guarda y un documento de la version 3 se abre`() {
        val project = detached().current
        assertThat(ProjectCodec.decode(ProjectCodec.encode(project))).isEqualTo(project)
        val plain = EditHistory(project).execute(EditCommand.Delete("b-audio")).current
        val v3 = ProjectCodec.encode(plain).replace("\"schemaVersion\": ${Project.CURRENT_SCHEMA_VERSION}", "\"schemaVersion\": 3")
        assertThat(ProjectCodec.decode(v3)).isEqualTo(plain)
    }

    @Test
    fun `instante de fuente a tiempo de proyecto`() {
        val clip = Clip("c", "v", timelineStartUs = 1_000_000, sourceStartUs = 2_000_000, sourceDurationUs = 4_000_000)
        assertThat(clip.projectTimeOfSource(3_000_000)).isEqualTo(2_000_000)
        assertThat(clip.projectTimeOfSource(1_000_000)).isEqualTo(0)
        assertThat(clip.projectTimeOfSource(7_000_000)).isEqualTo(6_000_000)
        val fast = clip.copy(speed = 2.0)
        assertThat(fast.projectTimeOfSource(4_000_000)).isEqualTo(2_000_000)
        assertThat(fast.projectTimeOfSource(8_000_000)).isEqualTo(4_000_000)
        val reversed = clip.copy(reversed = true)
        assertThat(reversed.projectTimeOfSource(6_000_000)).isEqualTo(1_000_000)
        assertThat(reversed.projectTimeOfSource(2_000_000)).isEqualTo(5_000_000)
    }
}
