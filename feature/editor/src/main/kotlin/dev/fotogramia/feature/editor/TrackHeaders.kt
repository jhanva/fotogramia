package dev.fotogramia.feature.editor

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaIcons
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.TrackOrder

/** Color de cada tipo de pista, el mismo de sus clips. */
internal fun trackColor(kind: TrackKind) = when (kind) {
    TrackKind.VIDEO -> FotogramiaColors.TrackVideo
    TrackKind.TEXT -> FotogramiaColors.TrackText
    TrackKind.AUDIO -> FotogramiaColors.TrackAudio
}

/** Acciones de gestión de pistas de la línea de tiempo (ADR-0027). */
class TrackActions(
    val toggleLocked: (String) -> Unit,
    /** Sube (pasos negativos) o baja una pista dentro de su grupo. */
    val move: (String, Int) -> Unit,
    val rename: (String, String) -> Unit,
    /** Elimina una pista vacía. */
    val delete: (String) -> Unit,
    /** Crea una pista vacía del tipo dado. */
    val add: (TrackKind) -> Unit,
    /** Se intentó editar un clip de una pista bloqueada. */
    val locked: () -> Unit,
)

/**
 * Columna de cabeceras alineada con la timeline, una por fila en el mismo orden visual: un toque
 * oculta la pista (video y texto) o silencia la de audio y la principal, y una pulsación larga abre
 * el menú de la pista con subir, bajar, bloquear, renombrar, eliminar si está vacía y crear
 * pistas nuevas. Un candado marca las pistas bloqueadas.
 */
@Composable
internal fun TrackHeaders(project: Project, rows: List<Track>, actions: EditorActions) {
    val layout = remember(rows.map { project.isMainTrack(it.id) }) { TimelineRows(rows.map { project.isMainTrack(it.id) }) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    Box(Modifier.width(44.dp).height(layout.contentHeightDp.dp)) {
        rows.forEachIndexed { index, track ->
            val main = project.isMainTrack(track.id)
            val name = TrackOrder.displayName(project, track)
            val state = headerState(track, main, name)
            val tap = {
                when {
                    main -> actions.toggleMute()
                    track.kind == TrackKind.AUDIO -> actions.toggleTrackMuted(track.id)
                    else -> actions.toggleTrackHidden(track.id)
                }
            }
            val height = if (main) 48.dp else 40.dp
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = layout.center(index).dp - height / 2)
                    .width(44.dp)
                    .height(height)
                    .combinedClickable(
                        onClickLabel = state.clickLabel,
                        onLongClickLabel = "Opciones de la pista",
                        onClick = tap,
                        onLongClick = { menuFor = track.id },
                    )
                    .semantics { contentDescription = state.description },
                contentAlignment = Alignment.Center,
            ) {
                if (main) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(FotogramiaIcons.Video, contentDescription = null, tint = if (track.muted) FotogramiaColors.Negative else FotogramiaColors.TrackVideo, modifier = Modifier.size(22.dp))
                        if (track.muted) Icon(FotogramiaIcons.Mute, contentDescription = null, tint = FotogramiaColors.Negative, modifier = Modifier.size(16.dp))
                        else Text("Video", style = MaterialTheme.typography.labelSmall, color = FotogramiaColors.TextSecondary)
                    }
                } else {
                    Icon(state.icon, contentDescription = null, tint = if (state.off) FotogramiaColors.Negative else trackColor(track.kind), modifier = Modifier.size(18.dp))
                }
                if (track.locked) {
                    Icon(
                        FotogramiaIcons.Lock, contentDescription = null, tint = FotogramiaColors.TextPrimary,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 3.dp, bottom = if (main) 6.dp else 2.dp).size(11.dp),
                    )
                }
                // El menú cuelga de la cabecera para abrirse junto a su fila.
                if (menuFor == track.id) {
                    TrackMenu(
                        project = project,
                        track = track,
                        name = name,
                        actions = actions,
                        onRename = { menuFor = null; renaming = track.id },
                        onDismiss = { menuFor = null },
                    )
                }
            }
        }
    }
    renaming?.let { id ->
        val track = rows.firstOrNull { it.id == id }
        if (track == null) renaming = null
        else RenameTrackDialog(
            current = track.name,
            placeholder = TrackOrder.displayName(project, track.copy(name = "")),
            onConfirm = { actions.tracks.rename(id, it); renaming = null },
            onDismiss = { renaming = null },
        )
    }
}

private class HeaderState(val icon: ImageVector, val off: Boolean, val description: String, val clickLabel: String)

