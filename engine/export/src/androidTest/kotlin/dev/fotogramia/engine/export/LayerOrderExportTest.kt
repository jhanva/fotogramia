package dev.fotogramia.engine.export

import android.content.Context
import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.core.testing.SyntheticMedia
import dev.fotogramia.core.testing.SyntheticMedia.describe
import dev.fotogramia.core.testing.SyntheticMedia.pixelAt
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.TrackOrder
import dev.fotogramia.engine.model.edit.AddEmptyTrack
import dev.fotogramia.engine.model.edit.MoveTrack
import dev.fotogramia.engine.model.edit.RenameTrack
import dev.fotogramia.engine.model.edit.SetTrackLocked
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * ADR-0027: el orden visual de las capas de la línea de tiempo es el de la composición exportada.
 * Las superposiciones de video se dibujan en el orden del documento (la última, encima), los textos
 * siempre sobre todo el video y entre sí en el mismo orden. Cada prueba parte del documento, reordena
 * con [MoveTrack] y comprueba el color del píxel central del archivo exportado.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class LayerOrderExportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun image(id: String, color: Int): MediaRef =
        SyntheticMedia.imageRef(id, SyntheticMedia.solidPng(context, "order-$id", color))

    private fun export(project: Project): File {
        val output = File(context.cacheDir, "layer-order/${project.id}.mp4")
        runBlocking { Media3ExportEngine(context).export(project, output) }
        return output
    }

    private fun assertCenter(file: File, label: String, expected: Int) {
        val pixel = pixelAt(file, TIME_US, 0.5f, 0.5f)
        val distance = Math.abs(Color.red(pixel) - Color.red(expected)) +
            Math.abs(Color.green(pixel) - Color.green(expected)) +
            Math.abs(Color.blue(pixel) - Color.blue(expected))
        assertWithMessage("$label: esperado ${describe(expected)}, salió ${describe(pixel)}").that(distance).isAtMost(TOLERANCE)
    }

    private fun overlays(vararg ids: Pair<String, String>): List<Track> =
        ids.map { (track, media) -> Track(track, TrackKind.VIDEO, listOf(Clip("clip-$track", media, 0, 0, DURATION_US))) }

    private fun layered(name: String, tracks: List<Track>): Project = Project(
        id = name,
        name = name,
        canvas = SyntheticMedia.canvas(),
        media = listOf(image("red", Color.RED), image("blue", Color.BLUE), image("green", Color.GREEN)),
        tracks = tracks,
    )

    /** Rojo en la principal, azul y verde encima: el de arriba de la lista es el último del documento. */
    private fun videoProject(name: String) = layered(
        name,
        listOf(Track("main", TrackKind.VIDEO, listOf(Clip("a", "red", 0, 0, DURATION_US)))) + overlays("ovBlue" to "blue", "ovGreen" to "green"),
    )

    @Test
    fun laSuperposicionDeArribaEnLaLineaDeTiempoSeVeEncimaEnElExport() {
        val project = videoProject("overlay-order")
        assertWithMessage("la de arriba es la última del documento").that(TrackOrder.visual(project).map { it.id })
            .containsExactly("ovGreen", "ovBlue", "main").inOrder()
        assertCenter(export(project), "verde arriba", Color.GREEN)

        // Subir la azul (un paso hacia arriba en el orden visual) la pone encima de la verde.
        val swapped = MoveTrack("ovBlue", -1).apply(project)
        assertWithMessage("azul arriba del todo").that(TrackOrder.visual(swapped).map { it.id })
            .containsExactly("ovBlue", "ovGreen", "main").inOrder()
        assertCenter(export(swapped.copy(id = "overlay-order-swapped")), "azul arriba tras subirla", Color.BLUE)

        // Y bajarla otra vez devuelve el orden y el color originales.
        val restored = MoveTrack("ovBlue", 1).apply(swapped)
        assertWithMessage("el orden vuelve al inicial").that(restored.tracks).isEqualTo(project.tracks)
        assertCenter(export(restored.copy(id = "overlay-order-restored")), "verde arriba otra vez", Color.GREEN)
    }

    @Test
    fun crearBloquearYRenombrarPistasNoCambiaElExport() {
        val project = videoProject("overlay-manage")
        val managed = listOf(
            AddEmptyTrack(TrackKind.VIDEO, "emptyOverlay"),
            AddEmptyTrack(TrackKind.TEXT, "emptyText", "Rótulos"),
            AddEmptyTrack(TrackKind.AUDIO, "emptyAudio"),
            SetTrackLocked("ovBlue", true),
            RenameTrack("ovGreen", "Logotipo"),
        ).fold(project) { current, command -> command.apply(current) }
        assertWithMessage("hay pistas manuales vacías").that(managed.tracks.count { it.manual }).isEqualTo(3)
        assertCenter(export(managed.copy(id = "overlay-managed")), "verde arriba con pistas vacías, bloqueo y nombre", Color.GREEN)
        // Una superposición vacía creada a mano no tapa nada, ni siquiera estando en la capa más alta.
        assertWithMessage("la vacía es la capa más alta").that(TrackOrder.visual(managed).first { it.kind == TrackKind.VIDEO }.id).isEqualTo("emptyOverlay")
    }

    private fun textTrack(id: String, color: Int) = Track(
        id,
        TrackKind.TEXT,
        listOf(Clip("clip-$id", "", 0, 0, DURATION_US, text = TextSpec("MMMM", bold = true, sizeFraction = 0.3f, color = color, backgroundColor = color))),
    )

    @Test
    fun elTextoVaSiempreSobreElVideoAunqueSuPistaEsteAntesEnElDocumento() {
        val base = videoProject("text-over-video")
        // La pista de texto, la primera después de la principal en el documento, antes de las superposiciones.
        val project = base.copy(tracks = listOf(base.tracks[0], textTrack("title", Color.WHITE)) + base.tracks.drop(1))
        assertWithMessage("el texto es la fila de más arriba").that(TrackOrder.visual(project).first().id).isEqualTo("title")
        assertCenter(export(project), "texto blanco sobre las superposiciones", Color.WHITE)
    }

    @Test
    fun losTextosSeSuperponenEnElOrdenDeLaLineaDeTiempo() {
        val base = videoProject("text-order")
        val project = base.copy(tracks = base.tracks + textTrack("textMagenta", Color.rgb(255, 0, 255)) + textTrack("textYellow", Color.YELLOW))
        assertWithMessage("el último texto del documento es la fila de más arriba").that(TrackOrder.visual(project).first().id).isEqualTo("textYellow")
        assertCenter(export(project), "amarillo arriba", Color.YELLOW)

        val swapped = MoveTrack("textMagenta", -1).apply(project)
        assertWithMessage("magenta arriba del todo").that(TrackOrder.visual(swapped).first().id).isEqualTo("textMagenta")
        assertCenter(export(swapped.copy(id = "text-order-swapped")), "magenta arriba tras subirlo", Color.rgb(255, 0, 255))
    }

    private companion object {
        const val DURATION_US = 2_000_000L
        const val TIME_US = 1_000_000L

        /** Suma de diferencias por canal tras la compresión de video: los colores puros salen muy cerca. */
        const val TOLERANCE = 90
    }
}
