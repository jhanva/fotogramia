package dev.fotogramia.core.storage

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TemplateStoreTest {

    @get:Rule val folder = TemporaryFolder()

    private val template = Project(
        id = "tpl", name = "Vertical con título", canvas = Canvas(1080, 1920),
        tracks = listOf(
            Track("main", TrackKind.VIDEO),
            Track("t", TrackKind.TEXT, listOf(Clip("t1", "", 0, 0, 2_000_000, text = TextSpec("Hola")))),
        ),
    )

    @Test
    fun `guarda, lista, carga y borra plantillas`() {
        val store = TemplateStore(folder.root)
        store.save(template)
        assertThat(store.list()).containsExactly(TemplateSummary("tpl", "Vertical con título", 1080, 1920, 1))
        assertThat(store.load("tpl")).isEqualTo(template)
        store.delete("tpl")
        assertThat(store.list()).isEmpty()
    }

    @Test
    fun `rechaza plantillas con medios`() {
        val withMedia = template.copy(media = listOf(MediaRef("m", "content://x", MediaKind.IMAGE, 0, 10, 10)))
        assertThrows(IllegalArgumentException::class.java) { TemplateStore(folder.root).save(withMedia) }
    }
}
