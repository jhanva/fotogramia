package dev.fotogramia.feature.editor

import android.net.Uri
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode as GraphicsBlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import dev.fotogramia.core.designsystem.HapticEvent
import dev.fotogramia.core.designsystem.SafeZoneGuide
import dev.fotogramia.core.designsystem.SafeZoneOverlay
import dev.fotogramia.core.designsystem.SafeZoneToggle
import dev.fotogramia.core.designsystem.TimeFormat
import dev.fotogramia.core.designsystem.UxMemory
import dev.fotogramia.core.designsystem.rememberHaptics
import dev.fotogramia.core.designsystem.rememberUxMemory
import dev.fotogramia.core.media.MediaIntelligence
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.core.media.WaveformCache
import dev.fotogramia.engine.rendering.EffectStillRenderer
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Background
import dev.fotogramia.engine.model.BlendMode
import dev.fotogramia.engine.model.CanvasPreset
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipKey
import dev.fotogramia.engine.model.ClipMask
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.EffectInstance
import dev.fotogramia.engine.model.FrameRates
import dev.fotogramia.engine.model.SubtitleStyle
import dev.fotogramia.engine.model.SubtitleTracks
import dev.fotogramia.engine.model.MasterBus
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.PersonMatte
import dev.fotogramia.engine.model.SpeedRamp
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.TextTemplate
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.TrackMixer
import dev.fotogramia.engine.model.TransitionType
import dev.fotogramia.engine.playback.PlaybackState
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

