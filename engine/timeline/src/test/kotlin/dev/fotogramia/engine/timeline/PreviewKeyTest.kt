package dev.fotogramia.engine.timeline

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import org.junit.Test

class PreviewKeyTest {

    private val used = MediaRef("m", "file:///m.mp4", MediaKind.VIDEO, 3_000_000)
    private val project = Project(
        id = "p", name = "Uno", canvas = Canvas(1080, 1920),
        media = listOf(used),
        tracks = listOf(Track("t", TrackKind.VIDEO, listOf(Clip("c", "m", 0, 0, 3_000_000)))),
    )

    @Test
    fun `nombre, bloqueo y medios sin usar no cambian la clave`() {
        val edited = project.copy(
            id = "otro",
            name = "Dos",
            media = project.media + MediaRef("n", "file:///n.mp4", MediaKind.VIDEO, 1_000_000),
            tracks = project.tracks.map { it.copy(locked = true) },
        )
        assertThat(PreviewKey.of(edited)).isEqualTo(PreviewKey.of(project))
    }

    @Test
    fun `nombre, marca manual y pistas libres vacias no cambian la clave`() {
        val edited = project.copy(
            tracks = project.tracks.map { it.copy(name = "Principal mía") } +
                Track("vacia", TrackKind.TEXT, manual = true, name = "Rótulos") +
                Track("vacia2", TrackKind.AUDIO, locked = true, manual = true),
        )
        assertThat(PreviewKey.of(edited)).isEqualTo(PreviewKey.of(project))
    }

    @Test
    fun `el orden de las capas si cambia la clave`() {
        val overlay = { id: String -> Track(id, TrackKind.VIDEO, listOf(Clip("c$id", "m", 0, 0, 3_000_000))) }
        val ordered = project.copy(tracks = project.tracks + overlay("a") + overlay("b"))
        val swapped = project.copy(tracks = project.tracks + overlay("b") + overlay("a"))
        assertThat(PreviewKey.of(swapped)).isNotEqualTo(PreviewKey.of(ordered))
    }

    @Test
    fun `una principal vacia sigue contando para la clave`() {
        val emptyMain = project.copy(tracks = listOf(Track("t", TrackKind.VIDEO)))
        assertThat(PreviewKey.of(emptyMain).tracks.map { it.id }).containsExactly("t")
    }

    @Test
    fun `lo que se ve o se oye cambia la clave`() {
        val variants = listOf(
            project.copy(tracks = project.tracks.map { it.copy(hidden = true) }),
            project.copy(tracks = project.tracks.map { it.copy(muted = true) }),
            project.copy(tracks = project.tracks.map { t -> t.copy(clips = t.clips.map { it.copy(sourceStartUs = 1) }) }),
            project.copy(media = listOf(used.copy(uri = "file:///otro.mp4"))),
            project.copy(canvas = Canvas(1920, 1080)),
        )
        variants.forEach { assertThat(PreviewKey.of(it)).isNotEqualTo(PreviewKey.of(project)) }
    }
}
