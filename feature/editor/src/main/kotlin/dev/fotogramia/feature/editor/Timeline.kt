package dev.fotogramia.feature.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.HapticEvent
import dev.fotogramia.core.designsystem.InterFamily
import dev.fotogramia.core.designsystem.TABULAR_FIGURES
import dev.fotogramia.core.designsystem.TimeFormat
import dev.fotogramia.core.designsystem.rememberHaptics
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.core.media.WaveformCache
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.GainEnvelope
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.TrackOrder
import dev.fotogramia.engine.model.edit.EditCommand
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

private data class TrimDraft(
    val clipId: String,
    val sourceStartUs: Long,
    val sourceDurationUs: Long,
    val timelineStartUs: Long? = null,
    // Borde que se arrastra, para la lectura flotante.
    val edge: TrimEdge? = null,
)
private data class MoveDraft(val clipId: String, val x: Float)

/** Arrastre de un clip libre: nuevo inicio y carril de destino. */
private data class FreeMoveDraft(val clipId: String, val startUs: Long, val laneIndex: Int)

private enum class Pending { TAP, SCRUB, ZOOM, MOVE, VERTICAL }

/** Curva de volumen mientras se arrastra un punto o un fundido (ADR-0026); se confirma al soltar. */
private data class CurveDraft(
    val volume: AnimatedValue,
    val fadeInUs: Long,
    val fadeOutUs: Long,
    val activeUs: Long?,
    val readout: String,
    val readoutX: Float,
)

private val RULER_HEIGHT = 22.dp
private val MIN_FRAME_TICK_GAP = 6.dp
private val TRACK_HEIGHT = TimelineRows.MAIN_HEIGHT_DP.dp
private val HANDLE_WIDTH = 16.dp

// Mitad del área táctil de 48 dp de cada asa: hacia fuera del clip y hacia dentro.
private val HANDLE_TOUCH_HALF = 24.dp
private val LANE_HEIGHT = TimelineRows.LANE_HEIGHT_DP.dp

/** Alto mínimo de la timeline, con solo la pista principal. */
val TIMELINE_HEIGHT = TimelineRows.MIN_HEIGHT_DP.dp

private val CURVE_BAND_TOP = RULER_HEIGHT + 9.dp
private val CURVE_BAND_BOTTOM_MARGIN = 8.dp

/** Radio táctil de un punto o asa de la curva: 48 dp de diámetro. */
private val CURVE_TOUCH = 24.dp

/** Alto de la timeline con la pista principal y [lanes] pistas más, estén donde estén. */
fun timelineHeight(lanes: Int): Dp = TimelineRows.heightDp(lanes).dp
private const val SCRUB_SEEK_INTERVAL_MS = 50L

/**
 * Timeline de todas las pistas en [rows], de arriba abajo en el orden visual (ADR-0027): texto,
 * superposiciones, la pista principal y el audio. El cabezal queda fijo en el centro; arrastrar
 * desplaza el tiempo, pellizcar cambia el zoom, tocar selecciona, las asas del clip seleccionado
 * recortan y una pulsación larga permite moverlo (por orden en la principal, por tiempo y entre
 * carriles del mismo tipo en las libres). Las pistas bloqueadas se pueden seleccionar pero no
 * editar. Las ediciones solo se confirman al soltar. El botón "+" al final de la pista principal
 * añade medios, y una píldora sobre el cabezal muestra el tiempo exacto; la regla y la píldora
 * siguen a la vista aunque la zona se desplace en vertical ([scrollOffset]).
 */
