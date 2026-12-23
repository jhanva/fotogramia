package dev.fotogramia.engine.model.edit

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.MeasuredFrameRate
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.NewProject
import dev.fotogramia.engine.model.CanvasPreset
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectCodec
import dev.fotogramia.engine.model.ProjectSanity
import dev.fotogramia.engine.model.ProjectValidator
import org.junit.Assert.assertThrows
import org.junit.Test

/** Frecuencia de cuadros del proyecto: fija, automática y sin cambios silenciosos en los existentes. */
class FrameRateCommandsTest {

    private fun video(id: String, num: Int, den: Int = 1) =
        MediaRef(id, "content://$id", MediaKind.VIDEO, durationUs = 10_000_000, width = 2160, height = 3840, frameRateNum = num, frameRateDen = den)

    private fun history(project: Project = NewProject.create("p", "p", CanvasPreset.VERTICAL)) = EditHistory(project)

    private fun insert(history: EditHistory, media: MediaRef, clipId: String) =
        history.execute(EditCommand.InsertMedia(NewProject.MAIN_TRACK_ID, listOf(media), listOf(clipId)))

    @Test
    fun `un proyecto nuevo sigue en 30 fijos y importar un video de 60 no lo cambia`() {
        val h = insert(history(), video("m", 5965, 100), "c1")
        assertThat(h.current.canvas.frameRateNum).isEqualTo(30)
        assertThat(h.current.canvas.frameRateDen).isEqualTo(1)
        assertThat(h.current.canvas.frameRateAuto).isFalse()
    }

    @Test
    fun `elegir una frecuencia fija sale del automatico y solo admite los presets`() {
        val auto = history(NewProject.create("p", "p", CanvasPreset.VERTICAL, frameRateAuto = true))
        assertThat(auto.current.canvas.frameRateAuto).isTrue()
        val fixed = auto.execute(SetFrameRate(50))
        assertThat(fixed.current.canvas.frameRateNum).isEqualTo(50)
        assertThat(fixed.current.canvas.frameRateAuto).isFalse()
        listOf(0, 23, 29, 120, -30).forEach { fps ->
            assertThrows(EditException::class.java) { SetFrameRate(fps).apply(fixed.current) }
        }
    }

    @Test
    fun `el automatico sigue al primer video y no cambia al elegir una frecuencia fija despues`() {
        val h = insert(history(), video("m", 5965, 100), "c1")
        val auto = h.execute(SetFrameRateAuto)
        assertThat(auto.current.canvas.frameRateNum).isEqualTo(60)
        assertThat(auto.current.canvas.frameRateAuto).isTrue()
        // Un video posterior de otra frecuencia no cambia el automatico: manda el primero.
        val more = insert(auto, video("n", 25, 1), "c2")
        assertThat(more.current.canvas.frameRateNum).isEqualTo(60)
        // Borrar el primero hace que mande el siguiente, y deshacer devuelve el estado anterior.
        val removed = more.execute(EditCommand.Delete("c1"))
        assertThat(removed.current.canvas.frameRateNum).isEqualTo(25)
        assertThat(removed.undo().current.canvas.frameRateNum).isEqualTo(60)
        // Una frecuencia fija elegida despues se queda aunque entren medios nuevos.
        val fixed = more.execute(SetFrameRate(24))
        assertThat(insert(fixed, video("o", 60, 1), "c3").current.canvas.frameRateNum).isEqualTo(24)
    }

    @Test
    fun `el automatico sin videos medidos conserva la frecuencia actual`() {
        val auto = history().execute(SetFrameRateAuto)
        assertThat(auto.current.canvas.frameRateNum).isEqualTo(30)
        assertThat(auto.current.canvas.frameRateAuto).isTrue()
        val unknown = insert(auto, video("m", 0), "c1")
        assertThat(unknown.current.canvas.frameRateNum).isEqualTo(30)
    }

    @Test
    fun `cambiar el formato del lienzo conserva frecuencia y modo`() {
        val auto = insert(history(), video("m", 50, 1), "c1").execute(SetFrameRateAuto)
        val resized = auto.execute(SetCanvasSize(1920, 1080)).current.canvas
        assertThat(resized.width).isEqualTo(1920)
        assertThat(resized.frameRateNum).isEqualTo(50)
        assertThat(resized.frameRateAuto).isTrue()
    }

    // --- Medidas de medios existentes ---

    private fun measured(id: String, num: Int, den: Int = 1, uri: String = "content://$id") =
        MeasuredMedia(id, uri, MeasuredFrameRate(num, den))

    private fun unmeasured(id: String) = video(id, 0)

    @Test
    fun `el automatico con medidas anota la frecuencia del medio y sigue al primero en un solo paso`() {
        val h = insert(history(), unmeasured("m"), "c1")
        val auto = h.execute(SetFrameRateAutoMeasured(listOf(measured("m", 60000, 1001))))
        assertThat(auto.current.media.single().frameRateNum).isEqualTo(60000)
        assertThat(auto.current.media.single().frameRateDen).isEqualTo(1001)
        assertThat(auto.current.canvas.frameRateAuto).isTrue()
        assertThat(auto.current.canvas.frameRateNum).isEqualTo(60)
        // Un solo paso de deshacer devuelve medio y lienzo.
        val undone = auto.undo()
        assertThat(undone.current).isEqualTo(h.current)
        assertThat(undone.undoLabel).isEqualTo(h.undoLabel)
    }