private fun headerState(track: Track, main: Boolean, name: String): HeaderState {
    val locked = if (track.locked) ", bloqueada" else ""
    return when {
        main -> HeaderState(FotogramiaIcons.Video, track.muted, "$name$locked${if (track.muted) ", silenciada" else ""}", if (track.muted) "Activar audio" else "Silenciar")
        track.kind == TrackKind.AUDIO ->
            if (track.muted) HeaderState(FotogramiaIcons.Mute, true, "$name, silenciada$locked", "Activar audio")
            else HeaderState(FotogramiaIcons.Music, false, "$name$locked", "Silenciar")
        track.hidden -> HeaderState(FotogramiaIcons.EyeOff, true, "$name, oculta$locked", "Mostrar")
        track.kind == TrackKind.TEXT -> HeaderState(FotogramiaIcons.Text, false, "$name$locked", "Ocultar")
        else -> HeaderState(FotogramiaIcons.Layers, false, "$name$locked", "Ocultar")
    }
}

@Composable
private fun TrackMenu(project: Project, track: Track, name: String, actions: EditorActions, onRename: () -> Unit, onDismiss: () -> Unit) {
    val main = project.isMainTrack(track.id)
    val (upRoom, downRoom) = TrackOrder.moveRoom(project, track.id)
    val empty = track.clips.isEmpty()
    val tracks = actions.tracks
    fun closing(action: () -> Unit): () -> Unit = { onDismiss(); action() }
    DropdownMenu(expanded = true, onDismissRequest = onDismiss) {
        Text(name, style = MaterialTheme.typography.labelLarge, color = FotogramiaColors.TextSecondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        if (!main) {
            DropdownMenuItem(
                text = { Text("Subir capa") }, enabled = upRoom > 0,
                leadingIcon = { Icon(FotogramiaIcons.ArrowUp, contentDescription = null, modifier = Modifier.size(20.dp)) },
                onClick = closing { tracks.move(track.id, -1) },
            )
            DropdownMenuItem(
                text = { Text("Bajar capa") }, enabled = downRoom > 0,
                leadingIcon = { Icon(FotogramiaIcons.ArrowDown, contentDescription = null, modifier = Modifier.size(20.dp)) },
                onClick = closing { tracks.move(track.id, 1) },
            )
        }
        if (!main && track.kind != TrackKind.AUDIO) {
            DropdownMenuItem(
                text = { Text(if (track.hidden) "Mostrar pista" else "Ocultar pista") },
                leadingIcon = { Icon(FotogramiaIcons.EyeOff, contentDescription = null, modifier = Modifier.size(20.dp)) },
                onClick = closing { actions.toggleTrackHidden(track.id) },
            )
        }
        if (track.kind != TrackKind.TEXT) {
            DropdownMenuItem(
                text = { Text(if (track.muted) "Activar audio" else "Silenciar") },
                leadingIcon = { Icon(FotogramiaIcons.Mute, contentDescription = null, modifier = Modifier.size(20.dp)) },
                onClick = closing { if (main) actions.toggleMute() else actions.toggleTrackMuted(track.id) },
            )
        }
        DropdownMenuItem(
            text = { Text(if (track.locked) "Desbloquear" else "Bloquear") },
            leadingIcon = { Icon(if (track.locked) FotogramiaIcons.Unlock else FotogramiaIcons.Lock, contentDescription = null, modifier = Modifier.size(20.dp)) },
            onClick = closing { tracks.toggleLocked(track.id) },
        )
        DropdownMenuItem(
            text = { Text("Renombrar") },
            leadingIcon = { Icon(FotogramiaIcons.Edit, contentDescription = null, modifier = Modifier.size(20.dp)) },
            onClick = onRename,
        )
        if (!main) {
            DropdownMenuItem(
                text = { Text(if (empty) "Eliminar pista" else "Eliminar (solo pistas vacías)") },
                // Con clips no se elimina: se borran sus clips antes.
                enabled = empty && !track.locked,
                leadingIcon = { Icon(FotogramiaIcons.Delete, contentDescription = null, modifier = Modifier.size(20.dp)) },
                onClick = closing { tracks.delete(track.id) },
            )
        }
        HorizontalDivider()
        for ((kind, label) in NEW_TRACK_ITEMS) {
            DropdownMenuItem(
                text = { Text(label) },
                leadingIcon = { Icon(FotogramiaIcons.Add, contentDescription = null, modifier = Modifier.size(20.dp)) },
                onClick = closing { tracks.add(kind) },
            )
        }
    }
}

private val NEW_TRACK_ITEMS = listOf(
    TrackKind.TEXT to "Nueva pista de texto",
    TrackKind.VIDEO to "Nueva pista de superposición",
    TrackKind.AUDIO to "Nueva pista de audio",
)

@Composable
private fun RenameTrackDialog(current: String, placeholder: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Renombrar pista") },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(TrackOrder.MAX_NAME_LENGTH) },
                    singleLine = true,
                    placeholder = { Text(placeholder) },
                    supportingText = { Text("Vacío restaura el nombre por defecto") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = FotogramiaColors.Accent, cursorColor = FotogramiaColors.Accent),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