@Composable
fun Timeline(
    project: Project,
    rows: List<Track>,
    positionUs: () -> Long,
    selectedClipId: String?,
    missingMediaIds: Set<String>,
    thumbnails: ThumbnailCache,
    waveforms: WaveformCache,
    onScrubStart: () -> Unit,
    onScrub: (positionUs: Long, finished: Boolean) -> Unit,
    onSelect: (String?) -> Unit,
    onTrim: (clipId: String, sourceStartUs: Long, sourceDurationUs: Long, timelineStartUs: Long?) -> Unit,
    onMove: (clipId: String, toIndex: Int) -> Unit,
    onMoveInTime: (clipId: String, startUs: Long, toTrackId: String?) -> Unit,
    onAddMedia: () -> Unit,
    onTransitionTap: (clipId: String) -> Unit,
    verticalScroll: Boolean = false,
    modifier: Modifier = Modifier,
    curveClipId: String? = null,
    onClipAudio: (volume: AnimatedValue, fadeInUs: Long, fadeOutUs: Long) -> Unit = { _, _, _ -> },
    /** Alto a la vista cuando el contenedor recorta la línea de tiempo; la banda de la curva cabe en él. */
    visibleHeight: Dp? = null,
    /** Desplazamiento vertical actual de la zona, en píxeles, para fijar la regla y la píldora arriba. */
    scrollOffset: () -> Int = { 0 },
    /** Se toca o se intenta editar un clip de una pista bloqueada. */
    onLocked: () -> Unit = {},
    /** Estado real de cada tramo de la vista previa, bajo la regla; `null` si el motor no informa ninguno. */
    previewStatus: PreviewStatusMap? = null,
) {
    val density = LocalDensity.current
    var dpPerSecond by rememberSaveable { mutableFloatStateOf(60f) }
    var trimDraft by remember { mutableStateOf<TrimDraft?>(null) }
    var moveDraft by remember { mutableStateOf<MoveDraft?>(null) }
    var freeMove by remember { mutableStateOf<FreeMoveDraft?>(null) }
    var curveDraft by remember { mutableStateOf<CurveDraft?>(null) }
    // Último toque sobre un punto de la curva (tiempo del punto y momento), para el doble toque.
    var lastPointTap by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    // Posición propia mientras se arrastra: se dibuja a la frecuencia de la pantalla y el
    // reproductor recibe saltos espaciados (SCRUB_SEEK_INTERVAL_MS) para no saturar el hilo principal.
    var scrubUs by remember { mutableStateOf<Long?>(null) }
    val externalPosition = positionUs
    val position: () -> Long = { scrubUs ?: externalPosition() }
    val bitmaps = remember { mutableStateMapOf<String, ImageBitmap>() }
    val peaks = remember { mutableStateMapOf<String, FloatArray>() }
    val textMeasurer = rememberTextMeasurer()
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val longPressMs = LocalViewConfiguration.current.longPressTimeoutMillis
    val haptics = rememberHaptics()

    // Proyecto mostrado: durante un recorte se ve el resultado antes de confirmarlo.
    val draft = trimDraft
    val shownProject = if (draft == null) project else runCatching {
        EditCommand.Trim(draft.clipId, draft.sourceStartUs, draft.sourceDurationUs, draft.timelineStartUs).apply(project)
    }.getOrDefault(project)
    val shownRows = rows.map { row -> shownProject.tracks.firstOrNull { it.id == row.id } ?: row }
    val mainId = project.mainTrack?.id
    val main = shownRows.firstOrNull { it.id == mainId }

    val latestProject by rememberUpdatedState(project)
    val latestRows by rememberUpdatedState(rows)
    val latestScroll by rememberUpdatedState(scrollOffset)
    val latestOnLocked by rememberUpdatedState(onLocked)
    val latestSelected by rememberUpdatedState(selectedClipId)
    val latestVerticalScroll by rememberUpdatedState(verticalScroll)
    val latestCurveClipId by rememberUpdatedState(curveClipId)
    val latestOnClipAudio by rememberUpdatedState(onClipAudio)
    val doubleTapMs = LocalViewConfiguration.current.doubleTapTimeoutMillis
    val layout = TimelineRows(rows.map { it.id == mainId }, density.density)
    val height = with(density) { layout.contentHeight.toDp() }

    BoxWithConstraints(modifier.fillMaxWidth().height(height)) {
        val widthPx = with(density) { maxWidth.toPx() }
        val trackHeightPx = with(density) { TRACK_HEIGHT.toPx() }
        val handlePx = with(density) { HANDLE_WIDTH.toPx() }
        val handleOutPx = with(density) { HANDLE_TOUCH_HALF.toPx() }
        val handleInPx = handleOutPx
        val snapPx = with(density) { TimelineSnap.THRESHOLD_DP.dp.toPx() }
        val thumbHeightPx = trackHeightPx.roundToInt()
        val laneHeightPx = with(density) { LANE_HEIGHT.toPx() }
        val laneThumbPx = laneHeightPx.roundToInt()
        val rulerPx = with(density) { RULER_HEIGHT.toPx() }
        val mainIndex = rows.indexOfFirst { it.id == mainId }
        // Con la regla fija arriba, un toque sobre ella no llega a las filas que pasan por debajo.
        fun rowAt(y: Float): Int? {
            val scroll = latestScroll()
            if (scroll > 0 && y <= scroll + rulerPx) return null
            return layout.indexAt(y)
        }
        fun mainTop() = if (mainIndex >= 0) layout.top(mainIndex) else 0f
        fun geometry() = TimelineGeometry(widthPx, with(density) { dpPerSecond.dp.toPx() }, position())
        val heightPx = with(density) { (visibleHeight?.let { minOf(it, height) } ?: height).toPx() }
        val bandTopPx = with(density) { CURVE_BAND_TOP.toPx() }
        val bandBottomPx = heightPx - with(density) { CURVE_BAND_BOTTOM_MARGIN.toPx() }
        val curveTouchPx = with(density) { CURVE_TOUCH.toPx() }
        fun curveClip(): Clip? = latestCurveClipId?.let { id -> latestRows.flatMap { it.clips }.firstOrNull { it.id == id } }

        /** Botón "+" pegado al final de la pista principal. */
        fun addButtonRect(g: TimelineGeometry): Rect {
            val side = trackHeightPx * 0.7f
            val left = g.xOf(latestProject.durationUs) + with(density) { 10.dp.toPx() }
            val top = mainTop() + (trackHeightPx - side) / 2
            return Rect(left, top, left + side, top + side)
        }

        fun tileWidth(media: MediaRef): Float {
            val aspect = if (media.width > 0 && media.height > 0) media.width.toFloat() / media.height
            else latestProject.canvas.width.toFloat() / latestProject.canvas.height
            return trackHeightPx * aspect.coerceIn(0.4f, 2.4f)
        }

        // Carga de miniaturas de lo visible; se cancela y reinicia al desplazar o hacer zoom.
        LaunchedEffect(thumbnails, widthPx) {
            snapshotFlow {
                val g = TimelineGeometry(widthPx, with(density) { dpPerSecond.dp.toPx() }, position())
                latestProject.mainTrack?.clips.orEmpty().filter { g.isVisible(it.timelineStartUs, it.timelineEndUs, widthPx / 2) }.flatMap { clip ->
                    val media = latestProject.mediaById(clip.mediaId) ?: return@flatMap emptyList()
                    if (media.id in missingMediaIds) return@flatMap emptyList()
                    g.tiles(clip, media, tileWidth(media), widthPx / 2).map { tile ->
                        val time = thumbnails.quantize(tile.sourceUs)
                        Triple("${media.uri}|$time|$thumbHeightPx", media, time)
                    }
                }.distinctBy { it.first }
                    .plus(
                        latestRows.filter { it.kind == TrackKind.VIDEO && !latestProject.isMainTrack(it.id) }.flatMap { it.clips }
                            .filter { g.isVisible(it.timelineStartUs, it.timelineEndUs, widthPx / 2) }
                            .mapNotNull { clip ->
                                val media = latestProject.mediaById(clip.mediaId) ?: return@mapNotNull null
                                if (media.id in missingMediaIds) return@mapNotNull null
                                val time = thumbnails.quantize(clip.sourceStartUs)
                                Triple("${media.uri}|$time|$laneThumbPx", media, time)
                            },
                    )
            }.distinctUntilChanged().collectLatest { tiles ->
                val keys = tiles.mapTo(HashSet()) { it.first }
                bitmaps.keys.retainAll(keys)
                for ((key, media, time) in tiles) {
                    if (key in bitmaps) continue
                    val heightPx = key.substringAfterLast('|').toInt()
                    val bitmap = thumbnails.frame(media, time, heightPx) ?: continue
                    bitmaps[key] = bitmap.asImageBitmap()
                }
            }
        }

        // Formas de onda de los clips de audio y del clip en modo Curva, aunque sea un video.
        LaunchedEffect(waveforms, rows, curveClipId) {
            val curve = curveClipId?.let { id -> rows.flatMap { it.clips }.firstOrNull { it.id == id } }
            for (clip in rows.filter { it.kind == TrackKind.AUDIO }.flatMap { it.clips } + listOfNotNull(curve)) {
                val media = latestProject.mediaById(clip.mediaId) ?: continue
                if (media.uri in peaks || media.id in missingMediaIds) continue
                waveforms.peaks(media)?.let { peaks[media.uri] = it }
            }
        }

        Canvas(
            Modifier
                .fillMaxWidth()
                .height(height)
                .semantics { contentDescription = "Línea de tiempo" }
                .pointerInput(widthPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val g = geometry()
                        // Modo Curva (ADR-0026): la banda ampliada recibe los gestos de la curva y
                        // fuera de ella solo se desplaza el tiempo o se hace zoom.
                        val curve = curveClip()
                        if (curve != null) {
                            val x0 = g.xOf(curve.timelineStartUs)
                            val x1 = g.xOf(curve.timelineEndUs)
                            val inBand = down.position.y in (bandTopPx - curveTouchPx)..bandBottomPx &&
                                down.position.x in (x0 - curveTouchPx)..(x1 + curveTouchPx)
                            if (inBand && curveGesture(
                                    down = down, clip = curve, g = g, bandTop = bandTopPx, bandBottom = bandBottomPx,
                                    touch = curveTouchPx, snapUs = g.durationOf(snapPx), doubleTapMs = doubleTapMs,
                                    touchSlop = touchSlop, lastTap = lastPointTap, onLastTap = { lastPointTap = it },
                                    onDraft = { curveDraft = it }, onHaptic = { haptics.perform(it) },
                                    onCommit = { v, fi, fo -> latestOnClipAudio(v, fi, fo) },
                                )
                            ) {
                                return@awaitEachGesture
                            }
                        }
                        val rowIndex = rowAt(down.position.y)
                        val hitRow = rowIndex?.let { latestRows[it] }
                        val mainRow = latestProject.mainTrack
                        // Fuera de las filas se consideran los clips de la principal, para el rombo de transición.
                        val hitIsMain = hitRow == null || hitRow.id == mainRow?.id
                        val hitLane = hitRow?.takeIf { !hitIsMain }
                        val clips = hitRow?.clips ?: mainRow?.clips.orEmpty()
                        val onTrack = hitRow != null
                        val locked = hitRow?.locked == true
                        val clipUnder = if (onTrack) clips.lastOrNull { down.position.x in g.xOf(it.timelineStartUs)..g.xOf(it.timelineEndUs) } else null

                        // Asas del clip seleccionado.
                        val selected = clips.firstOrNull { it.id == latestSelected }
                        val edge = selected?.takeIf { onTrack && !locked }?.let { clip ->
                            val start = g.xOf(clip.timelineStartUs)
                            val end = g.xOf(clip.timelineEndUs)
                            // Área táctil de 48 dp por asa (hacia dentro, sin pasar de un tercio del clip).
                            val inward = minOf(handleInPx, (end - start) / 3)
                            when {
                                down.position.x in (start - handleOutPx)..(start + inward) -> TrimEdge.START
                                down.position.x in (end - inward)..(end + handleOutPx) -> TrimEdge.END
                                else -> null
                            }
                        }
                        if (selected != null && edge != null && curve == null) {
                            val media = latestProject.mediaById(selected.mediaId)
                            if (media == null && selected.text == null) return@awaitEachGesture
                            down.consume()
                            val edgeUs = if (edge == TrimEdge.START) selected.timelineStartUs else selected.timelineEndUs
                            val targets = TimelineSnap.targets(latestProject, selected.id, g.positionUs, g.timeAt(0f)..g.timeAt(widthPx))
                            val threshold = g.durationOf(snapPx)
                            var snappedTo: Long? = null
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                val raw = g.durationOf(change.position.x - down.position.x)
                                // El borde se pega al cabezal o a otro borde visible cercano.
                                val snap = TimelineSnap.snap(edgeUs + raw, targets, threshold)
                                if (snap != null && snap != snappedTo) haptics.perform(HapticEvent.Snap)
                                snappedTo = snap
                                val delta = snap?.let { it - edgeUs } ?: raw
                                trimDraft = if (hitIsMain && media != null) {
                                    val (start, duration) = trimmedRange(selected, media, edge, delta)
                                    TrimDraft(selected.id, start, duration, edge = edge)
                                } else {
                                    val range = freeTrimmedRange(selected, media, edge, delta)
                                    TrimDraft(selected.id, range.sourceStartUs, range.sourceDurationUs, range.timelineStartUs, edge)
                                }
                                change.consume()
                                if (!change.pressed) break
                            }
                            trimDraft?.let { result ->
                                val changed = result.sourceStartUs != selected.sourceStartUs ||
                                    result.sourceDurationUs != selected.sourceDurationUs ||
                                    (result.timelineStartUs != null && result.timelineStartUs != selected.timelineStartUs)
                                if (changed) onTrim(result.clipId, result.sourceStartUs, result.sourceDurationUs, result.timelineStartUs)
                            }
                            trimDraft = null
                            return@awaitEachGesture
                        }

                        val pending = withTimeoutOrNull(longPressMs) {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                if (event.changes.count { it.pressed } >= 2) return@withTimeoutOrNull Pending.ZOOM
                                val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull Pending.TAP
                                if (!change.pressed) return@withTimeoutOrNull Pending.TAP
                                val drift = change.position - down.position
                                if (drift.getDistance() > touchSlop) {
                                    // Con la zona desplazable, un arrastre vertical se deja al contenedor.
                                    return@withTimeoutOrNull if (latestVerticalScroll && abs(drift.y) > abs(drift.x)) Pending.VERTICAL else Pending.SCRUB
                                }
                            }
                        } ?: if (clipUnder != null && curve == null) Pending.MOVE else Pending.SCRUB

                        when (pending) {
                            Pending.TAP -> {
                                val reach = with(density) { 18.dp.toPx() }
                                // El rombo sobresale por encima de la principal: con otra fila arriba, el toque no llega más allá.
                                val diamondUp = if (mainIndex > 0) with(density) { 7.dp.toPx() } else reach
                                val transitionHit = if (!hitIsMain) null else clips.firstOrNull { clip ->
                                    val transition = clip.transitionIn ?: return@firstOrNull false
                                    val x0 = g.xOf(clip.timelineStartUs)
                                    val mx = x0 + (g.xOf(clip.timelineStartUs + transition.durationUs) - x0) / 2
                                    val dy = down.position.y - mainTop()
                                    (down.position - Offset(mx, mainTop())).getDistance() <= reach && dy >= -diamondUp
                                }
                                if (curve != null) {
                                    // En el modo Curva, un toque fuera de los puntos y la línea no hace nada.
                                } else if (addButtonRect(g).inflate(with(density) { 6.dp.toPx() }).contains(down.position)) {
                                    onAddMedia()
                                } else if (transitionHit != null) {
                                    onSelect(transitionHit.id)
                                    onTransitionTap(transitionHit.id)
                                } else if (onTrack) {
                                    onSelect(clipUnder?.id?.takeIf { it != latestSelected })
                                } else {
                                    onScrubStart()
                                    onScrub(g.timeAt(down.position.x).coerceIn(0, latestProject.durationUs), true)
                                }
                            }
                            Pending.SCRUB -> {
                                onScrubStart()
                                val startUs = position()
                                var last = startUs
                                var lastSeekMs = 0L
                                scrubUs = startUs
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.changes.count { it.pressed } >= 2) break
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    last = (startUs - g.durationOf(change.position.x - down.position.x)).coerceIn(0, latestProject.durationUs)
                                    change.consume()
                                    if (!change.pressed) break
                                    scrubUs = last
                                    if (change.uptimeMillis - lastSeekMs >= SCRUB_SEEK_INTERVAL_MS) {
                                        lastSeekMs = change.uptimeMillis
                                        onScrub(last, false)
                                    }
                                }
                                onScrub(last, true)
                                scrubUs = null
                            }
                            Pending.VERTICAL -> Unit
                            Pending.ZOOM -> {
                                var previousSpan = 0f
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.size < 2) break
                                    val span = (pressed[0].position - pressed[1].position).getDistance()
                                    if (previousSpan > 0f && span > 0f) {
                                        dpPerSecond = (dpPerSecond * span / previousSpan).coerceIn(
                                            with(density) { TimelineGeometry.MIN_PX_PER_SECOND.toDp().value },
                                            with(density) { TimelineGeometry.MAX_PX_PER_SECOND.toDp().value },
                                        )
                                    }
                                    previousSpan = span
                                    pressed.forEach { it.consume() }
                                }
                            }
                            Pending.MOVE -> if (locked) {
                                // Una pista bloqueada se selecciona, pero no se mueve.
                                clipUnder?.let { onSelect(it.id) }
                                haptics.perform(HapticEvent.Reject)
                                latestOnLocked()
                            } else if (hitLane != null) {
                                val moving = clipUnder ?: return@awaitEachGesture
                                onSelect(moving.id)
                                var target: Int = rowIndex
                                var startUs = moving.timelineStartUs
                                haptics.perform(HapticEvent.Lift)
                                val targets = TimelineSnap.targets(latestProject, moving.id, g.positionUs, g.timeAt(0f)..g.timeAt(widthPx))
                                val threshold = g.durationOf(snapPx)
                                var snappedTo: Long? = null
                                freeMove = FreeMoveDraft(moving.id, startUs, target)
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    val raw = (moving.timelineStartUs + g.durationOf(change.position.x - down.position.x)).coerceAtLeast(0)
                                    // El inicio o el final se pegan al cabezal o a un borde visible cercano.
                                    val snap = TimelineSnap.snapRange(raw, moving.timelineDurationUs, targets, threshold)
                                    if (snap != null && snap.second != snappedTo) haptics.perform(HapticEvent.Snap)
                                    snappedTo = snap?.second
                                    startUs = snap?.first ?: raw
                                    // Solo se cambia a carriles libres del mismo tipo y sin bloquear.
                                    target = rowAt(change.position.y)?.takeIf { index ->
                                        latestRows[index].let { it.kind == hitLane.kind && !it.locked && it.id != mainRow?.id }
                                    } ?: target
                                    freeMove = FreeMoveDraft(moving.id, startUs, target)
                                    change.consume()
                                    if (!change.pressed) break
                                }
                                freeMove = null
                                val destination = latestRows[target].id.takeIf { it != hitLane.id }
                                if (startUs != moving.timelineStartUs || destination != null) onMoveInTime(moving.id, startUs, destination)
                            } else {
                                val moving = clipUnder ?: return@awaitEachGesture
                                onSelect(moving.id)
                                haptics.perform(HapticEvent.Lift)
                                moveDraft = MoveDraft(moving.id, down.position.x)
                                var lastX = down.position.x
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    lastX = change.position.x
                                    moveDraft = MoveDraft(moving.id, lastX)
                                    change.consume()
                                    if (!change.pressed) break
                                }
                                moveDraft = null
                                val target = dropIndex(clips, moving.id, g.timeAt(lastX))
                                if (target != clips.indexOfFirst { it.id == moving.id }) onMove(moving.id, target)
                            }
                        }
                    }
                },
        ) {
            val g = TimelineGeometry(size.width, with(density) { dpPerSecond.dp.toPx() }, position())
            val scroll = scrollOffset().toFloat()
            val moving = moveDraft
            val moved = freeMove
            shownRows.forEachIndexed { index, row ->
                val top = layout.top(index)
                if (row.id == mainId) {
                    // El clip seleccionado se dibuja al final para que sus asas queden encima de los vecinos.
                    for (clip in row.clips.sortedBy { it.id == selectedClipId }) {
                        if (!g.isVisible(clip.timelineStartUs, clip.timelineEndUs)) continue
                        val media = project.mediaById(clip.mediaId) ?: continue
                        val alpha = if (moving?.clipId == clip.id) 0.35f else 1f
                        drawClip(g, clip, media, clip.mediaId in missingMediaIds, clip.id == selectedClipId && moving == null, top, trackHeightPx, handlePx, alpha, bitmaps, thumbHeightPx, thumbnails, textMeasurer, ::tileWidth)
                    }
                } else {
                    drawRoundRect(FotogramiaColors.Surface, Offset(0f, top), Size(size.width, laneHeightPx), CornerRadius(4.dp.toPx()))
                    if (row.clips.isEmpty() || row.name.isNotBlank()) {
                        drawLaneName(TrackOrder.displayName(project, row) + if (row.clips.isEmpty()) " (vacía)" else "", top, laneHeightPx, textMeasurer)
                    }
                    for (clip in row.clips.sortedBy { it.id == selectedClipId }) {
                        if (moved?.clipId == clip.id) continue
                        if (!g.isVisible(clip.timelineStartUs, clip.timelineEndUs)) continue
                        drawLaneClipOf(g, project, clip, row, top, laneHeightPx, handlePx, clip.id == selectedClipId && moved == null, false, missingMediaIds, bitmaps, thumbnails, laneThumbPx, peaks, textMeasurer)
                    }
                }
                if (row.locked) drawLockedRow(top, if (row.id == mainId) trackHeightPx else laneHeightPx)
            }
            // El clip que se arrastra entre carriles va el último, sobre las demás filas.
            if (moved != null) {
                shownRows.firstNotNullOfOrNull { row -> row.clips.firstOrNull { it.id == moved.clipId }?.let { row to it } }?.let { (row, clip) ->
                    drawLaneClipOf(g, project, clip.copy(timelineStartUs = moved.startUs), row, layout.top(moved.laneIndex), laneHeightPx, handlePx, false, true, missingMediaIds, bitmaps, thumbnails, laneThumbPx, peaks, textMeasurer)
                }
            }
            drawAddButton(addButtonRect(g))
            if (moving != null && main != null) {
                main.clips.firstOrNull { it.id == moving.clipId }?.let { clip ->
                    val width = (g.xOf(clip.timelineEndUs) - g.xOf(clip.timelineStartUs)).coerceAtMost(size.width / 3)
                    val lifted = liftRect(Rect(Offset(moving.x - width / 2, mainTop() - 6.dp.toPx()), Size(width, trackHeightPx)), true)
                    drawLiftShadow(lifted, CornerRadius(6.dp.toPx()))
                    drawRoundRect(FotogramiaColors.Accent.copy(alpha = 0.85f), lifted.topLeft, lifted.size, CornerRadius(6.dp.toPx()))
                    val target = dropIndex(main.clips, clip.id, g.timeAt(moving.x))
                    val others = main.clips.filter { it.id != clip.id }
                    val markerUs = when {
                        others.isEmpty() -> 0L
                        target >= others.size -> others.last().timelineEndUs
                        else -> others[target].timelineStartUs
                    }
                    val mx = g.xOf(markerUs)
                    drawLine(FotogramiaColors.Accent, Offset(mx, mainTop() - 4.dp.toPx()), Offset(mx, mainTop() + trackHeightPx + 4.dp.toPx()), 3.dp.toPx())
                }
            }
            // La regla, la lectura de recorte y la píldora del cabezal quedan fijas arriba al desplazar en vertical.
            if (scroll > 0f) drawRect(FotogramiaColors.Background, Offset(0f, scroll), Size(size.width, TIMELINE_STICKY_HEIGHT.toPx()))
            translate(top = scroll) {
                drawRuler(g, textMeasurer, project.durationUs, project.canvas.frameDurationUs)
                previewStatus?.let { drawPreviewStatus(g, it) }
                trimDraft?.edge?.let { edge ->
                    val clip = shownRows.flatMap { it.clips }.firstOrNull { it.id == trimDraft?.clipId }
                    if (clip != null) {
                        val x = g.xOf(if (edge == TrimEdge.START) clip.timelineStartUs else clip.timelineEndUs)
                        drawTrimReadout(TimeFormat.precise(clip.timelineDurationUs), x, textMeasurer)
                    }
                }
            }
            shownProject.tracks.flatMap { it.clips }.firstOrNull { it.id == curveClipId }?.let { clip ->
                val media = project.mediaById(clip.mediaId)
                drawVolumeCurve(g, clip, media?.let { peaks[it.uri] }, curveDraft, bandTopPx, bandBottomPx, textMeasurer)
            }
            // Cabezal con la píldora de tiempo exacto.
            val cx = g.centerX
            val pill = textMeasurer.measure(TimeFormat.precise(g.positionUs), TextStyle(fontFamily = InterFamily, fontFeatureSettings = TABULAR_FIGURES, color = FotogramiaColors.OnAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold))
            val pillW = pill.size.width + 12.dp.toPx()
            val pillH = pill.size.height + 2.dp.toPx()
            drawLine(Color.White, Offset(cx, scroll + pillH), Offset(cx, size.height), 2.dp.toPx())
            translate(top = scroll) {
                val head = Path().apply {
                    moveTo(cx - 5.dp.toPx(), pillH - 1f)
                    lineTo(cx + 5.dp.toPx(), pillH - 1f)
                    lineTo(cx, pillH + 6.dp.toPx())
                    close()
                }
                drawPath(head, FotogramiaColors.Accent)
                drawRoundRect(FotogramiaColors.Accent, Offset(cx - pillW / 2, 0f), Size(pillW, pillH), CornerRadius(pillH / 2))
                drawText(pill, topLeft = Offset(cx - pill.size.width / 2f, 1.dp.toPx()))
            }
        }
    }
}

