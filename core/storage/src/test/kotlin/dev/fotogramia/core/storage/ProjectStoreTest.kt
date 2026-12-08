package dev.fotogramia.core.storage

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.edit.EditCommand
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProjectStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun project(id: String = "p1", name: String = "Primero"): Project {
        val base = Project(id = id, name = name, canvas = Canvas(1080, 1920), tracks = listOf(Track("main", TrackKind.VIDEO)))
        val media = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 4_000_000)
        return EditCommand.InsertMedia("main", listOf(media), listOf("c")).apply(base)
    }

    @Test
    fun `guarda y vuelve a abrir el mismo proyecto`() {
        val store = ProjectStore(temp.root)
        store.save(project())
        val loaded = store.load("p1")
        assertThat(loaded.project).isEqualTo(project())
        assertThat(loaded.recoveredFromBackup).isFalse()
        assertThat(File(temp.root, "p1/project.json.tmp").exists()).isFalse()
    }

    @Test
    fun `si el documento se corrompe recupera la version anterior`() {
        val store = ProjectStore(temp.root)
        store.save(project(name = "v1"))
        store.save(project(name = "v2"))
        File(temp.root, "p1/project.json").writeText("{ corrupto")
        val loaded = store.load("p1")
        assertThat(loaded.recoveredFromBackup).isTrue()
        assertThat(loaded.project.name).isEqualTo("v1")
    }

    @Test
    fun `un temporal huerfano no afecta la lectura`() {
        val store = ProjectStore(temp.root)
        store.save(project())
        File(temp.root, "p1/project.json.tmp").writeText("escritura interrumpida")
        assertThat(store.load("p1").project).isEqualTo(project())
    }

    @Test(expected = ProjectCorruptedException::class)
    fun `sin documento ni respaldo validos falla de forma explicita`() {
        val store = ProjectStore(temp.root)
        store.save(project())
        File(temp.root, "p1/project.json").writeText("x")
        File(temp.root, "p1/project.json.bak").writeText("y")
        store.load("p1")
    }

    @Test
    fun `lista, duplica y borra`() {
        val store = ProjectStore(temp.root)
        store.save(project())
        store.duplicate("p1", "p2", "Copia")
        val summaries = store.list()
        assertThat(summaries.map { it.id }).containsExactly("p1", "p2")
        assertThat(summaries.first { it.id == "p2" }.durationUs).isEqualTo(4_000_000)
        assertThat(summaries.first { it.id == "p2" }.cover).isEqualTo(project().cover)
        assertThat(summaries.first { it.id == "p2" }.frameRate).isEqualTo(30.0)
        store.delete("p1")
        assertThat(store.list().map { it.id }).containsExactly("p2")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rechaza identificadores con rutas`() {
        ProjectStore(temp.root).load("../fuera")
    }
}
