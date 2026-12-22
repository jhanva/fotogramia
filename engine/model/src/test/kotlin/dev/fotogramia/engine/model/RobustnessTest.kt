package dev.fotogramia.engine.model

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

/** Documentos y tablas dañados o manipulados (Fase 5, bloque B). */
class RobustnessTest {

    private fun project(
        canvas: Canvas = Canvas(1080, 1920),
        media: List<MediaRef> = listOf(MediaRef("m", "content://media/external/video/1", MediaKind.VIDEO, 5_000_000, 1920, 1080)),
        clips: List<Clip> = listOf(Clip("c", "m", 0, 0, 5_000_000)),
    ) = Project(id = "p", name = "p", canvas = canvas, media = media, tracks = listOf(Track("main", TrackKind.VIDEO, clips)))

    @Test
    fun `un proyecto normal no tiene problemas`() {
        assertThat(ProjectSanity.problems(project())).isEmpty()
    }

    @Test
    fun `se rechazan lienzos, cuadros por segundo y tamanos absurdos`() {
        assertThat(ProjectSanity.problems(project(canvas = Canvas(100_000, 1920)))).isNotEmpty()
        assertThat(ProjectSanity.problems(project(canvas = Canvas(1080, 1920, frameRateNum = 1000)))).isNotEmpty()
        val huge = MediaRef("m", "content://x/1", MediaKind.VIDEO, ProjectSanity.MAX_DURATION_US + 1, 1920, 1080)
        assertThat(ProjectSanity.problems(project(media = listOf(huge)))).isNotEmpty()
    }

    @Test
    fun `un nombre de pista desmedido es un problema y uno normal no`() {
        val base = project()
        val named = base.copy(tracks = base.tracks.map { it.copy(name = "Principal", manual = true) })
        assertThat(ProjectSanity.problems(named)).isEmpty()
        val huge = base.copy(tracks = base.tracks.map { it.copy(name = "x".repeat(ProjectSanity.MAX_NAME_LENGTH + 1)) })
        assertThat(ProjectSanity.problems(huge)).contains("Nombre de pista demasiado largo")
    }

    @Test
    fun `solo se admiten URI de contenido y de archivo`() {
        val web = MediaRef("m", "https://example.com/v.mp4", MediaKind.VIDEO, 5_000_000, 1920, 1080)
        assertThat(ProjectSanity.problems(project(media = listOf(web)))).isNotEmpty()
        val file = MediaRef("m", "file:///data/user/0/x/v.mp4", MediaKind.VIDEO, 5_000_000, 1920, 1080)
        assertThat(ProjectSanity.problems(project(media = listOf(file)))).isEmpty()
        assertThat(ProjectSanity.allowedUri("CONTENT://media/1")).isTrue()
        assertThat(ProjectSanity.allowedUri("javascript:alert(1)")).isFalse()
        assertThat(ProjectSanity.allowedUri("sin-esquema")).isFalse()
    }

    @Test
    fun `documentos que no son proyectos fallan con una excepcion controlada`() {
        listOf("", "{", "[]", "null", "{\"schemaVersion\": 99}", "{\"schemaVersion\": \"x\"}", "{\"id\": 1}").forEach { text ->
            val result = runCatching { ProjectCodec.decode(text) }
            assertThat(result.isFailure).isTrue()
            assertThat(result.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Test
    fun `LUT con dominio vacio, numeros no finitos o demasiadas entradas se rechaza`() {
        val grid = (0 until 8).joinToString("\n") { "0 0 0" }
        assertThrows(CubeLutException::class.java) { CubeLut.parse("LUT_3D_SIZE 2\nDOMAIN_MIN 0 0 0\nDOMAIN_MAX 0 1 1\n$grid") }
        assertThrows(CubeLutException::class.java) { CubeLut.parse("LUT_3D_SIZE 2\n" + grid.replaceFirst("0 0 0", "NaN 0 0")) }
        val tooMany = (0 until 65 * 65 * 65 + 1).joinToString("\n") { "0 0 0" }
        assertThrows(CubeLutException::class.java) { CubeLut.parse("LUT_3D_SIZE 65\n$tooMany") }
        assertThat(CubeLut.parse("LUT_3D_SIZE 2\n$grid").size).isEqualTo(2)
    }
}