/** Alto de la franja opaca que sostiene la regla y la píldora cuando la zona se desplaza en vertical. */
internal val TIMELINE_STICKY_HEIGHT = 30.dp

/** Nombre de la pista sobre su fondo, a la izquierda; los clips lo tapan donde pasan. */
private fun DrawScope.drawLaneName(label: String, top: Float, height: Float, textMeasurer: TextMeasurer) {
    val layout = textMeasurer.measure(label, TextStyle(fontFamily = InterFamily, color = FotogramiaColors.TextSecondary.copy(alpha = 0.8f), fontSize = 10.sp), maxLines = 1)
    drawText(layout, topLeft = Offset(8.dp.toPx(), top + (height - layout.size.height) / 2))
}

/** Pista bloqueada: velo sobre la fila y un candado a la derecha, para que se vea que no admite cambios. */
private fun DrawScope.drawLockedRow(top: Float, height: Float) {
    drawRoundRect(Color.Black.copy(alpha = 0.28f), Offset(0f, top), Size(size.width, height), CornerRadius(4.dp.toPx()))
    val w = 9.dp.toPx()
    val h = 7.dp.toPx()
    val left = size.width - w - 8.dp.toPx()
    val bodyTop = top + height / 2 - 1.dp.toPx()
    val color = Color.White.copy(alpha = 0.85f)
    drawRoundRect(color, Offset(left, bodyTop), Size(w, h), CornerRadius(1.5.dp.toPx()))
    val shackle = Path().apply {
        moveTo(left + 2.dp.toPx(), bodyTop)
        lineTo(left + 2.dp.toPx(), bodyTop - 2.5.dp.toPx())
        quadraticTo(left + w / 2, bodyTop - 8.dp.toPx(), left + w - 2.dp.toPx(), bodyTop - 2.5.dp.toPx())
        lineTo(left + w - 2.dp.toPx(), bodyTop)
    }
    drawPath(shackle, color, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Dibuja [clip] en una fila libre con su miniatura y su forma de onda, si ya están cargadas. */
private fun DrawScope.drawLaneClipOf(
    g: TimelineGeometry,
    project: Project,
    clip: Clip,
    row: Track,
    top: Float,
    height: Float,
    handlePx: Float,
    selected: Boolean,
    dragging: Boolean,
    missingMediaIds: Set<String>,
    bitmaps: Map<String, ImageBitmap>,
    thumbnails: ThumbnailCache,
    thumbnailHeightPx: Int,
    peaks: Map<String, FloatArray>,
    textMeasurer: TextMeasurer,
) {
    val media = project.mediaById(clip.mediaId)
    drawLaneClip(
        g, clip, row, media, top, height, handlePx,
        selected = selected,
        dragging = dragging,
        missing = clip.mediaId in missingMediaIds,
        thumbnail = media?.let { bitmaps["${it.uri}|${thumbnails.quantize(clip.sourceStartUs)}|$thumbnailHeightPx"] },
        peaks = media?.let { peaks[it.uri] },
        textMeasurer = textMeasurer,
    )
}

private val TICK_STEPS_US = longArrayOf(
    100_000, 250_000, 500_000, 1_000_000, 2_000_000, 5_000_000, 10_000_000, 15_000_000,
    30_000_000, 60_000_000, 120_000_000, 300_000_000, 600_000_000,
)

private fun DrawScope.drawRuler(g: TimelineGeometry, textMeasurer: TextMeasurer, durationUs: Long, frameUs: Long) {
    // Con zoom profundo, una marca corta por cuadro para recortar con precisión.
    val frameGap = g.xOf(frameUs) - g.xOf(0)
    if (frameUs > 0 && frameGap >= MIN_FRAME_TICK_GAP.toPx()) {
        var frame = g.timeAt(0f).coerceAtLeast(0) / frameUs
        val lastFrame = minOf(g.timeAt(size.width), durationUs) / frameUs
        while (frame <= lastFrame) {
            val x = g.xOf(frame * frameUs)
            drawLine(FotogramiaColors.Outline.copy(alpha = 0.6f), Offset(x, 19.dp.toPx()), Offset(x, RULER_HEIGHT.toPx()), 1.dp.toPx())
            frame++
        }
    }
    val minLabelPx = 72.dp.toPx()
    val step = TICK_STEPS_US.firstOrNull { g.xOf(it) - g.xOf(0) >= minLabelPx } ?: TICK_STEPS_US.last()
    val firstUs = (g.timeAt(0f).coerceAtLeast(0) / step) * step
    val endUs = minOf(g.timeAt(size.width), durationUs + step)
    val style = TextStyle(fontFamily = InterFamily, fontFeatureSettings = TABULAR_FIGURES, color = FotogramiaColors.TextSecondary, fontSize = 10.sp)
    var t = firstUs
    while (t <= endUs) {
        val x = g.xOf(t)
        drawLine(FotogramiaColors.Outline, Offset(x, 14.dp.toPx()), Offset(x, RULER_HEIGHT.toPx()), 1.dp.toPx())
        val half = g.xOf(t + step / 2)
        drawLine(FotogramiaColors.Outline, Offset(half, 18.dp.toPx()), Offset(half, RULER_HEIGHT.toPx()), 1.dp.toPx())
        drawText(textMeasurer, rulerLabel(t, step), Offset(x + 3.dp.toPx(), 0f), style)
        t += step
    }
}

private fun rulerLabel(us: Long, step: Long): String {
    val seconds = us / 1_000_000
    return if (step < 1_000_000) String.format(Locale.ROOT, "%d:%02d.%d", seconds / 60, seconds % 60, (us % 1_000_000) / 100_000)
    else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

private fun DrawScope.drawClip(
    g: TimelineGeometry,
    clip: Clip,
    media: MediaRef,
    missing: Boolean,
    selected: Boolean,
    top: Float,
    height: Float,
    handlePx: Float,
    alpha: Float,
    bitmaps: Map<String, ImageBitmap>,
    thumbHeightPx: Int,
    thumbnails: ThumbnailCache,
    textMeasurer: TextMeasurer,
    tileWidth: (MediaRef) -> Float,
) {
    val x0 = g.xOf(clip.timelineStartUs)
    val x1 = g.xOf(clip.timelineEndUs)
    val corner = CornerRadius(6.dp.toPx())
    val rect = Rect(x0 + 1.dp.toPx(), top, x1 - 1.dp.toPx(), top + height)
    val shape = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(rect, corner)) }
    clipPath(shape) {
        drawRect(if (missing) FotogramiaColors.Negative.copy(alpha = 0.35f * alpha) else FotogramiaColors.TrackVideo.copy(alpha = alpha), rect.topLeft, rect.size)
        if (!missing) {
            val w = tileWidth(media)
            for (tile in g.tiles(clip, media, w, 0f)) {
                val key = "${media.uri}|${thumbnails.quantize(tile.sourceUs)}|$thumbHeightPx"
                val bitmap = bitmaps[key] ?: continue
                clipRect(left = tile.x, top = top, right = tile.x + w, bottom = top + height) {
                    drawImage(
                        bitmap,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(bitmap.width, bitmap.height),
                        dstOffset = IntOffset(tile.x.roundToInt(), top.roundToInt()),
                        dstSize = IntSize(w.roundToInt(), height.roundToInt()),
                        alpha = alpha,
                    )
                }
            }
        }
        // Zona de transición de entrada.
        clip.transitionIn?.let { transition ->
            val tx = g.xOf(clip.timelineStartUs + transition.durationUs)
            drawRect(FotogramiaColors.Accent.copy(alpha = 0.35f), Offset(x0, top), Size(tx - x0, height))
        }
        val label = if (missing) "Falta el medio" else clipLabel(clip)
        val layout = textMeasurer.measure(label, TextStyle(fontFamily = InterFamily, fontFeatureSettings = TABULAR_FIGURES, color = Color.White, fontSize = 10.sp))
        if (layout.size.width + 8.dp.toPx() < x1 - x0) {
            drawRect(Color.Black.copy(alpha = 0.55f), Offset(x0 + 4.dp.toPx(), top + height - layout.size.height - 6.dp.toPx()), Size(layout.size.width + 6.dp.toPx(), layout.size.height + 2.dp.toPx()))
            drawText(layout, topLeft = Offset(x0 + 7.dp.toPx(), top + height - layout.size.height - 5.dp.toPx()))
        }
    }
    clip.transitionIn?.let {
        val mx = x0 + (g.xOf(clip.timelineStartUs + it.durationUs) - x0) / 2
        val r = 7.dp.toPx()
        val diamond = Path().apply {
            moveTo(mx, top - r); lineTo(mx + r, top); lineTo(mx, top + r); lineTo(mx - r, top); close()
        }
        drawPath(diamond, FotogramiaColors.Accent)
    }
    if (selected) {
        drawRoundRect(FotogramiaColors.Accent, rect.topLeft, rect.size, corner, style = Stroke(2.5.dp.toPx()))
        val grip = handlePx * 0.75f
        drawRoundRect(FotogramiaColors.Accent, Offset(x0 - grip / 2, top), Size(grip, height), CornerRadius(4.dp.toPx()))
        drawRoundRect(FotogramiaColors.Accent, Offset(x1 - grip / 2, top), Size(grip, height), CornerRadius(4.dp.toPx()))
        // Flechas hacia fuera en cada asa: indican que se puede arrastrar para recortar.
        val arrow = 3.5.dp.toPx()
        val cy = top + height / 2
        for ((x, dir) in listOf(x0 to -1f, x1 to 1f)) {
            val chevron = Path().apply {
                moveTo(x - dir * arrow / 2, cy - arrow)
                lineTo(x + dir * arrow / 2, cy)
                lineTo(x - dir * arrow / 2, cy + arrow)
            }
            drawPath(chevron, FotogramiaColors.OnAccent, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        drawClipKeyframes(g, clip, top)
    }
}

/** Clip de una pista libre: píldora del color de su tipo con miniatura, texto o forma de onda. */
private fun DrawScope.drawLaneClip(
    g: TimelineGeometry,
    clip: Clip,
    track: Track,
    media: MediaRef?,
    top: Float,
    height: Float,
    handlePx: Float,
    selected: Boolean,
    dragging: Boolean,
    missing: Boolean,
    thumbnail: ImageBitmap?,
    peaks: FloatArray?,
    textMeasurer: TextMeasurer,
) {
    val x0 = g.xOf(clip.timelineStartUs)
    val x1 = g.xOf(clip.timelineEndUs)
    val dim = if (track.hidden || track.muted) 0.45f else 1f
    val base = when (track.kind) {
        TrackKind.VIDEO -> FotogramiaColors.TrackVideo
        TrackKind.TEXT -> FotogramiaColors.TrackText
        TrackKind.AUDIO -> FotogramiaColors.TrackAudio
    }
    val corner = CornerRadius(5.dp.toPx())
    val rect = liftRect(Rect(x0 + 1.dp.toPx(), top, x1 - 1.dp.toPx(), top + height), dragging)
    if (dragging) drawLiftShadow(rect, corner)
    val shape = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(rect, corner)) }
    clipPath(shape) {
        drawRect((if (missing) FotogramiaColors.Negative else base).copy(alpha = 0.85f * dim), rect.topLeft, rect.size)
        var labelX = x0 + 6.dp.toPx()
        if (thumbnail != null) {
            val w = height * thumbnail.width / thumbnail.height.coerceAtLeast(1)
            drawImage(
                thumbnail,
                dstOffset = IntOffset(x0.roundToInt(), top.roundToInt()),
                dstSize = IntSize(w.roundToInt(), height.roundToInt()),
                alpha = dim,
            )
            labelX = x0 + w + 4.dp.toPx()
        }
        if (peaks != null && clip.sourceDurationUs > 0) {
            // Una barra cada 3 dp con el pico del tramo de fuente que cubre.
            val step = 3.dp.toPx()
            val mid = top + height / 2
            var x = maxOf(x0, 0f)
            val end = minOf(x1, size.width)
            while (x < end) {
                val sourceUs = clip.sourceStartUs + g.durationOf(x - x0)
                val bucket = (sourceUs / WaveformCache.BUCKET_US).toInt()
                val span = (g.durationOf(step) / WaveformCache.BUCKET_US).toInt().coerceAtLeast(1)
                var peak = 0f
                for (i in bucket until minOf(bucket + span, peaks.size)) if (i >= 0) peak = maxOf(peak, peaks[i])
                val gain = GainEnvelope.of(clip).gainAt(g.durationOf(x - x0))
                val half = (height / 2 - 3.dp.toPx()) * (peak * gain).coerceIn(0f, 1f)
                drawLine(Color.White.copy(alpha = 0.7f * dim), Offset(x, mid - half), Offset(x, mid + half), 1.5.dp.toPx())
                x += step
            }
        }
        val label = when {
            missing -> "Falta el medio"
            clip.text != null -> clip.text!!.content.lineSequence().firstOrNull().orEmpty()
            track.kind == TrackKind.AUDIO -> "Audio"
            else -> clipLabel(clip)
        }
        val layout = textMeasurer.measure(label, TextStyle(fontFamily = InterFamily, fontFeatureSettings = TABULAR_FIGURES, color = Color.White, fontSize = 10.sp), maxLines = 1)
        if (peaks == null) drawText(layout, topLeft = Offset(labelX, top + (height - layout.size.height) / 2))
        // Fundidos de audio como rampas en las esquinas superiores.
        if (track.kind != TrackKind.TEXT) {
            val fadeColor = Color.Black.copy(alpha = 0.35f)
            if (clip.fadeInUs > 0) {
                val fx = g.xOf(clip.timelineStartUs + clip.fadeInUs)
                drawPath(Path().apply { moveTo(x0, top); lineTo(fx, top); lineTo(x0, top + height); close() }, fadeColor)
            }
            if (clip.fadeOutUs > 0) {
                val fx = g.xOf(clip.timelineEndUs - clip.fadeOutUs)
                drawPath(Path().apply { moveTo(x1, top); lineTo(fx, top); lineTo(x1, top + height); close() }, fadeColor)
            }
        }
        clip.anchor?.let { drawAnchorMark(it.offsetUs, maxOf(x0, 0f) + 4.dp.toPx(), top + 3.dp.toPx(), dim, textMeasurer) }
    }
    if (selected) {
        drawRoundRect(FotogramiaColors.Accent, rect.topLeft, rect.size, corner, style = Stroke(2.dp.toPx()))
        val grip = handlePx * 0.6f
        drawRoundRect(FotogramiaColors.Accent, Offset(x0 - grip / 2, top), Size(grip, height), CornerRadius(3.dp.toPx()))
        drawRoundRect(FotogramiaColors.Accent, Offset(x1 - grip / 2, top), Size(grip, height), CornerRadius(3.dp.toPx()))
        drawClipKeyframes(g, clip, top)
    }
}

/**
 * Marca de un clip anclado a su video (ADR-0024): dos eslabones y, si se movió a mano, el desfase
 * ("+0.5 s"), para que se vea cuándo no está en sincronía.
 */
private fun DrawScope.drawAnchorMark(offsetUs: Long, left: Float, top: Float, dim: Float, textMeasurer: TextMeasurer) {
    val color = Color.White.copy(alpha = 0.9f * dim)
    val link = Size(7.dp.toPx(), 4.dp.toPx())
    val radius = CornerRadius(2.dp.toPx())
    val stroke = Stroke(1.2.dp.toPx())
    drawRoundRect(color, Offset(left, top), link, radius, style = stroke)
    drawRoundRect(color, Offset(left + 4.dp.toPx(), top + 3.dp.toPx()), link, radius, style = stroke)
    if (offsetUs == 0L) return
    val label = anchorOffsetLabel(offsetUs)
    val layout = textMeasurer.measure(label, TextStyle(fontFamily = InterFamily, fontFeatureSettings = TABULAR_FIGURES, color = color, fontSize = 9.sp), maxLines = 1)
    drawText(layout, topLeft = Offset(left + 13.dp.toPx(), top - 1.dp.toPx()))
}

/** Desfase del ancla con signo y una décima de segundo. */
internal fun anchorOffsetLabel(offsetUs: Long): String = String.format(Locale.ROOT, "%+.1f s", offsetUs / 1_000_000.0)

private fun DrawScope.drawAddButton(rect: Rect) {
    if (rect.right < 0f || rect.left > size.width) return
    drawRoundRect(FotogramiaColors.SurfaceRaised, rect.topLeft, rect.size, CornerRadius(8.dp.toPx()))
    drawRoundRect(FotogramiaColors.Outline, rect.topLeft, rect.size, CornerRadius(8.dp.toPx()), style = Stroke(1.dp.toPx()))
    val c = rect.center
    val arm = rect.width * 0.22f
    val stroke = 2.dp.toPx()
    drawLine(FotogramiaColors.TextPrimary, Offset(c.x - arm, c.y), Offset(c.x + arm, c.y), stroke, StrokeCap.Round)
    drawLine(FotogramiaColors.TextPrimary, Offset(c.x, c.y - arm), Offset(c.x, c.y + arm), stroke, StrokeCap.Round)
}

private fun durationLabel(us: Long): String = String.format(Locale.ROOT, "%.1f s", us / 1_000_000.0)

/** Duración del clip con su velocidad o curva y la reversa, si las tiene (ADR-0015). */
internal fun clipLabel(clip: Clip): String {
    val parts = mutableListOf(durationLabel(clip.timelineDurationUs))
    when {
        clip.speedRamp != null -> parts += "curva"
        clip.speed != 1.0 -> parts += String.format(Locale.ROOT, "%.1fx", clip.speed)
    }
    if (clip.reversed) parts += "reversa"
    return parts.joinToString(" · ")
}

/** Rombos de los keyframes del clip seleccionado (transformación y efectos), en el borde superior. */
private fun DrawScope.drawClipKeyframes(g: TimelineGeometry, clip: Clip, top: Float) {
    val y = top + 8.dp.toPx()
    for (time in clip.keyframeTimes) {
        if (time !in 0..clip.timelineDurationUs) continue
        drawKeyframeDiamond(Offset(g.xOf(clip.timelineStartUs + time), y), 5.dp.toPx(), FotogramiaColors.Accent, Color.Black)
    }
}

private const val LIFT_SCALE = 1.03f

/** Rectángulo de un clip levantado: un 3 % más grande, centrado en el original. */
private fun liftRect(rect: Rect, lifted: Boolean): Rect {
    if (!lifted) return rect
    val dx = rect.width * (LIFT_SCALE - 1) / 2
    val dy = rect.height * (LIFT_SCALE - 1) / 2
    return Rect(rect.left - dx, rect.top - dy, rect.right + dx, rect.bottom + dy)
}

/** Sombra difusa bajo un clip levantado. */
private fun DrawScope.drawLiftShadow(rect: Rect, corner: CornerRadius) {
    for (i in 3 downTo 1) {
        val spread = i * 2.dp.toPx()
        drawRoundRect(
            Color.Black.copy(alpha = 0.18f),
            Offset(rect.left - spread / 2, rect.top + spread),
            Size(rect.width + spread, rect.height),
            CornerRadius(corner.x + spread),
        )
    }
}

/** Duración del clip durante un recorte, en una píldora en la regla sobre el borde que se arrastra. */
private fun DrawScope.drawTrimReadout(label: String, x: Float, textMeasurer: TextMeasurer) {
    val layout = textMeasurer.measure(label, TextStyle(fontFamily = InterFamily, fontFeatureSettings = TABULAR_FIGURES, color = FotogramiaColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold))
    val w = layout.size.width + 12.dp.toPx()
    val h = layout.size.height + 4.dp.toPx()
    val margin = 12.dp.toPx()
    val left = (x - w / 2).coerceIn(margin, (size.width - w - margin).coerceAtLeast(margin))
    val top = 0f
    drawRoundRect(FotogramiaColors.SurfaceRaised, Offset(left, top), Size(w, h), CornerRadius(h / 2))
    drawRoundRect(FotogramiaColors.Accent, Offset(left, top), Size(w, h), CornerRadius(h / 2), style = Stroke(1.dp.toPx()))
    drawText(layout, topLeft = Offset(left + 6.dp.toPx(), top + 2.dp.toPx()))
}

// --- Curva de volumen (ADR-0026) ---

/**
 * Gesto dentro de la banda del modo Curva. Devuelve `false` si no tocó un punto, la línea ni un
 * asa de fundido, para que el gesto siga como desplazamiento o zoom.
 */
private suspend fun AwaitPointerEventScope.curveGesture(
    down: PointerInputChange,
    clip: Clip,
    g: TimelineGeometry,
    bandTop: Float,
    bandBottom: Float,
    touch: Float,
    snapUs: Long,
    doubleTapMs: Long,
    touchSlop: Float,
    lastTap: Pair<Long, Long>?,
    onLastTap: (Pair<Long, Long>?) -> Unit,
    onDraft: (CurveDraft?) -> Unit,
    onHaptic: (HapticEvent) -> Unit,
    onCommit: (AnimatedValue, Long, Long) -> Unit,
): Boolean {
    val duration = clip.timelineDurationUs
    fun xOf(t: Long) = g.xOf(clip.timelineStartUs + t)
    fun yOf(gain: Float) = VolumeCurve.yOf(gain, bandTop, bandBottom)
    fun clipTimeAt(x: Float) = (g.timeAt(x) - clip.timelineStartUs).coerceIn(0, duration)
    val playheadUs = g.positionUs - clip.timelineStartUs
    fun snapTime(t: Long) = if (playheadUs in 0..duration && abs(t - playheadUs) <= snapUs) playheadUs else t
    val volume = clip.volume
    val p = down.position

    // Asas de fundido en las esquinas superiores.
    val inDistance = (p - Offset(xOf(clip.fadeInUs), bandTop)).getDistance()
    val outDistance = (p - Offset(xOf(duration - clip.fadeOutUs), bandTop)).getDistance()
    val fade = when {
        inDistance <= touch && inDistance <= outDistance -> 0
        outDistance <= touch -> 1
        else -> null
    }
    if (fade != null) {
        down.consume()
        var fadeIn = clip.fadeInUs
        var fadeOut = clip.fadeOutUs
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            val t = clipTimeAt(change.position.x)
            val label: String
            val x: Float
            if (fade == 0) {
                fadeIn = VolumeCurve.fadeIn(clip.copy(fadeOutUs = fadeOut), t)
                label = "Entrada ${TimeFormat.precise(fadeIn)}"
                x = xOf(fadeIn)
            } else {
                fadeOut = VolumeCurve.fadeOut(clip.copy(fadeInUs = fadeIn), duration - t)
                label = "Salida ${TimeFormat.precise(fadeOut)}"
                x = xOf(duration - fadeOut)
            }
            onDraft(CurveDraft(volume, fadeIn, fadeOut, null, label, x))
            change.consume()
            if (!change.pressed) break
        }
        onDraft(null)
        if (fadeIn != clip.fadeInUs || fadeOut != clip.fadeOutUs) onCommit(volume, fadeIn, fadeOut)
        return true
    }

    val hit = VolumeCurve.hitPoint(volume, p.x, p.y, touch, ::xOf, ::yOf)
    val lineTime = clipTimeAt(p.x)
    val onLine = hit == null && p.x in xOf(0)..xOf(duration) && abs(yOf(volume.valueAt(lineTime)) - p.y) <= touch
    if (hit == null && !onLine) return false
    down.consume()

    // Doble toque sobre un punto: se quita.
    if (hit != null && lastTap != null && abs(lastTap.first - hit) <= AnimatedValue.KEYFRAME_TOLERANCE_US &&
        down.uptimeMillis - lastTap.second <= doubleTapMs
    ) {
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            change.consume()
            if (!change.pressed) break
        }
        onLastTap(null)
        onHaptic(HapticEvent.Confirm)
        onCommit(VolumeCurve.removePoint(volume, hit), clip.fadeInUs, clip.fadeOutUs)
        return true
    }

    val added = hit == null
    var time = hit ?: snapTime(lineTime)
    var current = if (added) VolumeCurve.addPoint(volume, time) else volume
    val startTime = time
    val startY = yOf(current.valueAt(time))
    fun draft() = CurveDraft(current, clip.fadeInUs, clip.fadeOutUs, time, VolumeCurve.label(current.valueAt(time)), xOf(time))
    onDraft(draft())
    var dragged = false
    var unity = VolumeCurve.isUnity(current.valueAt(time))
    var onPlayhead = time == playheadUs
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
        if (!dragged && (change.position - p).getDistance() > touchSlop) dragged = true
        if (dragged) {
            val target = snapTime((startTime + g.durationOf(change.position.x - p.x)).coerceIn(0, duration))
            val gain = VolumeCurve.gainAt(startY + (change.position.y - p.y), bandTop, bandBottom)
            // Se siente al llegar a 0 dB y al cabezal, igual que en los deslizadores y los recortes.
            val nowUnity = VolumeCurve.isUnity(gain)
            if (nowUnity && !unity) onHaptic(HapticEvent.Snap)
            unity = nowUnity
            val nowOnPlayhead = target == playheadUs
            if (nowOnPlayhead && !onPlayhead) onHaptic(HapticEvent.Snap)
            onPlayhead = nowOnPlayhead
            val (moved, at) = VolumeCurve.movePoint(current, time, target, gain, duration)
            current = moved
            time = at
            onDraft(draft())
        }
        change.consume()
        if (!change.pressed) break
    }
    onDraft(null)
    if (dragged || added) onCommit(current, clip.fadeInUs, clip.fadeOutUs)
    onLastTap(if (dragged) null else time to down.uptimeMillis)
    return true
}

