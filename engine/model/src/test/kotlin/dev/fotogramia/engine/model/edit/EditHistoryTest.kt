package dev.fotogramia.engine.model.edit

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import org.junit.Test

class EditHistoryTest {

    private val video = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 10_000_000)
    private val start = Project(id = "p", name = "p", canvas = Canvas(1080, 1920), tracks = listOf(Track("main", TrackKind.VIDEO)))

    @Test
    fun `deshacer y rehacer recorren los estados`() {
        val inserted = EditHistory(start).execute(EditCommand.InsertMedia("main", listOf(video), listOf("a")))
        val split = inserted.execute(EditCommand.Split("a", 5_000_000, "b"))

        assertThat(split.undoLabel).isEqualTo("Dividir")
        val undone = split.undo()
        assertThat(undone.current).isEqualTo(inserted.current)
        assertThat(undone.redoLabel).isEqualTo("Dividir")
        assertThat(undone.redo().current).isEqualTo(split.current)
        assertThat(undone.undo().current).isEqualTo(start)
        assertThat(undone.undo().canUndo).isFalse()
    }

    @Test
    fun `un comando nuevo descarta el rehacer`() {
        val history = EditHistory(start)
            .execute(EditCommand.InsertMedia("main", listOf(video), listOf("a")))
            .execute(EditCommand.Split("a", 5_000_000, "b"))
            .undo()
            .execute(EditCommand.Duplicate("a", "c"))
        assertThat(history.canRedo).isFalse()
    }

    @Test
    fun `un comando fallido no altera el historial`() {
        val history = EditHistory(start).execute(EditCommand.InsertMedia("main", listOf(video), listOf("a")))
        val result = runCatching { history.execute(EditCommand.Split("a", 1, "b")) }
        assertThat(result.exceptionOrNull()).isInstanceOf(EditException::class.java)
        assertThat(history.canRedo).isFalse()
        assertThat(history.undoLabel).isEqualTo("Añadir medios")
    }

    @Test
    fun `la capacidad limita los pasos guardados`() {
        var history = EditHistory(start, capacity = 3).execute(EditCommand.InsertMedia("main", listOf(video), listOf("a")))
        repeat(5) { history = history.execute(EditCommand.Duplicate("a", "d$it")) }
        var undos = 0
        while (history.canUndo) { history = history.undo(); undos++ }
        assertThat(undos).isEqualTo(3)
    }
}
