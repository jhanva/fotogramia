package dev.fotogramia.feature.editor

import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaIcons
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.core.designsystem.TimeFormat
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.TransitionType
import dev.fotogramia.engine.playback.PlaybackState

@Composable
fun EditorRoute(
    thumbnails: ThumbnailCache,
    onBack: () -> Unit,
    onExport: (String) -> Unit,
    viewModel: EditorViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val playback = viewModel.playback.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.pause() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshMissingMedia() }

    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        viewModel.addMedia(uris)
    }
    var relinkTarget by remember { mutableStateOf<String?>(null) }
    val pickReplacement = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = relinkTarget
        relinkTarget = null
        if (uri != null && target != null) viewModel.relink(target, uri)
    }

    EditorScreen(
        state = state,
        playback = playback,
        thumbnails = thumbnails,
        onBack = onBack,
        onExport = {
            viewModel.pause()
            state.project?.let { onExport(it.id) }
        },
        onAddMedia = {
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        },
        onRelink = { mediaId ->
            val kind = state.project?.mediaById(mediaId)?.kind
            relinkTarget = mediaId
            pickReplacement.launch(arrayOf(if (kind == MediaKind.IMAGE) "image/*" else "video/*"))
        },
        actions = EditorActions(
            undo = viewModel::undo,
            redo = viewModel::redo,
            split = viewModel::splitAtPlayhead,
            delete = viewModel::deleteSelected,
            duplicate = viewModel::duplicateSelected,
            join = viewModel::joinWithNext,
            transition = viewModel::setTransition,
            toggleMute = viewModel::toggleMainTrackMuted,
            togglePlayback = viewModel::togglePlayback,
            pause = viewModel::pause,
            seek = viewModel::seekTo,
            select = viewModel::select,
            trim = viewModel::trim,
            move = viewModel::move,
            attach = viewModel::attachSurface,
            detach = viewModel::detachSurface,
            messageShown = viewModel::consumeMessage,
        ),
    )
}

class EditorActions(
    val undo: () -> Unit,
    val redo: () -> Unit,
    val split: () -> Unit,
    val delete: () -> Unit,
    val duplicate: () -> Unit,
    val join: () -> Unit,
    val transition: (TransitionType?) -> Unit,
    val toggleMute: () -> Unit,
    val togglePlayback: () -> Unit,
    val pause: () -> Unit,
    val seek: (Long, Boolean) -> Unit,
    val select: (String?) -> Unit,
    val trim: (String, Long, Long) -> Unit,
    val move: (String, Int) -> Unit,
    val attach: (SurfaceView) -> Unit,
    val detach: (SurfaceView) -> Unit,
    val messageShown: () -> Unit,
)

@Composable
fun EditorScreen(
    state: EditorUiState,
    playback: State<PlaybackState>,
    thumbnails: ThumbnailCache,
    onBack: () -> Unit,
    onExport: () -> Unit,
    onAddMedia: () -> Unit,
    onRelink: (String) -> Unit,
    actions: EditorActions,
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            actions.messageShown()
        }
    }
    val project = state.project
    Box(Modifier.fillMaxSize().background(FotogramiaColors.Background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            TopBar(state, onBack, onExport, actions)
            when {
                state.loadError != null -> CenterMessage(state.loadError)
                project == null -> Spacer(Modifier.weight(1f))
                else -> {
                    Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
                        Box(Modifier.aspectRatio(project.canvas.width.toFloat() / project.canvas.height)) {
                            AndroidView(
                                factory = { context -> SurfaceView(context).also(actions.attach) },
                                onRelease = actions.detach,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (!state.hasClips) {
                                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("El proyecto está vacío", color = FotogramiaColors.TextSecondary)
                                    Spacer(Modifier.height(FotogramiaSpacing.sm))
                                    Button(
                                        onClick = onAddMedia,
                                        colors = ButtonDefaults.buttonColors(containerColor = FotogramiaColors.Accent, contentColor = FotogramiaColors.OnAccent),
                                    ) { Text("Añadir videos o fotos") }
                                }
                            }
                        }
                        PreviewError(playback, Modifier.align(Alignment.BottomCenter))
                        if (state.importing) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter), color = FotogramiaColors.Accent)
                    }
                    MissingMediaBanner(state, onRelink)
                    Transport(playback, actions.togglePlayback)
                    val track = state.mainTrack
                    if (track != null && track.clips.isNotEmpty()) {
                        Timeline(
                            project = project,
                            track = track,
                            positionUs = { playback.value.positionUs },
                            selectedClipId = state.selectedClipId,
                            missingMediaIds = state.missingMediaIds,
                            thumbnails = thumbnails,
                            onScrubStart = actions.pause,
                            onScrub = { us, finished -> actions.seek(us, !finished) },
                            onSelect = actions.select,
                            onTrim = actions.trim,
                            onMove = actions.move,
                            onAddMedia = onAddMedia,
                        )
                    } else {
                        Spacer(Modifier.height(110.dp))
                    }
                    Toolbar(state, onAddMedia, actions)
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 96.dp))
    }
}