/**
 * Banda ampliada del modo Curva sobre el clip: atenúa lo demás y dibuja la onda con la ganancia
 * resultante, la guía de 0 dB, los fundidos con sus asas, la línea de volumen y sus puntos.
 */
private fun DrawScope.drawVolumeCurve(
    g: TimelineGeometry,
    clip: Clip,
    peaks: FloatArray?,
    draft: CurveDraft?,
    top: Float,
    bottom: Float,
    textMeasurer: TextMeasurer,
) {
    val volume = draft?.volume ?: clip.volume
    val fadeIn = draft?.fadeInUs ?: clip.fadeInUs
    val fadeOut = draft?.fadeOutUs ?: clip.fadeOutUs
    val duration = clip.timelineDurationUs
    fun xOf(t: Long) = g.xOf(clip.timelineStartUs + t)
    fun yOf(gain: Float) = VolumeCurve.yOf(gain, top, bottom)
    val x0 = xOf(0)
    val x1 = xOf(duration)
    val rulerBottom = RULER_HEIGHT.toPx()
    drawRect(Color.Black.copy(alpha = 0.6f), Offset(0f, rulerBottom), Size(size.width, size.height - rulerBottom))
    val rect = Rect(x0, top, x1, bottom)
    val corner = CornerRadius(6.dp.toPx())
    val shape = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(rect, corner)) }
    val envelope = GainEnvelope(volume, duration, fadeIn, fadeOut)
    clipPath(shape) {
        drawRect(FotogramiaColors.TrackAudio, rect.topLeft, rect.size)
        if (peaks != null && clip.sourceDurationUs > 0) {
            val step = 3.dp.toPx()
            val mid = (top + bottom) / 2
            var x = maxOf(x0, 0f)
            val end = minOf(x1, size.width)
            while (x < end) {
                val t = g.durationOf(x - x0)
                val sourceUs = clip.sourceStartUs + t
                val bucket = (sourceUs / WaveformCache.BUCKET_US).toInt()
                val span = (g.durationOf(step) / WaveformCache.BUCKET_US).toInt().coerceAtLeast(1)
                var peak = 0f
                for (i in bucket until minOf(bucket + span, peaks.size)) if (i >= 0) peak = maxOf(peak, peaks[i])
                val half = ((bottom - top) / 2 - 4.dp.toPx()) * (peak * envelope.gainAt(t)).coerceIn(0f, 1f)
                drawLine(Color.White.copy(alpha = 0.5f), Offset(x, mid - half), Offset(x, mid + half), 1.5.dp.toPx())
                x += step
            }
        }
        val fadeColor = Color.Black.copy(alpha = 0.35f)
        if (fadeIn > 0) drawPath(Path().apply { moveTo(x0, top); lineTo(xOf(fadeIn), top); lineTo(x0, bottom); close() }, fadeColor)
        if (fadeOut > 0) drawPath(Path().apply { moveTo(x1, top); lineTo(xOf(duration - fadeOut), top); lineTo(x1, bottom); close() }, fadeColor)
        // Guía de 0 dB.
        val unityY = yOf(1f)
        drawLine(
            Color.White.copy(alpha = 0.25f), Offset(x0, unityY), Offset(x1, unityY), 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())),
        )
        val zero = textMeasurer.measure("0 dB", TextStyle(fontFamily = InterFamily, color = Color.White.copy(alpha = 0.5f), fontSize = 9.sp))
        drawText(zero, topLeft = Offset(maxOf(x0, 0f) + 4.dp.toPx(), unityY - zero.size.height - 1.dp.toPx()))
        // Línea de volumen.
        val line = Path()
        var x = maxOf(x0, 0f)
        val end = minOf(x1, size.width)
        var first = true
        while (x <= end) {
            val y = yOf(volume.valueAt(g.durationOf(x - x0)))
            if (first) line.moveTo(x, y) else line.lineTo(x, y)
            first = false
            x += 2.dp.toPx()
        }
        drawPath(line, FotogramiaColors.Accent, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    drawRoundRect(FotogramiaColors.Accent, rect.topLeft, rect.size, corner, style = Stroke(2.dp.toPx()))
    for (keyframe in volume.keyframes) {
        if (keyframe.timeUs !in 0..duration) continue
        val center = Offset(xOf(keyframe.timeUs), yOf(keyframe.value))
        val active = draft?.activeUs?.let { abs(it - keyframe.timeUs) <= AnimatedValue.KEYFRAME_TOLERANCE_US } == true
        val radius = (if (active) 8 else 6).dp.toPx()
        drawCircle(if (active) FotogramiaColors.Accent else Color.Black, radius, center)
        drawCircle(FotogramiaColors.Accent, radius, center, style = Stroke(2.5.dp.toPx()))
    }
    for (handleX in listOf(xOf(fadeIn), xOf(duration - fadeOut))) {
        drawCircle(Color.White, 6.dp.toPx(), Offset(handleX, top))
        drawCircle(Color.Black, 6.dp.toPx(), Offset(handleX, top), style = Stroke(1.dp.toPx()))
    }
    draft?.let { drawTrimReadout(it.readout, it.readoutX, textMeasurer) }
}
