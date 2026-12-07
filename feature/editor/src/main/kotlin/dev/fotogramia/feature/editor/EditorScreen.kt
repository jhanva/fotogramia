package dev.fotogramia.feature.editor

import android.view.SurfaceHolder
import android.view.SurfaceView
import java.util.Locale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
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
            transitionToAll = viewModel::applyTransitionToAll,
            toggleMute = viewModel::toggleMainTrackMuted,
            togglePlayback = viewModel::togglePlayback,
            pause = viewModel::pause,
            seek = viewModel::seekTo,
            select = viewModel::select,
            trim = viewModel::trim,
            move = viewModel::move,
            attach = viewModel::attachSurface,
            redraw = viewModel::redrawAfterResize,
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
    val transition: (TransitionType?, Long) -> Unit,
    val transitionToAll: (TransitionType?, Long) -> Unit,
    val toggleMute: () -> Unit,
    val togglePlayback: () -> Unit,
    val pause: () -> Unit,
    val seek: (Long, Boolean) -> Unit,
    val select: (String?) -> Unit,
    val trim: (String, Long, Long) -> Unit,
    val move: (String, Int) -> Unit,
    val attach: (SurfaceView) -> Unit,
    val redraw: () -> Unit,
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
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var transitionPanel by rememberSaveable { mutableStateOf(false) }
    val nothingSelected = state.selectedClip == null
    LaunchedEffect(nothingSelected) { if (nothingSelected) transitionPanel = false }
    BackHandler(enabled = fullscreen) { fullscreen = false }
    BackHandler(enabled = transitionPanel && !fullscreen) { transitionPanel = false }

    Box(Modifier.fillMaxSize().background(FotogramiaColors.Background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            if (!fullscreen) TopBar(state, onBack, onExport)
            when {
                state.loadError != null -> CenterMessage(state.loadError)
                project == null -> Spacer(Modifier.weight(1f))
                else -> {
                    Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
                        Box(Modifier.aspectRatio(project.canvas.width.toFloat() / project.canvas.height)) {
                            AndroidView(
                                factory = { context ->
                                    SurfaceView(context).also { view ->
                                        view.holder.addCallback(object : SurfaceHolder.Callback {
                                            override fun surfaceCreated(holder: SurfaceHolder) = Unit
                                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = actions.redraw()
                                            override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
                                        })
                                        actions.attach(view)
                                    }
                                },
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
                        PreviewError(playback, Modifier.align(Alignment.TopCenter))
                        if (state.importing) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter), color = FotogramiaColors.Accent)
                        if (state.hasClips) {
                            ViewerControls(
                                muted = state.mainTrack?.muted == true,
                                fullscreen = fullscreen,
                                playback = playback,
                                onToggleMute = actions.toggleMute,
                                onToggleFullscreen = { fullscreen = !fullscreen },
                                onTogglePlayback = actions.togglePlayback,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                    if (!fullscreen) {
                        MissingMediaBanner(state, onRelink)
                        Transport(state, playback, actions)
                        val track = state.mainTrack
                        if (track != null && track.clips.isNotEmpty()) {
                            Row(Modifier.fillMaxWidth()) {
                                TrackHeader(muted = track.muted)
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
                                    onTransitionTap = { transitionPanel = true },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        } else {
                            Spacer(Modifier.height(TIMELINE_HEIGHT))
                        }
                        val selected = state.selectedClip
                        if (transitionPanel && selected != null) {
                            TransitionPanel(
                                current = selected.transitionIn,
                                maxDurationUs = state.transitionMaxUs,
                                onCancel = { transitionPanel = false },
                                onConfirm = { type, duration ->
                                    transitionPanel = false
                                    actions.transition(type, duration)
                                },
                                onApplyToAll = { type, duration ->
                                    transitionPanel = false
                                    actions.transitionToAll(type, duration)
                                },
                            )
                        } else {
                            Toolbar(state, onAddMedia, onOpenTransitions = { transitionPanel = true }, actions)
                        }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 96.dp))
    }
}

@Composable
private fun TopBar(state: EditorUiState, onBack: () -> Unit, onExport: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(64.dp).padding(horizontal = FotogramiaSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(FotogramiaIcons.Back, contentDescription = "Volver a proyectos") }
        Column(Modifier.weight(1f)) {
            Text(
                state.project?.name.orEmpty(),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            state.project?.canvas?.let { canvas ->
                Row(horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.xs), modifier = Modifier.padding(top = 2.dp)) {
                    InfoChip("${canvas.width}×${canvas.height}")
                    val fps = canvas.frameRateNum.toDouble() / canvas.frameRateDen
                    InfoChip(if (fps % 1.0 == 0.0) "${fps.toInt()} fps" else String.format(Locale.ROOT, "%.2f fps", fps))
                }
            }
        }
        Button(
            onClick = onExport,
            enabled = state.hasClips && state.missingMediaIds.isEmpty(),
            colors = ButtonDefaults.buttonColors(containerColor = FotogramiaColors.Accent, contentColor = FotogramiaColors.OnAccent),
            modifier = Modifier.padding(end = FotogramiaSpacing.sm),
        ) {
            Icon(FotogramiaIcons.Export, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(FotogramiaSpacing.xs))
            Text("Exportar")
        }
    }
}

@Composable
private fun InfoChip(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = FotogramiaColors.TextSecondary,
        modifier = Modifier
            .background(FotogramiaColors.SurfaceRaised, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** Botones flotantes del visor: silencio y pantalla completa; en pantalla completa, también reproducir. */
@Composable
private fun ViewerControls(
    muted: Boolean,
    fullscreen: Boolean,
    playback: State<PlaybackState>,
    onToggleMute: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onTogglePlayback: () -> Unit,
    modifier: Modifier,
) {
    Row(
        modifier.fillMaxWidth().padding(FotogramiaSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FloatingButton(if (muted) FotogramiaIcons.Mute else FotogramiaIcons.Volume, if (muted) "Activar audio" else "Silenciar", onToggleMute)
        Spacer(Modifier.weight(1f))
        if (fullscreen) {
            val playing = playback.value.isPlaying
            FloatingButton(if (playing) FotogramiaIcons.Pause else FotogramiaIcons.Play, if (playing) "Pausar" else "Reproducir", onTogglePlayback)
            Spacer(Modifier.weight(1f))
        }
        FloatingButton(
            if (fullscreen) FotogramiaIcons.FullscreenExit else FotogramiaIcons.Fullscreen,
            if (fullscreen) "Salir de pantalla completa" else "Pantalla completa",
            onToggleFullscreen,
        )
    }
}

@Composable
private fun FloatingButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape)) {
        Icon(icon, contentDescription = description, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

/** Cabecera de la pista principal: tipo de pista y estado de audio, alineada con la timeline. */
@Composable
private fun TrackHeader(muted: Boolean) {
    Box(Modifier.width(44.dp).height(TIMELINE_HEIGHT)) {
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = MAIN_TRACK_CENTER - 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(FotogramiaIcons.Video, contentDescription = "Pista de video", tint = FotogramiaColors.TextSecondary, modifier = Modifier.size(22.dp))
            if (muted) Icon(FotogramiaIcons.Mute, contentDescription = "Pista silenciada", tint = FotogramiaColors.Negative, modifier = Modifier.size(16.dp))
            else Text("Video", style = MaterialTheme.typography.labelSmall, color = FotogramiaColors.TextSecondary)
        }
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

/** Reproducir a la izquierda, tiempo en el centro y deshacer/rehacer a la derecha. */
@Composable
private fun Transport(state: EditorUiState, playbackState: State<PlaybackState>, actions: EditorActions) {
    val playback = playbackState.value
    Row(
        Modifier.fillMaxWidth().padding(horizontal = FotogramiaSpacing.sm, vertical = FotogramiaSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = actions.togglePlayback, enabled = playback.durationUs > 0) {
            Icon(
                if (playback.isPlaying) FotogramiaIcons.Pause else FotogramiaIcons.Play,
                contentDescription = if (playback.isPlaying) "Pausar" else "Reproducir",
                modifier = Modifier.size(28.dp),
            )
        }
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = FotogramiaColors.TextPrimary, fontWeight = FontWeight.SemiBold)) { append(TimeFormat.precise(playback.positionUs)) }
                withStyle(SpanStyle(color = FotogramiaColors.TextSecondary)) { append(" / ${TimeFormat.precise(playback.durationUs)}") }
            },
            style = MaterialTheme.typography.titleSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = actions.undo, enabled = state.canUndo) {
            Icon(FotogramiaIcons.Undo, contentDescription = state.undoLabel?.let { "Deshacer: $it" } ?: "Deshacer")
        }
        IconButton(onClick = actions.redo, enabled = state.canRedo) {
            Icon(FotogramiaIcons.Redo, contentDescription = state.redoLabel?.let { "Rehacer: $it" } ?: "Rehacer")
        }
    }
}

/** Barra contextual: herramientas generales sin selección y las del clip cuando hay uno elegido. */
@Composable
private fun Toolbar(state: EditorUiState, onAddMedia: () -> Unit, onOpenTransitions: () -> Unit, actions: EditorActions) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(FotogramiaColors.Surface)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = FotogramiaSpacing.sm, vertical = FotogramiaSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.selectedClip == null) {
            ToolButton(FotogramiaIcons.Media, "Añadir", enabled = !state.importing, onClick = onAddMedia)
            ToolButton(FotogramiaIcons.Split, "Dividir", enabled = state.hasClips, onClick = actions.split)
            val muted = state.mainTrack?.muted == true
            ToolButton(if (muted) FotogramiaIcons.Mute else FotogramiaIcons.Volume, if (muted) "Sin audio" else "Audio", enabled = state.hasClips, onClick = actions.toggleMute)
        } else {
            IconButton(onClick = { actions.select(null) }, modifier = Modifier.size(40.dp).background(FotogramiaColors.SurfaceRaised, CircleShape)) {
                Icon(FotogramiaIcons.Back, contentDescription = "Quitar selección", modifier = Modifier.size(20.dp))
            }
            ToolButton(FotogramiaIcons.Split, "Dividir", enabled = true, onClick = actions.split)
            ToolButton(FotogramiaIcons.Transition, "Transición", enabled = true, highlighted = state.selectedClip?.transitionIn != null, onClick = onOpenTransitions)
            ToolButton(FotogramiaIcons.Duplicate, "Duplicar", enabled = true, onClick = actions.duplicate)
            ToolButton(FotogramiaIcons.Join, "Unir", enabled = true, onClick = actions.join)
            ToolButton(FotogramiaIcons.Delete, "Borrar", enabled = true, onClick = actions.delete)
        }
    }
}

@Composable
private fun ToolButton(icon: ImageVector, label: String, enabled: Boolean, highlighted: Boolean = false, onClick: () -> Unit) {
    val color = when {
        !enabled -> FotogramiaColors.TextSecondary.copy(alpha = 0.4f)
        highlighted -> FotogramiaColors.Accent
        else -> FotogramiaColors.TextPrimary
    }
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