@Composable
private fun TopBar(state: EditorUiState, onBack: () -> Unit, onExport: () -> Unit, actions: EditorActions) {
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = FotogramiaSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(FotogramiaIcons.Back, contentDescription = "Volver a proyectos") }
        Text(
            state.project?.name.orEmpty(),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = actions.undo, enabled = state.canUndo) {
            Icon(FotogramiaIcons.Undo, contentDescription = state.undoLabel?.let { "Deshacer: $it" } ?: "Deshacer")
        }
        IconButton(onClick = actions.redo, enabled = state.canRedo) {
            Icon(FotogramiaIcons.Redo, contentDescription = state.redoLabel?.let { "Rehacer: $it" } ?: "Rehacer")
        }
        Button(
            onClick = onExport,
            enabled = state.hasClips && state.missingMediaIds.isEmpty(),
            colors = ButtonDefaults.buttonColors(containerColor = FotogramiaColors.Accent, contentColor = FotogramiaColors.OnAccent),
            modifier = Modifier.padding(end = FotogramiaSpacing.sm),
        ) { Text("Exportar") }
    }
}

@Composable
private fun CenterMessage(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = FotogramiaColors.TextSecondary)
    }
}

@Composable
private fun MissingMediaBanner(state: EditorUiState, onRelink: (String) -> Unit) {
    val first = state.missingMediaIds.firstOrNull() ?: return
    val count = state.missingMediaIds.size
    Row(
        Modifier.fillMaxWidth().background(FotogramiaColors.Negative.copy(alpha = 0.18f)).padding(horizontal = FotogramiaSpacing.md, vertical = FotogramiaSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(FotogramiaIcons.Warning, contentDescription = null, tint = FotogramiaColors.Negative, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(FotogramiaSpacing.sm))
        Text(
            if (count == 1) "Un medio ya no está disponible" else "$count medios ya no están disponibles",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { onRelink(first) }) { Text("Reemplazar") }
    }
}

/** Lee el estado de reproducción en su propio ámbito para no recomponer toda la pantalla. */
@Composable
private fun PreviewError(playback: State<PlaybackState>, modifier: Modifier) {
    val error = playback.value.error ?: return
    Text("No se puede previsualizar: $error", color = FotogramiaColors.Negative, modifier = modifier.padding(FotogramiaSpacing.md))
}

@Composable
private fun Transport(playbackState: State<PlaybackState>, onTogglePlayback: () -> Unit) {
    val playback = playbackState.value
    Row(
        Modifier.fillMaxWidth().padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${TimeFormat.precise(playback.positionUs)} / ${TimeFormat.precise(playback.durationUs)}",
            style = MaterialTheme.typography.labelMedium,
            color = FotogramiaColors.TextSecondary,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = onTogglePlayback,
            enabled = playback.durationUs > 0,
            modifier = Modifier.size(44.dp).background(FotogramiaColors.SurfaceRaised, CircleShape),
        ) {
            Icon(
                if (playback.isPlaying) FotogramiaIcons.Pause else FotogramiaIcons.Play,
                contentDescription = if (playback.isPlaying) "Pausar" else "Reproducir",
            )
        }
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun Toolbar(state: EditorUiState, onAddMedia: () -> Unit, actions: EditorActions) {
    val hasSelection = state.selectedClip != null
    var transitionMenu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .background(FotogramiaColors.Surface)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = FotogramiaSpacing.sm, vertical = FotogramiaSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.xs),
    ) {
        ToolButton(FotogramiaIcons.Media, "Añadir", enabled = !state.importing, onClick = onAddMedia)
        ToolButton(FotogramiaIcons.Split, "Dividir", enabled = state.hasClips, onClick = actions.split)
        ToolButton(FotogramiaIcons.Delete, "Borrar", enabled = hasSelection, onClick = actions.delete)
        ToolButton(FotogramiaIcons.Duplicate, "Duplicar", enabled = hasSelection, onClick = actions.duplicate)
        ToolButton(FotogramiaIcons.Join, "Unir", enabled = hasSelection, onClick = actions.join)
        Box {
            ToolButton(FotogramiaIcons.Transition, "Transición", enabled = hasSelection) { transitionMenu = true }
            DropdownMenu(expanded = transitionMenu, onDismissRequest = { transitionMenu = false }) {
                DropdownMenuItem(text = { Text("Fundido cruzado") }, onClick = { transitionMenu = false; actions.transition(TransitionType.CROSSFADE) })
                DropdownMenuItem(text = { Text("Barrido a la izquierda") }, onClick = { transitionMenu = false; actions.transition(TransitionType.WIPE_LEFT) })
                DropdownMenuItem(text = { Text("Sin transición") }, onClick = { transitionMenu = false; actions.transition(null) })
            }
        }
        val muted = state.mainTrack?.muted == true
        ToolButton(if (muted) FotogramiaIcons.Mute else FotogramiaIcons.Volume, if (muted) "Sin audio" else "Audio", enabled = state.hasClips, onClick = actions.toggleMute)
    }
}

@Composable
private fun ToolButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val color = if (enabled) FotogramiaColors.TextPrimary else FotogramiaColors.TextSecondary.copy(alpha = 0.4f)
    Column(
        Modifier
            .widthIn(min = 64.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .background(Color.Transparent, RoundedCornerShape(8.dp))
            .padding(vertical = FotogramiaSpacing.xs, horizontal = FotogramiaSpacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}
