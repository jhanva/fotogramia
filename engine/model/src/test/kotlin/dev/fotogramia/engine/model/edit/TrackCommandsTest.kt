package dev.fotogramia.engine.model.edit

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectCodec
import dev.fotogramia.engine.model.ProjectSanity
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.TrackOrder
import org.junit.Assert.assertThrows
import org.junit.Test

/** Orden visual de las capas y gestión manual de pistas (ADR-0027). */
class TrackCommandsTest {

    private val video = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 10_000_000, hasAudio = true)
    private val image = MediaRef("i", "content://i", MediaKind.IMAGE, durationUs = 0)
    private val song = MediaRef("s", "content://s", MediaKind.AUDIO, durationUs = 20_000_000)

    private val base = EditCommand.InsertMedia("main", listOf(video), listOf("a")).apply(
        Project(id = "p", name = "p", canvas = Canvas(1080, 1920), tracks = listOf(Track("main", TrackKind.VIDEO))),
    )

    /** Proyecto con una superposición, dos textos y dos audios, creados por el camino normal. */
    private val layered: Project = listOf<EditCommand>(
        AddToLayer.media(TrackKind.AUDIO, song, "m1", "au1", startUs = 0),
        AddToLayer.text("x1", "tx1", 0, 4_000_000, TextSpec("Uno")),
        AddToLayer.media(TrackKind.VIDEO, image, "o1", "ov1", startUs = 0),
        AddToLayer.text("x2", "tx2", 1_000_000, 4_000_000, TextSpec("Dos")),
        AddToLayer.media(TrackKind.VIDEO, image, "o2", "ov2", startUs = 1_000_000),
        AddToLayer.media(TrackKind.AUDIO, song, "m2", "au2", startUs = 1_000_000),
    ).fold(base) { project, command -> command.apply(project) }

    private fun ids(project: Project) = TrackOrder.visual(project).map { it.id }

    // --- Orden visual ---

    @Test
    fun `el orden visual pone texto y superposiciones sobre la principal y el audio debajo`() {
        // Documento: main, au1, tx1, ov1, tx2, ov2, au2. Texto y superposiciones, de la capa más alta a la más baja.
        assertThat(layered.tracks.map { it.id }).containsExactly("main", "au1", "tx1", "ov1", "tx2", "ov2", "au2").inOrder()
        assertThat(ids(layered)).containsExactly("tx2", "tx1", "ov2", "ov1", "main", "au1", "au2").inOrder()
    }

    @Test
    fun `el orden visual no cambia el orden del documento ni la composicion`() {
        val before = layered.tracks
        ids(layered)
        assertThat(layered.tracks).isEqualTo(before)
        assertThat(layered.mainTrack?.id).isEqualTo("main")
    }

    @Test
    fun `un proyecto anterior sin nombres ni marcas se ordena igual`() {
        val v4 = ProjectCodec.encode(layered)
            .replace("\"schemaVersion\": ${Project.CURRENT_SCHEMA_VERSION}", "\"schemaVersion\": 4")
            .replace(Regex("""\s*"name": "",\s*"manual": false"""), "")
        val decoded = ProjectCodec.decode(v4.replace(Regex(""",\s*\}"""), "}"))
        assertThat(decoded.schemaVersion).isEqualTo(Project.CURRENT_SCHEMA_VERSION)
        assertThat(ids(decoded)).isEqualTo(ids(layered))
        assertThat(decoded.tracks.none { it.manual || it.name.isNotEmpty() }).isTrue()
    }

    @Test
    fun `nombres por defecto contados desde la capa mas baja`() {
        val names = TrackOrder.visual(layered).map { TrackOrder.displayName(layered, it) }
        assertThat(names).containsExactly("Texto 2", "Texto 1", "Superposición 2", "Superposición 1", "Principal", "Audio 1", "Audio 2").inOrder()
        val renamed = RenameTrack("ov2", "  Logo  ").apply(layered)
        assertThat(TrackOrder.displayName(renamed, renamed.tracks.first { it.id == "ov2" })).isEqualTo("Logo")
    }

    // --- Crear ---

    @Test
    fun `crear pistas vacias de cada tipo las deja en el extremo de su grupo`() {
        val withText = AddEmptyTrack(TrackKind.TEXT, "nt").apply(layered)
        val withOverlay = AddEmptyTrack(TrackKind.VIDEO, "nv").apply(withText)
        val withAudio = AddEmptyTrack(TrackKind.AUDIO, "na", "Voz").apply(withOverlay)
        assertThat(ids(withAudio)).containsExactly("nt", "tx2", "tx1", "nv", "ov2", "ov1", "main", "au1", "au2", "na").inOrder()
        assertThat(withAudio.tracks.filter { it.manual }.map { it.id }).containsExactly("nt", "nv", "na")
        assertThat(withAudio.tracks.first { it.id == "na" }.name).isEqualTo("Voz")
        assertThat(ProjectValidator.validate(withAudio)).isEmpty()
        assertThat(withAudio.mainTrack?.id).isEqualTo("main")
    }

    @Test
    fun `una pista creada a mano sobrevive vacia y las automaticas desaparecen`() {
        val manual = AddEmptyTrack(TrackKind.TEXT, "nt").apply(base)
        val filled = AddToLayer.text("x", "otra", 0, 1_000_000, TextSpec("Hola")).apply(manual)
        // El clip nuevo entra en la pista vacía que ya existe en lugar de crear otra.
        assertThat(filled.tracks.map { it.id }).containsExactly("main", "nt").inOrder()
        val emptied = EditCommand.Delete("x").apply(filled)
        assertThat(emptied.tracks.map { it.id }).containsExactly("main", "nt").inOrder()
        val auto = AddToLayer.text("y", "auto", 0, 1_000_000, TextSpec("Hola")).apply(base)
        assertThat(EditCommand.Delete("y").apply(auto).tracks.map { it.id }).containsExactly("main")
    }

    @Test
    fun `una superposicion vacia no se vuelve la principal`() {
        val project = AddEmptyTrack(TrackKind.VIDEO, "nv").apply(base)
        assertThat(project.mainTrack?.id).isEqualTo("main")
        assertThrows(EditException::class.java) { AddEmptyTrack(TrackKind.VIDEO, "nv").apply(Project(id = "p", name = "p", canvas = Canvas(1080, 1920))) }
    }

    @Test
    fun `crear rechaza ids repetidos nombres largos y exceso de pistas`() {
        assertThrows(EditException::class.java) { AddEmptyTrack(TrackKind.TEXT, "main").apply(base) }
        assertThrows(EditException::class.java) { AddEmptyTrack(TrackKind.TEXT, "nt", "x".repeat(TrackOrder.MAX_NAME_LENGTH + 1)).apply(base) }
        val full = base.copy(tracks = base.tracks + (1 until ProjectSanity.MAX_TRACKS).map { Track("t$it", TrackKind.TEXT) })
        assertThat(full.tracks).hasSize(ProjectSanity.MAX_TRACKS)
        assertThrows(EditException::class.java) { AddEmptyTrack(TrackKind.TEXT, "extra").apply(full) }
    }

    // --- Reordenar ---

    @Test
    fun `subir una superposicion la dibuja encima de la otra`() {
        val moved = MoveTrack("ov1", -1).apply(layered)
        assertThat(ids(moved)).containsExactly("tx2", "tx1", "ov1", "ov2", "main", "au1", "au2").inOrder()
        // En el documento la última pista de video es la capa superior.
        assertThat(moved.tracks.filter { it.kind == TrackKind.VIDEO }.map { it.id }).containsExactly("main", "ov2", "ov1").inOrder()
        assertThat(moved.mainTrack?.id).isEqualTo("main")
        assertThat(ProjectValidator.validate(moved)).isEmpty()
    }

    @Test
    fun `subir y bajar se deshacen entre si y conservan los clips`() {
        val moved = MoveTrack("tx1", -1).apply(layered)
        assertThat(ids(moved).take(2)).containsExactly("tx1", "tx2").inOrder()
        assertThat(MoveTrack("tx1", 1).apply(moved)).isEqualTo(layered)
        assertThat(moved.tracks.flatMap { it.clips }.map { it.id }.toSet()).isEqualTo(layered.tracks.flatMap { it.clips }.map { it.id }.toSet())
    }

    @Test
    fun `reordenar audio ocupa los mismos huecos del documento`() {
        val moved = MoveTrack("au2", -1).apply(layered)
        assertThat(ids(moved).takeLast(2)).containsExactly("au2", "au1").inOrder()
        // Las pistas de otros grupos no se mueven del documento.
        val slots = { project: Project -> project.tracks.mapIndexedNotNull { i, t -> if (t.kind != TrackKind.AUDIO) i to t.id else null } }
        assertThat(slots(moved)).isEqualTo(slots(layered))
    }

    @Test
    fun `reordenar no cruza grupos ni mueve la principal`() {
        assertThrows(EditException::class.java) { MoveTrack("main", -1).apply(layered) }
        assertThrows(EditException::class.java) { MoveTrack("tx2", -1).apply(layered) }
        assertThrows(EditException::class.java) { MoveTrack("ov1", 1).apply(layered) }
        assertThrows(EditException::class.java) { MoveTrack("au2", 1).apply(layered) }
        assertThrows(EditException::class.java) { MoveTrack("nada", 1).apply(layered) }
        assertThat(TrackOrder.moveRoom(layered, "ov2")).isEqualTo(0 to 1)
        assertThat(TrackOrder.moveRoom(layered, "ov1")).isEqualTo(1 to 0)
        assertThat(TrackOrder.moveRoom(layered, "main")).isEqualTo(0 to 0)
    }

    @Test
    fun `mover varios pasos de una vez`() {
        val three = AddEmptyTrack(TrackKind.TEXT, "t3").apply(layered)
        val moved = MoveTrack("t3", 2).apply(three)
        assertThat(ids(moved).take(3)).containsExactly("tx2", "tx1", "t3").inOrder()
    }

    // --- Bloquear, renombrar, ocultar, silenciar ---

    @Test
    fun `bloquear impide editar los clips pero no ocultar ni silenciar`() {
        val locked = SetTrackLocked("ov1", true).apply(layered)
        assertThrows(EditException::class.java) { EditCommand.Delete("o1").apply(locked) }
        assertThrows(EditException::class.java) { EditCommand.Trim("o1", 0, 1_000_000).apply(locked) }
        assertThrows(EditException::class.java) { MoveInTime("o1", 500_000).apply(locked) }
        assertThat(SetTrackHidden("ov1", true).apply(locked).tracks.first { it.id == "ov1" }.hidden).isTrue()
        assertThat(EditCommand.SetTrackMuted("ov1", true).apply(locked).tracks.first { it.id == "ov1" }.muted).isTrue()
        assertThat(MoveTrack("ov1", -1).apply(locked).tracks.first { it.id == "ov1" }.locked).isTrue()
        assertThat(SetTrackLocked("ov1", false).apply(locked)).isEqualTo(layered)
    }

    @Test
    fun `un clip no entra en una pista bloqueada ni la adicion automatica la usa`() {
        val lockedDestination = SetTrackLocked("ov1", true).apply(layered)
        assertThrows(EditException::class.java) { MoveInTime("o2", 5_000_000, toTrackId = "ov1").apply(lockedDestination) }
        // La adición automática salta la pista bloqueada y usa la siguiente donde cabe.
        val skipped = AddToLayer.media(TrackKind.VIDEO, image, "o3", "ov3", startUs = 5_000_000).apply(lockedDestination)
        assertThat(skipped.tracks.first { it.id == "ov2" }.clips.map { it.id }).contains("o3")
        assertThat(skipped.tracks.first { it.id == "ov1" }.clips.map { it.id }).containsExactly("o1")
        // Con todas bloqueadas se crea una pista nueva.
        val bothLocked = SetTrackLocked("ov2", true).apply(lockedDestination)
        val created = AddToLayer.media(TrackKind.VIDEO, image, "o3", "ov3", startUs = 5_000_000).apply(bothLocked)
        assertThat(created.tracks.first { it.id == "ov3" }.clips.map { it.id }).containsExactly("o3")
    }

    @Test
    fun `renombrar recorta y un nombre en blanco restaura el de defecto`() {
        val renamed = RenameTrack("tx1", "  Subtítulos ").apply(layered)
        assertThat(renamed.tracks.first { it.id == "tx1" }.name).isEqualTo("Subtítulos")
        assertThat(RenameTrack("tx1", "   ").apply(renamed).tracks.first { it.id == "tx1" }.name).isEmpty()
        assertThrows(EditException::class.java) { RenameTrack("tx1", "x".repeat(TrackOrder.MAX_NAME_LENGTH + 1)).apply(layered) }
        assertThrows(EditException::class.java) { RenameTrack("nada", "Algo").apply(layered) }
    }

    // --- Eliminar vacías ---

    @Test
    fun `solo se eliminan pistas vacias y no la principal`() {
        val empty = AddEmptyTrack(TrackKind.AUDIO, "na").apply(layered)
        assertThat(ids(DeleteEmptyTrack("na").apply(empty))).isEqualTo(ids(layered))
        assertThrows(EditException::class.java) { DeleteEmptyTrack("ov1").apply(layered) }
        assertThrows(EditException::class.java) { DeleteEmptyTrack("main").apply(layered) }
        assertThrows(EditException::class.java) { DeleteEmptyTrack("nada").apply(layered) }
        assertThrows(EditException::class.java) { DeleteEmptyTrack("na").apply(SetTrackLocked("na", true).apply(empty)) }
    }

    // --- Historial ---

    @Test
    fun `cada gestion de pistas se deshace y se rehace`() {
        val commands = listOf(
            AddEmptyTrack(TrackKind.TEXT, "nt"),
            RenameTrack("nt", "Rótulos"),
            SetTrackLocked("nt", true),
            SetTrackLocked("nt", false),
            MoveTrack("nt", 1),
            DeleteEmptyTrack("nt"),
        )
        var history = EditHistory(layered)
        val snapshots = mutableListOf(layered)
        commands.forEach { command ->
            history = history.execute(command)
            snapshots += history.current
        }
        assertThat(history.undoLabel).isEqualTo("Eliminar pista")
        for (index in commands.indices.reversed()) {
            history = history.undo()
            assertThat(history.current).isEqualTo(snapshots[index])
        }
        assertThat(history.canUndo).isFalse()
        repeat(commands.size) { history = history.redo() }
        assertThat(history.current).isEqualTo(snapshots.last())
    }

    @Test
    fun `el codec conserva nombre y marca de pista manual`() {
        val project = RenameTrack("nt", "Rótulos").apply(AddEmptyTrack(TrackKind.TEXT, "nt").apply(layered))
        assertThat(ProjectCodec.decode(ProjectCodec.encode(project))).isEqualTo(project)
    }
}