@Composable
fun EditorRoute(
    thumbnails: ThumbnailCache,
    waveforms: WaveformCache,
    onBack: () -> Unit,
    onExport: (String) -> Unit,
    viewModel: EditorViewModel = hiltViewModel(),
    /** Rendimiento de la vista previa (PreviewPerformance.kt). Sin capacidad no se muestra ningún control ni indicador. */
    previewPerformance: PreviewPerformance? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val playback = viewModel.playback.collectAsStateWithLifecycle()
    val performance = rememberPreviewPerformanceUi(previewPerformance, state.project)
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.pause() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshMissingMedia() }

    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        viewModel.addMedia(uris)
    }
    val pickOverlay = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        viewModel.addOverlay(uris)
    }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.addAudio(uris)
    }
    // Los .cube no tienen tipo MIME estándar: se aceptan todos y se valida al leer.
    val pickLut = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importLut(uri)
    }
    val createSrt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri ->
        if (uri != null) viewModel.exportSubtitles(uri, vtt = false)
    }
    val createVtt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/vtt")) { uri ->
        if (uri != null) viewModel.exportSubtitles(uri, vtt = true)
    }
    var relinkTarget by remember { mutableStateOf<String?>(null) }
    val pickReplacement = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = relinkTarget
        relinkTarget = null
        if (uri != null && target != null) viewModel.relink(target, uri)
    }

    // Pista de primer uso: se muestra hasta que se elige un clip o se cierra, una sola vez.
    val ux = rememberUxMemory()
    var hintSeen by remember { mutableStateOf(ux.seen(UxMemory.HINT_EDITOR_CLIP)) }
    val markHint = {
        ux.markSeen(UxMemory.HINT_EDITOR_CLIP)
        hintSeen = true
    }
    LaunchedEffect(state.selectedClipId) { if (state.selectedClipId != null && !hintSeen) markHint() }
    EditorScreen(
        state = state,
        playback = playback,
        hint = if (!hintSeen && state.hasClips) CLIP_HINT else null,
        onHintDismiss = markHint,
        performance = performance,
        thumbnails = thumbnails,
        waveforms = waveforms,
        onBack = onBack,
        onExport = {
            viewModel.pause()
            state.project?.let { onExport(it.id) }
        },
        onAddMedia = {
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        },
        onAddOverlay = {
            pickOverlay.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        },
        // También videos: se añade solo su sonido.
        onAddAudio = { pickAudio.launch(arrayOf("audio/*", "video/*")) },
        onRelink = { mediaId ->
            val kind = state.project?.mediaById(mediaId)?.kind
            relinkTarget = mediaId
            pickReplacement.launch(
                arrayOf(
                    when (kind) {
                        MediaKind.IMAGE -> "image/*"
                        MediaKind.AUDIO -> "audio/*"
                        else -> "video/*"
                    },
                ),
            )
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
            moveInTime = viewModel::moveInTime,
            addText = { viewModel.addText() },
            setText = viewModel::setText,
            applyTextTemplate = viewModel::applyTextTemplate,
            saveAsTemplate = viewModel::saveAsTemplate,
            setTransform = viewModel::setTransform,
            setMatte = viewModel::setMatte,
            setSpeed = viewModel::setSpeed,
            setEffects = viewModel::setEffects,
            filters = FilterActions(
                pick = viewModel::setFilter,
                setIntensity = viewModel::setFilterIntensity,
                applyToAll = viewModel::applyFilterToAll,
                expand = viewModel::expandFilter,
                compare = viewModel::compareWithoutFilter,
            ),
            setBlendMode = viewModel::setBlendMode,
            importLut = { pickLut.launch(arrayOf("*/*")) },
            freeze = viewModel::freezeAtPlayhead,
            toggleReverse = viewModel::toggleReverse,
            detachAudio = viewModel::detachAudio,
            toggleClipSound = viewModel::toggleClipSound,
            resyncAnchor = viewModel::resyncAnchor,
            generateSubtitles = viewModel::generateSubtitles,
            restyleSubtitles = viewModel::restyleSubtitles,
            exportSubtitles = { vtt ->
                if (viewModel.subtitleText(vtt) == null) viewModel.exportSubtitles(Uri.EMPTY, vtt)
                else if (vtt) createVtt.launch("subtitulos.vtt") else createSrt.launch("subtitulos.srt")
            },
            reframe = viewModel::reframeVertical,
            upscale = viewModel::upscaleSelected,
            setPerson = viewModel::setPersonMatte,
            cancelBusy = viewModel::cancelBusy,
            splitScreen = viewModel::applySplitScreen,
            clipAudio = viewModel::setClipAudio,
            setTrackMixer = viewModel::setTrackMixer,
            setMaster = viewModel::setMaster,
            setBackground = viewModel::setBackground,
            setCanvas = viewModel::setCanvas,
            setCanvasSize = viewModel::setCanvasSize,
            setFrameRate = viewModel::setFrameRate,
            toggleTrackMuted = viewModel::toggleTrackMuted,
            toggleTrackHidden = viewModel::toggleTrackHidden,
            tracks = TrackActions(
                toggleLocked = viewModel::toggleTrackLocked,
                move = viewModel::moveTrack,
                rename = viewModel::renameTrack,
                delete = viewModel::deleteTrack,
                add = { viewModel.addTrack(it) },
                locked = viewModel::notifyTrackLocked,
            ),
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
    val trim: (String, Long, Long, Long?) -> Unit,
    val move: (String, Int) -> Unit,
    val moveInTime: (String, Long, String?) -> Unit,
    val addText: () -> Boolean,
    val setText: (TextSpec) -> Unit,
    val applyTextTemplate: (TextTemplate) -> Unit,
    val saveAsTemplate: (String) -> Unit,
    val setTransform: (ClipTransform) -> Unit,
    val setMatte: (ClipMask?, ClipKey?) -> Unit,
    val setSpeed: (Double, SpeedRamp?, Boolean) -> Unit,
    val setEffects: (List<EffectInstance>) -> Unit,
    val filters: FilterActions,
    val setBlendMode: (BlendMode) -> Unit,
    val importLut: () -> Unit,
    val freeze: () -> Unit,
    val toggleReverse: () -> Unit,
    val detachAudio: () -> Unit,
    val toggleClipSound: () -> Unit,
    val resyncAnchor: () -> Unit,
    val generateSubtitles: (String, SubtitleStyle) -> Unit,
    val restyleSubtitles: (SubtitleStyle) -> Unit,
    val exportSubtitles: (Boolean) -> Unit,
    val reframe: () -> Unit,
    val upscale: () -> Unit,
    val setPerson: (PersonMatte?) -> Unit,
    val cancelBusy: () -> Unit,
    val splitScreen: () -> Unit,
    val clipAudio: (AnimatedValue, Long, Long) -> Unit,
    val setTrackMixer: (String, TrackMixer) -> Unit,
    val setMaster: (MasterBus) -> Unit,
    val setBackground: (Background) -> Unit,
    val setCanvas: (CanvasPreset) -> Unit,
    val setCanvasSize: (Int, Int) -> Unit,
    val setFrameRate: (Int?) -> Unit,
    val toggleTrackMuted: (String) -> Unit,
    val toggleTrackHidden: (String) -> Unit,
    val tracks: TrackActions,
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
    waveforms: WaveformCache,
    onBack: () -> Unit,
    onExport: () -> Unit,
    onAddMedia: () -> Unit,
    onAddOverlay: () -> Unit,
    onAddAudio: () -> Unit,
    onRelink: (String) -> Unit,
    actions: EditorActions,
    hint: String? = null,
    onHintDismiss: () -> Unit = {},
    performance: PreviewPerformanceUi? = null,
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
    var panel by rememberSaveable { mutableStateOf(EditorPanel.NONE) }
    // Guía de zonas seguras: ayuda solo de edición sobre la vista previa; no se guarda en el proyecto ni sale en el export.
    var safeZoneIndex by rememberSaveable { mutableStateOf(-1) }
    val safeZone = SafeZoneGuide.entries.getOrNull(safeZoneIndex)
    val selectedId = state.selectedClipId
    // Los paneles de clip se cierran al quitar o cambiar la selección; el de lienzo no depende de ella.
    LaunchedEffect(selectedId) {
        if (panel != EditorPanel.CANVAS && panel != EditorPanel.MIXER && panel != EditorPanel.PERFORMANCE) panel = EditorPanel.NONE
    }
    // El panel de rendimiento existe mientras la capacidad declare algo que ajustar; sin ella se cierra.
    val hasPerformancePanel = performance?.hasPanel == true
    LaunchedEffect(hasPerformancePanel) { if (!hasPerformancePanel && panel == EditorPanel.PERFORMANCE) panel = EditorPanel.NONE }
    BackHandler(enabled = fullscreen) { fullscreen = false }
    BackHandler(enabled = panel != EditorPanel.NONE && !fullscreen) { panel = EditorPanel.NONE }
    var timelineSize by rememberSaveable { mutableStateOf(TimelineSize.COMPACT) }
    val timelineScroll = rememberScrollState()
    // Alto que se reparten vista previa y línea de tiempo: el de la columna del editor.
    var sharedHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current

    Box(Modifier.fillMaxSize().background(FotogramiaColors.Background)) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .onSizeChanged { sharedHeight = with(density) { it.height.toDp() } },
        ) {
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
                            safeZone?.let { SafeZoneOverlay(it, Modifier.fillMaxSize()) }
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
                        val selectedForTransform = state.selectedClip
                        if (panel == EditorPanel.TRANSFORM && selectedForTransform != null) {
                            ViewerTransformOverlay(
                                canvas = project.canvas,
                                clip = selectedForTransform,
                                media = project.mediaById(selectedForTransform.mediaId),
                                clipTimeUs = clipTimeOf(selectedForTransform, playback.value.positionUs),
                                onCommit = actions.setTransform,
                                modifier = Modifier.aspectRatio(project.canvas.width.toFloat() / project.canvas.height),
                            )
                        }
                        PreviewError(playback, Modifier.align(Alignment.TopCenter))
                        if (state.importing) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter), color = FotogramiaColors.Accent)
                        state.busy?.let { BusyBanner(it, Modifier.align(Alignment.TopCenter), actions.cancelBusy) }
                        if (state.hasClips) {
                            SafeZoneToggle(
                                guide = safeZone,
                                onChange = { safeZoneIndex = it?.ordinal ?: -1 },
                                modifier = Modifier.align(Alignment.TopEnd).padding(FotogramiaSpacing.sm),
                            )
                            if (!fullscreen && performance != null) {
                                if (performance.hasPanel) {
                                    Box(Modifier.align(Alignment.TopStart).padding(FotogramiaSpacing.sm)) {
                                        FloatingButton(FotogramiaIcons.Speed, "Rendimiento de la vista previa") {
                                            panel = if (panel == EditorPanel.PERFORMANCE) EditorPanel.NONE else EditorPanel.PERFORMANCE
                                        }
                                    }
                                }
                                (performance.state.prerender as? PrerenderState.Running)?.let { running ->
                                    PrerenderPill(
                                        running,
                                        onCancel = performance.actions.cancelPrerender,
                                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp),
                                    )
                                }
                            }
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
                            val rows = state.timelineTracks
                            val layout = TimelineRows(rows.map { it.id == track.id }, density.density)
                            val content = layout.contentHeightDp.dp
                            val compactCap = timelineHeight(EditorLayout.COMPACT_LANES)
                            // Con un panel abierto la línea de tiempo cede su alto (solo la pista principal y el
                            // resto se desplaza) para que el panel no baje la vista previa.
                            val panelOpen = panel != EditorPanel.NONE
                            val expandable = !panelOpen && EditorLayout.canExpand(content.value, compactCap.value)
                            val panelCap = if (panelOpen) timelineHeight(0).value else null
                            val region = EditorLayout.regionHeight(content.value, compactCap.value, sharedHeight.value, timelineSize, panelCap).dp
                            val scrolls = region < content
                            // Fila del clip elegido (o la principal): queda a la vista aunque la zona se encoja o se desplace.
                            val mainRow = rows.indexOfFirst { it.id == track.id }
                            val selectedRow = rows.indexOfFirst { row -> row.clips.any { it.id == state.selectedClipId } }
                            val focusRow = if (selectedRow >= 0) selectedRow else mainRow
                            val curveMode = panel == EditorPanel.CURVE
                            LaunchedEffect(panelOpen, focusRow, curveMode) {
                                if (panelOpen) {
                                    // En el modo Curva la banda ocupa la zona desde la regla: se muestra arriba.
                                    val target = if (curveMode) 0 else (layout.center(focusRow) - with(density) { region.toPx() } / 2).roundToInt()
                                    // El tope crece mientras la zona se encoge: se sigue hasta llegar a la fila.
                                    snapshotFlow { timelineScroll.maxValue }.collect { max -> timelineScroll.scrollTo(target.coerceIn(0, max.coerceAtLeast(0))) }
                                }
                            }
                            // Sin panel: la principal se muestra al abrir la zona, la fila elegida al seleccionar y la
                            // fila nueva al crearse una pista, manual o automática al añadir un clip.
                            val stickyPx = with(density) { TIMELINE_STICKY_HEIGHT.toPx() }
                            val regionPx = with(density) { region.toPx() }
                            suspend fun reveal(row: Int) {
                                if (panelOpen || !scrolls) return
                                val target = TimelineRows.scrollToReveal(layout, row, timelineScroll.value, regionPx, stickyPx) ?: return
                                // El tope crece cuando la zona acaba de ampliarse: se espera a que alcance el destino.
                                withTimeoutOrNull(300) { snapshotFlow { timelineScroll.maxValue }.first { it >= target } }
                                timelineScroll.animateScrollTo(target.coerceIn(0, timelineScroll.maxValue))
                            }
                            LaunchedEffect(scrolls) { reveal(mainRow) }
                            LaunchedEffect(selectedRow) { if (selectedRow >= 0) reveal(selectedRow) }
                            val rowIds = rows.map { it.id }
                            var knownIds by remember { mutableStateOf<List<String>?>(null) }
                            LaunchedEffect(rowIds) {
                                val before = knownIds
                                knownIds = rowIds
                                val added = before?.let { known -> rowIds.indexOfFirst { it !in known } } ?: -1
                                if (added >= 0) reveal(added)
                            }
                            val animatedRegion by animateDpAsState(region, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "timeline")
                            if (expandable) {
                                SplitHandle(timelineSize, onSize = { timelineSize = it })
                            }
                            // Estado real de cada tramo, solo con lo que informa el motor; sin datos no se compone nada.
                            val performanceState = performance?.state
                            val statusMap = remember(performanceState?.segments, performanceState?.capabilities?.timelineStatus, project.durationUs) {
                                performance?.statusMap(project.durationUs)
                            }
                            statusMap?.let { PreviewStatusLegend(it) }
                            Row(
                                Modifier.fillMaxWidth()
                                    .then(if (scrolls || animatedRegion < content) Modifier.height(animatedRegion).verticalScroll(timelineScroll) else Modifier),
                            ) {
                                TrackHeaders(project, rows, actions)
                                Timeline(
                                    project = project,
                                    rows = rows,
                                    positionUs = { playback.value.positionUs },
                                    selectedClipId = state.selectedClipId,
                                    missingMediaIds = state.missingMediaIds,
                                    thumbnails = thumbnails,
                                    waveforms = waveforms,
                                    onScrubStart = actions.pause,
                                    onScrub = { us, finished -> actions.seek(us, !finished) },
                                    onSelect = actions.select,
                                    onTrim = actions.trim,
                                    onMove = actions.move,
                                    onMoveInTime = actions.moveInTime,
                                    onAddMedia = onAddMedia,
                                    onTransitionTap = { panel = EditorPanel.TRANSITION },
                                    verticalScroll = scrolls,
                                    modifier = Modifier.weight(1f),
                                    curveClipId = state.selectedClipId.takeIf { curveMode },
                                    onClipAudio = actions.clipAudio,
                                    visibleHeight = animatedRegion.takeIf { scrolls || it < content },
                                    scrollOffset = { timelineScroll.value },
                                    onLocked = actions.tracks.locked,
                                    previewStatus = statusMap,
                                )
                            }
                        } else {
                            Spacer(Modifier.height(TIMELINE_HEIGHT))
                        }
                        if (hint != null && panel == EditorPanel.NONE && state.selectedClip == null) HintCard(hint, onHintDismiss)
                        EditorBottom(
                            state = state,
                            thumbnails = thumbnails,
                            panel = panel,
                            onPanel = { panel = it },
                            onAddMedia = onAddMedia,
                            onAddOverlay = onAddOverlay,
                            onAddAudio = onAddAudio,
                            playback = playback,
                            actions = actions,
                            performance = performance,
                        )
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
        Text(
            state.project?.name.orEmpty(),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        // Una sola lectura del lienzo junto a Exportar, como una ficha técnica (ADR-0023).
        state.project?.canvas?.let { canvas ->
            val fps = canvas.frameRateNum.toDouble() / canvas.frameRateDen
            Text(
                EditorLayout.canvasReading(canvas.width, canvas.height, canvas.frameRateNum, canvas.frameRateDen),
                style = MaterialTheme.typography.labelLarge,
                color = FotogramiaColors.TextSecondary,
                modifier = Modifier
                    .padding(horizontal = FotogramiaSpacing.sm)
                    .semantics {
                        contentDescription = "Lienzo de ${canvas.width} por ${canvas.height}, " +
                            (if (fps % 1.0 == 0.0) "${fps.toInt()}" else String.format(Locale.ROOT, "%.2f", fps)) + " cuadros por segundo"
                    },
            )
        }
        Button(
            onClick = onExport,
            enabled = state.hasClips && state.missingMediaIds.isEmpty(),
            colors = ButtonDefaults.buttonColors(containerColor = FotogramiaColors.Accent, contentColor = FotogramiaColors.OnAccent),
            contentPadding = PaddingValues(horizontal = FotogramiaSpacing.lg),
            modifier = Modifier.padding(end = FotogramiaSpacing.sm).height(40.dp),
        ) {
            Icon(FotogramiaIcons.Export, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(FotogramiaSpacing.xs))
            Text("Exportar", style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * Divisor entre vista previa y línea de tiempo (Fase 6 D): arrastrar hacia arriba amplía la línea
 * de tiempo, hacia abajo devuelve el espacio a la vista previa; al soltar encaja en una de las
 * dos posiciones. Un toque alterna. Solo aparece cuando las pistas no caben en compacto.
 */
@Composable
private fun SplitHandle(size: TimelineSize, onSize: (TimelineSize) -> Unit) {
    val haptics = rememberHaptics()
    val density = LocalDensity.current
    var drag by remember { mutableStateOf(0f) }
    val change = { next: TimelineSize ->
        if (next != size) {
            haptics.perform(HapticEvent.Snap)
            onSize(next)
        }
    }
    val expanded = size == TimelineSize.EXPANDED
    Box(
        Modifier
            .fillMaxWidth()
            .height(24.dp)
            .draggable(
                state = rememberDraggableState { delta -> drag += with(density) { delta.toDp().value } },
                orientation = Orientation.Vertical,
                onDragStarted = { drag = 0f },
                onDragStopped = { change(EditorLayout.settle(size, drag)) },
            )
            .clickable(
                interactionSource = null,
                indication = null,
                role = Role.Button,
                onClickLabel = if (expanded) "Ampliar vista previa" else "Ampliar línea de tiempo",
            ) { change(if (expanded) TimelineSize.COMPACT else TimelineSize.EXPANDED) }
            .semantics { contentDescription = "Divisor entre vista previa y línea de tiempo" },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(width = 36.dp, height = 4.dp).background(FotogramiaColors.Outline, CircleShape))
    }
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
    // Translúcido sobre el video, con un borde fino para que se distinga en cualquier fondo.
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Box(
            Modifier
                .size(40.dp)
                .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = description, tint = Color.White, modifier = Modifier.size(20.dp))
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

/**
 * Fila de lecturas (ADR-0023): el tiempo actual grande y el total más tenue a la izquierda, el
 * botón de reproducir centrado (círculo en pausa, cuadrado redondeado al reproducir) y deshacer y
 * rehacer agrupados a la derecha.
 */
@Composable
private fun Transport(state: EditorUiState, playbackState: State<PlaybackState>, actions: EditorActions) {
    val playback = playbackState.value
    Box(
        Modifier.fillMaxWidth().height(64.dp).padding(horizontal = FotogramiaSpacing.lg),
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.align(Alignment.CenterStart)) {
            Text(TimeFormat.precise(playback.positionUs), style = MaterialTheme.typography.titleLarge, color = FotogramiaColors.TextPrimary)
            Text(TimeFormat.precise(playback.durationUs), style = MaterialTheme.typography.labelMedium, color = FotogramiaColors.TextSecondary)
        }
        val corner by animateDpAsState(
            if (playback.isPlaying) 16.dp else 28.dp,
            MaterialTheme.motionScheme.fastSpatialSpec(),
            label = "play",
        )
        IconButton(
            onClick = actions.togglePlayback,
            enabled = playback.durationUs > 0,
            modifier = Modifier.size(56.dp).background(FotogramiaColors.SurfaceHigh, RoundedCornerShape(corner)),
        ) {
            Icon(
                if (playback.isPlaying) FotogramiaIcons.Pause else FotogramiaIcons.Play,
                contentDescription = if (playback.isPlaying) "Pausar" else "Reproducir",
                modifier = Modifier.size(28.dp),
            )
        }
        Row(
            Modifier.align(Alignment.CenterEnd).background(FotogramiaColors.Surface, CircleShape),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = actions.undo, enabled = state.canUndo) {
                Icon(FotogramiaIcons.Undo, contentDescription = state.undoLabel?.let { "Deshacer: $it" } ?: "Deshacer")
            }
            IconButton(onClick = actions.redo, enabled = state.canRedo) {
                Icon(FotogramiaIcons.Redo, contentDescription = state.redoLabel?.let { "Rehacer: $it" } ?: "Rehacer")
            }
        }
    }
}

/** Panel inferior abierto; reemplaza a la barra de herramientas mientras se edita. */
enum class EditorPanel { NONE, TRANSITION, TRANSFORM, AUDIO, CURVE, TEXT, CANVAS, MASK, KEY, SPEED, EFFECTS, MIXER, AI, PERSON, PERFORMANCE }

/** Barra contextual o el panel abierto. */
@Composable
private fun EditorBottom(
    state: EditorUiState,
    thumbnails: ThumbnailCache,
    panel: EditorPanel,
    onPanel: (EditorPanel) -> Unit,
    onAddMedia: () -> Unit,
    onAddOverlay: () -> Unit,
    onAddAudio: () -> Unit,
    playback: State<PlaybackState>,
    actions: EditorActions,
    performance: PreviewPerformanceUi? = null,
) {
    val project = state.project ?: return
    val selected = state.selectedClip
    val close = { onPanel(EditorPanel.NONE) }
    // Miniaturas de los filtros (ADR-0025): un contexto GL propio mientras el editor está abierto.
    val appContext = LocalContext.current.applicationContext
    val stillRenderer = remember(appContext) { EffectStillRenderer(appContext) }
    DisposableEffect(stillRenderer) { onDispose { stillRenderer.close() } }
    val motion = MaterialTheme.motionScheme
    // Cambiar de barra o abrir un panel sube el contenido nuevo con un muelle; la clave incluye si
    // hay selección para animar también el paso de la barra general a la del clip.
    AnimatedContent(
        targetState = panel to (selected == null),
        transitionSpec = {
            (slideInVertically(motion.defaultSpatialSpec()) { it / 3 } + fadeIn(motion.defaultEffectsSpec()))
                .togetherWith(fadeOut(motion.fastEffectsSpec()))
                .using(SizeTransform(clip = false) { _, _ -> motion.defaultSpatialSpec() })
        },
        label = "barra inferior",
    ) { (panel, _) ->
    when {
        panel == EditorPanel.CANVAS -> CanvasPanel(
            canvas = project.canvas,
            background = project.background,
            onPreset = actions.setCanvas,
            onCustomSize = actions.setCanvasSize,
            onFrameRate = actions.setFrameRate,
            frameRateNote = EditorLayout.frameRateNote(
                canvasFps = project.canvas.frameRateNum.toDouble() / project.canvas.frameRateDen,
                mediaFps = FrameRates.referenceVideo(project)?.frameRate,
                unmeasured = FrameRates.hasUnmeasuredVideo(project),
            ),
            onBackground = actions.setBackground,
            projectName = project.name,
            onSaveTemplate = actions.saveAsTemplate,
            onClose = close,
        )
        panel == EditorPanel.TRANSITION && selected != null -> TransitionPanel(
            current = selected.transitionIn,
            maxDurationUs = state.transitionMaxUs,
            onCancel = close,
            onConfirm = { type, duration ->
                close()
                actions.transition(type, duration)
            },
            onApplyToAll = { type, duration ->
                close()
                actions.transitionToAll(type, duration)
            },
        )
        panel == EditorPanel.TRANSFORM && selected != null -> TransformPanel(
            transform = selected.transform,
            media = project.mediaById(selected.mediaId),
            canvas = project.canvas,
            canSplitScreen = state.selectedTrack?.kind == TrackKind.VIDEO && project.tracks.count { it.kind == TrackKind.VIDEO } > 1,
            clipTimeUs = clipTimeOf(selected, playback.value.positionUs),
            clipDurationUs = selected.timelineDurationUs,
            onCommit = actions.setTransform,
            onSeekClip = { actions.seek(selected.timelineStartUs + it, false) },
            onSplitScreen = actions.splitScreen,
            onClose = close,
        )
        panel == EditorPanel.AUDIO && selected != null -> ClipAudioPanel(
            clip = selected,
            clipTimeUs = clipTimeOf(selected, playback.value.positionUs),
            onCommit = actions.clipAudio,
            onSeekClip = { actions.seek(selected.timelineStartUs + it, false) },
            onClose = close,
        )
        panel == EditorPanel.CURVE && selected != null -> VolumeCurvePanel(
            clip = selected,
            clipTimeUs = clipTimeOf(selected, playback.value.positionUs),
            onCommit = actions.clipAudio,
            onSeekClip = { actions.seek(selected.timelineStartUs + it, false) },
            onClose = close,
        )
        panel == EditorPanel.MIXER -> MixerPanel(project, actions.setTrackMixer, actions.setMaster, close)
        panel == EditorPanel.PERFORMANCE && performance != null && performance.hasPanel -> PreviewPerformancePanel(
            state = performance.state,
            actions = performance.actions,
            selectedRange = selected?.takeIf { it.timelineEndUs > it.timelineStartUs }
                ?.let { PrerenderScope.Range(it.timelineStartUs, it.timelineEndUs) },
            onClose = close,
        )
        panel == EditorPanel.MASK && selected != null -> MaskPanel(selected, actions.setMatte, close)
        panel == EditorPanel.KEY && selected != null -> KeyPanel(selected, actions.setMatte, close)
        panel == EditorPanel.PERSON && selected != null -> PersonPanel(selected, actions.setPerson, close)
        panel == EditorPanel.AI -> AiPanel(
            canExportSubtitles = project.tracks.any { it.kind == TrackKind.TEXT && it.clips.isNotEmpty() },
            canRestyleSubtitles = SubtitleTracks.find(project, state.selectedTrack?.id, onlyTranscribed = true) != null,
            onSubtitles = { language, style ->
                close()
                actions.generateSubtitles(language, style)
            },
            onRestyleSubtitles = { style ->
                close()
                actions.restyleSubtitles(style)
            },
            onExportSubtitles = actions.exportSubtitles,
            onReframe = {
                close()
                actions.reframe()
            },
            onClose = close,
        )
        panel == EditorPanel.SPEED && selected != null -> SpeedPanel(selected, actions.setSpeed, close)
        panel == EditorPanel.EFFECTS && selected != null -> EffectsPanel(
            clip = selected,
            blendable = state.selectedTrack?.let { it.kind == TrackKind.VIDEO && it.id != project.mainTrack?.id } == true &&
                project.mediaById(selected.mediaId)?.kind == MediaKind.IMAGE,
            clipTimeUs = clipTimeOf(selected, playback.value.positionUs),
            onEffects = actions.setEffects,
            onBlend = actions.setBlendMode,
            onImportLut = actions.importLut,
            onSeekClip = { actions.seek(selected.timelineStartUs + it, false) },
            onClose = close,
            filters = actions.filters,
            previews = FilterPreviewSource(project.mediaById(selected.mediaId), thumbnails, stillRenderer),
        )
        panel == EditorPanel.TEXT && selected?.text != null -> TextPanel(selected.text!!, actions.setText, actions.applyTextTemplate, close)
        else -> Toolbar(state, onPanel, onAddMedia, onAddOverlay, onAddAudio, actions)
    }
    }
}

/**
 * Barra contextual: herramientas generales sin selección y las del clip cuando hay uno elegido.
 *
 * El orden está congelado (ADR-0023): una herramienta nunca cambia de sitio entre versiones.
 * - General: Añadir, Texto, Audio, Dividir, Capa (las cinco caben en 360 dp), y después Lienzo,
 *   Mezclador, IA y Sonido.
 * - Clip: primero una etiqueta con el tipo seleccionado, que quita la selección; luego las
 *   herramientas de edición de ese tipo, la más usada primero, y tras un divisor las de gestión
 *   (Duplicar, Unir, Borrar). En el texto, Dividir y Exportar también son de gestión.
 * - Las herramientas nuevas se agregan al final del grupo de edición, sin mover las anteriores:
 *   Separar audio, Quitar audio y Resincronizar (ADR-0024).
 */
@Composable
private fun Toolbar(
    state: EditorUiState,
    onPanel: (EditorPanel) -> Unit,
    onAddMedia: () -> Unit,
    onAddOverlay: () -> Unit,
    onAddAudio: () -> Unit,
    actions: EditorActions,
) {
    val project = state.project ?: return
    val scroll = rememberScrollState()
    Row(
        Modifier
            .fillMaxWidth()
            .background(FotogramiaColors.Surface)
            .fadingEdge(scroll)
            .horizontalScroll(scroll)
            .padding(horizontal = FotogramiaSpacing.sm, vertical = FotogramiaSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val selected = state.selectedClip
        val track = state.selectedTrack
        if (selected == null || track == null) {
            ToolButton(FotogramiaIcons.Media, "Añadir", enabled = !state.importing, onClick = onAddMedia)
            ToolButton(FotogramiaIcons.Text, "Texto", enabled = state.hasClips) { if (actions.addText()) onPanel(EditorPanel.TEXT) }
            ToolButton(FotogramiaIcons.Music, "Audio", enabled = state.hasClips && !state.importing, onClick = onAddAudio)
            ToolButton(FotogramiaIcons.Split, "Dividir", enabled = state.hasClips, onClick = actions.split)
            ToolButton(FotogramiaIcons.Layers, "Capa", enabled = state.hasClips && !state.importing, onClick = onAddOverlay)
            ToolButton(FotogramiaIcons.AspectRatio, "Lienzo", enabled = true) { onPanel(EditorPanel.CANVAS) }
            ToolButton(FotogramiaIcons.Mixer, "Mezclador", enabled = project.soundTracks.isNotEmpty()) { onPanel(EditorPanel.MIXER) }
            ToolButton(FotogramiaIcons.Sparkle, "IA", enabled = state.hasClips && state.busy == null) { onPanel(EditorPanel.AI) }
            val muted = state.mainTrack?.muted == true
            ToolButton(if (muted) FotogramiaIcons.Mute else FotogramiaIcons.Volume, if (muted) "Sin sonido" else "Sonido", enabled = state.hasClips, onClick = actions.toggleMute)
        } else {
            val media = project.mediaById(selected.mediaId)
            val kind = when {
                selected.text != null -> "Texto"
                track.kind == TrackKind.AUDIO -> "Audio"
                state.selectionIsMain -> "Video"
                else -> "Capa"
            }
            SelectionLabel(kind) { actions.select(null) }
            val hasSound = media != null && (media.hasAudio || media.kind == MediaKind.AUDIO)
            val timed = media != null && media.kind != MediaKind.IMAGE && selected.text == null
            if (selected.text != null) {
                ToolButton(FotogramiaIcons.Text, "Editar", enabled = true) { onPanel(EditorPanel.TEXT) }
                ToolButton(FotogramiaIcons.Transform, "Transformar", enabled = true) { onPanel(EditorPanel.TRANSFORM) }
                ToolDivider()
                ToolButton(FotogramiaIcons.Split, "Dividir", enabled = true, onClick = actions.split)
                ToolButton(FotogramiaIcons.Subtitles, "Exportar", enabled = true) { onPanel(EditorPanel.AI) }
            } else {
                ToolButton(FotogramiaIcons.Split, "Dividir", enabled = true, onClick = actions.split)
                if (timed) {
                    ToolButton(FotogramiaIcons.Speed, "Velocidad", enabled = true, highlighted = !selected.isNormalSpeed) { onPanel(EditorPanel.SPEED) }
                }
                if (hasSound) {
                    ToolButton(FotogramiaIcons.Volume, "Volumen", enabled = true) { onPanel(EditorPanel.AUDIO) }
                    ToolButton(FotogramiaIcons.VolumeCurve, "Curva", enabled = true, highlighted = selected.volume.isAnimated) { onPanel(EditorPanel.CURVE) }
                }
                if (state.selectionIsMain) {
                    ToolButton(FotogramiaIcons.Transition, "Transición", enabled = true, highlighted = selected.transitionIn != null) { onPanel(EditorPanel.TRANSITION) }
                }
                if (track.kind == TrackKind.VIDEO) {
                    ToolButton(FotogramiaIcons.Transform, "Transformar", enabled = true) { onPanel(EditorPanel.TRANSFORM) }
                    val styled = selected.effects.isNotEmpty() || selected.blendMode != BlendMode.NORMAL
                    ToolButton(FotogramiaIcons.Effects, "Efectos", enabled = true, highlighted = styled) { onPanel(EditorPanel.EFFECTS) }
                    ToolButton(FotogramiaIcons.Mask, "Máscara", enabled = true, highlighted = selected.mask != null) { onPanel(EditorPanel.MASK) }
                    ToolButton(FotogramiaIcons.Chroma, "Croma", enabled = true, highlighted = selected.key != null) { onPanel(EditorPanel.KEY) }
                    if (media?.kind == MediaKind.VIDEO) {
                        ToolButton(FotogramiaIcons.Person, "Fondo IA", enabled = true, highlighted = selected.person != null) { onPanel(EditorPanel.PERSON) }
                    }
                    if (media?.kind == MediaKind.IMAGE && maxOf(media.width, media.height) in 1..MediaIntelligence.MAX_UPSCALE_INPUT) {
                        ToolButton(FotogramiaIcons.Sparkle, "Mejorar", enabled = state.busy == null, onClick = actions.upscale)
                    }
                }
                if (hasSound && !selected.reversed) {
                    ToolButton(FotogramiaIcons.Subtitles, "Subtítulos", enabled = state.busy == null) { onPanel(EditorPanel.AI) }
                }
                if (media?.kind == MediaKind.VIDEO && track.kind == TrackKind.VIDEO) {
                    ToolButton(FotogramiaIcons.Freeze, "Congelar", enabled = state.busy == null, onClick = actions.freeze)
                    ToolButton(FotogramiaIcons.Reverse, "Reversa", enabled = state.busy == null, highlighted = selected.reversed, onClick = actions.toggleReverse)
                    if (media.hasAudio) {
                        val audible = !selected.volume.isZero
                        ToolButton(FotogramiaIcons.DetachAudio, "Separar audio", enabled = audible, onClick = actions.detachAudio)
                        ToolButton(FotogramiaIcons.Mute, if (audible) "Quitar audio" else "Sin audio", enabled = true, highlighted = !audible, onClick = actions.toggleClipSound)
                    }
                }
                if ((selected.anchor?.offsetUs ?: 0L) != 0L) {
                    ToolButton(FotogramiaIcons.Link, "Resincronizar", enabled = true, onClick = actions.resyncAnchor)
                }
                ToolDivider()
            }
            ToolButton(FotogramiaIcons.Duplicate, "Duplicar", enabled = true, onClick = actions.duplicate)
            ToolButton(FotogramiaIcons.Join, "Unir", enabled = true, onClick = actions.join)
            ToolButton(FotogramiaIcons.Delete, "Borrar", enabled = true, onClick = actions.delete)
        }
    }
}

/** Etiqueta del tipo seleccionado ("Video", "Texto"...) con una X: tocarla quita la selección. */
@Composable
private fun SelectionLabel(kind: String, onClear: () -> Unit) {
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(FotogramiaColors.SurfaceRaised)
            .clickable(onClickLabel = "Quitar selección", role = Role.Button, onClick = onClear)
            .semantics(mergeDescendants = true) { contentDescription = "$kind seleccionado. Quitar selección" }
            .padding(start = FotogramiaSpacing.md, end = FotogramiaSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(kind, style = MaterialTheme.typography.labelLarge, color = FotogramiaColors.Accent)
        Spacer(Modifier.width(FotogramiaSpacing.xs))
        Icon(FotogramiaIcons.Close, contentDescription = null, tint = FotogramiaColors.TextSecondary, modifier = Modifier.size(18.dp))
    }
}

/** Separa las herramientas de edición de las de gestión. */
@Composable
private fun ToolDivider() {
    Box(Modifier.padding(horizontal = FotogramiaSpacing.xs).width(1.dp).height(32.dp).background(FotogramiaColors.Outline))
}

/** Desvanece el borde derecho de una fila desplazable mientras queda contenido por ver. */
private fun Modifier.fadingEdge(scroll: ScrollState): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        if (scroll.canScrollForward) {
            val fade = 32.dp.toPx()
            drawRect(
                Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - fade, endX = size.width),
                topLeft = Offset(size.width - fade, 0f),
                size = Size(fade, size.height),
                blendMode = GraphicsBlendMode.DstIn,
            )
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

/** Aviso sobre el visor durante una tarea larga, con barra de progreso si se conoce. */
@Composable
private fun BusyBanner(task: BusyTask, modifier: Modifier, onCancel: () -> Unit) {
    Column(
        modifier
            .padding(FotogramiaSpacing.sm)
            .background(FotogramiaColors.Surface.copy(alpha = 0.92f), RoundedCornerShape(12.dp))
            .padding(horizontal = FotogramiaSpacing.md, vertical = FotogramiaSpacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val label = task.progress?.let { "${task.label} $it %" } ?: task.label
        Text(label, style = MaterialTheme.typography.labelLarge)
        val progress = task.progress
        if (progress != null) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.padding(top = FotogramiaSpacing.xs).width(160.dp),
                color = FotogramiaColors.Accent,
            )
        } else {
            LinearProgressIndicator(Modifier.padding(top = FotogramiaSpacing.xs).width(160.dp), color = FotogramiaColors.Accent)
        }
        if (task.cancellable) {
            TextButton(onClick = onCancel) { Text("Cancelar", color = FotogramiaColors.Accent) }
        }
    }
}

/** Cabezal en tiempo relativo de [clip], limitado a su duración (los keyframes usan esta base). */
internal fun clipTimeOf(clip: Clip, positionUs: Long): Long = (positionUs - clip.timelineStartUs).coerceIn(0, clip.timelineDurationUs)

internal const val CLIP_HINT = "Toca un clip para editarlo. Mantenlo pulsado para moverlo."

/** Pista de primer uso sobre la barra: un solo mensaje, con X para cerrarla. */
@Composable
private fun HintCard(text: String, onDismiss: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(FotogramiaColors.Surface)
            .padding(horizontal = FotogramiaSpacing.sm, vertical = FotogramiaSpacing.xs)
            .clip(RoundedCornerShape(12.dp))
            .background(FotogramiaColors.SurfaceRaised)
            .padding(start = FotogramiaSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(FotogramiaIcons.Info, contentDescription = null, tint = FotogramiaColors.Accent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(FotogramiaSpacing.sm))
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss) {
            Icon(FotogramiaIcons.Close, contentDescription = "Cerrar pista", tint = FotogramiaColors.TextSecondary, modifier = Modifier.size(18.dp))
        }
    }
}