    @Test
    fun `las medidas llegan tarde sobre un proyecto editado y no pisan nada`() {
        val h = insert(history(), unmeasured("m"), "c1")
        // Mientras se medía, el usuario añadió otro video, cambió el formato y se midió "n" por otro lado.
        val edited = insert(h, video("n", 25, 1), "c2").execute(SetCanvasSize(1080, 1350))
        val result = edited.execute(SetFrameRateAutoMeasured(listOf(measured("m", 50, 1), measured("n", 60, 1))))
        val byId = result.current.media.associateBy { it.id }
        assertThat(byId.getValue("m").frameRateNum).isEqualTo(50)
        // "n" ya tenía medida: no se toca.
        assertThat(byId.getValue("n").frameRateNum).isEqualTo(25)
        assertThat(result.current.canvas.height).isEqualTo(1350)
        assertThat(result.current.tracks.single().clips.map { it.id }).containsExactly("c1", "c2")
        assertThat(result.current.canvas.frameRateNum).isEqualTo(50)
    }

    @Test
    fun `una medida de un medio borrado, reemplazado o invalida se ignora`() {
        val h = insert(history(), unmeasured("m"), "c1")
        val result = h.execute(
            SetFrameRateAutoMeasured(
                listOf(
                    measured("gone", 50, 1),
                    measured("m", 50, 1, uri = "content://otro"),
                ),
            ),
        )
        assertThat(result.current.media.single().frameRateKnown).isFalse()
        assertThat(result.current.canvas.frameRateAuto).isTrue()
        assertThat(result.current.canvas.frameRateNum).isEqualTo(30)
        val absurd = h.execute(SetFrameRateAutoMeasured(listOf(measured("m", 5_000_000, 1))))
        assertThat(absurd.current.media.single().frameRateKnown).isFalse()
        assertThat(ProjectSanity.problems(absurd.current)).isEmpty()
    }

    @Test
    fun `sin medidas el automatico solo activa el modo y conserva la frecuencia`() {
        val h = insert(history(), unmeasured("m"), "c1")
        val auto = h.execute(SetFrameRateAutoMeasured(emptyList()))
        assertThat(auto.current.canvas.frameRateAuto).isTrue()
        assertThat(auto.current.canvas.frameRateNum).isEqualTo(30)
        assertThat(auto.current.media).isEqualTo(h.current.media)
    }

    // --- Proyectos existentes ---

    private val v5 = """
        {"schemaVersion": 5, "id": "p", "name": "Existente", "canvas": {"width": 1080, "height": 1920, "frameRateNum": 30, "frameRateDen": 1},
         "media": [{"id": "m", "uri": "file:///m.mp4", "kind": "VIDEO", "durationUs": 3000000, "width": 2160, "height": 3840}],
         "tracks": [{"id": "main", "kind": "VIDEO", "clips": [
            {"id": "c", "mediaId": "m", "timelineStartUs": 0, "sourceStartUs": 0, "sourceDurationUs": 3000000}]}]}
    """.trimIndent()

    @Test
    fun `un documento del esquema 5 se abre sin cambiar su frecuencia ni volverse automatico`() {
        val decoded = ProjectCodec.decode(v5)
        assertThat(decoded.schemaVersion).isEqualTo(Project.CURRENT_SCHEMA_VERSION)
        assertThat(decoded.canvas).isEqualTo(Canvas(1080, 1920, 30, 1, frameRateAuto = false))
        assertThat(decoded.media.single().frameRateKnown).isFalse()
        assertThat(decoded.media.single().frameRate).isEqualTo(0.0)
        assertThat(ProjectValidator.validate(decoded)).isEmpty()
        assertThat(ProjectSanity.problems(decoded)).isEmpty()
        assertThat(ProjectCodec.decode(ProjectCodec.encode(decoded))).isEqualTo(decoded)
    }

    @Test
    fun `un documento del esquema 5 con 25 fijos queda en 25 aunque el medio sea de 60`() {
        val decoded = ProjectCodec.decode(v5.replace("\"frameRateNum\": 30", "\"frameRateNum\": 25"))
        val h = EditHistory(decoded).execute(SetCanvasSize(1080, 1350))
        assertThat(h.current.canvas.frameRateNum).isEqualTo(25)
        assertThat(h.current.canvas.frameRateAuto).isFalse()
    }

    @Test
    fun `la frecuencia y el modo viajan en el documento`() {
        val project = insert(history(), video("m", 60000, 1001), "c1").execute(SetFrameRateAuto).current
        val decoded = ProjectCodec.decode(ProjectCodec.encode(project))
        assertThat(decoded).isEqualTo(project)
        assertThat(decoded.canvas.frameRateNum).isEqualTo(60)
        assertThat(decoded.canvas.frameRateAuto).isTrue()
        assertThat(decoded.media.single().frameRateNum).isEqualTo(60000)
        assertThat(decoded.media.single().frameRateDen).isEqualTo(1001)
    }

    @Test
    fun `la validacion de limites rechaza frecuencias de medio absurdas`() {
        val project = insert(history(), video("m", 30, 1), "c1").current
        assertThat(ProjectSanity.problems(project)).isEmpty()
        val bad = project.copy(media = project.media.map { it.copy(frameRateNum = -1) })
        assertThat(ProjectSanity.problems(bad)).isNotEmpty()
        val zeroDen = project.copy(media = project.media.map { it.copy(frameRateDen = 0) })
        assertThat(ProjectSanity.problems(zeroDen)).isNotEmpty()
        val huge = project.copy(media = project.media.map { it.copy(frameRateNum = 5_000_000) })
        assertThat(ProjectSanity.problems(huge)).isNotEmpty()
    }
}
