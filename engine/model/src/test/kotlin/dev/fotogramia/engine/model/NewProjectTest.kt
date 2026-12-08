package dev.fotogramia.engine.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class NewProjectTest {

    @Test
    fun `un proyecto nuevo tiene lienzo del formato y una pista principal vacía`() {
        val project = NewProject.create("p1", "  Viaje  ", CanvasPreset.VERTICAL)
        assertThat(project.name).isEqualTo("Viaje")
        assertThat(project.canvas.width).isEqualTo(1080)
        assertThat(project.canvas.height).isEqualTo(1920)
        assertThat(project.tracks.single().id).isEqualTo(NewProject.MAIN_TRACK_ID)
        assertThat(project.durationUs).isEqualTo(0)
        assertThat(ProjectValidator.validate(project)).isEmpty()
    }

    @Test
    fun `un nombre vacío recibe un título por defecto`() {
        assertThat(NewProject.create("p2", " ", CanvasPreset.SQUARE).name).isEqualTo("Proyecto sin título")
    }
}
