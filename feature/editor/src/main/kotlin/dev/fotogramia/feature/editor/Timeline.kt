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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.edit.EditCommand
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import java.util.Locale
import kotlin.math.roundToInt

private data class TrimDraft(val clipId: String, val sourceStartUs: Long, val sourceDurationUs: Long)
private data class MoveDraft(val clipId: String, val x: Float)

private enum class Pending { TAP, SCRUB, ZOOM, MOVE }

private val RULER_HEIGHT = 22.dp
private val TRACK_TOP = 30.dp
private val TRACK_HEIGHT = 60.dp
private val HANDLE_WIDTH = 16.dp
private val TIMELINE_HEIGHT = 110.dp

/**
 * Timeline de la pista principal. El cabezal queda fijo en el centro; arrastrar desplaza el tiempo,
 * pellizcar cambia el zoom, tocar selecciona, las asas del clip seleccionado recortan y una
 * pulsación larga permite moverlo. Las ediciones solo se confirman al soltar.
 */
@Composable
fun Timeline(
    project: Project,
    track: Track,
    positionUs: Long,
    selectedClipId: String?,
    missingMediaIds: Set<String>,
    thumbnails: ThumbnailCache,
    onScrubStart: () -> Unit,
    onScrub: (positionUs: Long, finished: Boolean) -> Unit,
    onSelect: (String?) -> Unit,
    onTrim: (clipId: String, sourceStartUs: Long, sourceDurationUs: Long) -> Unit,
    onMove: (clipId: String, toIndex: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    var dpPerSecond by rememberSaveable { mutableFloatStateOf(60f) }
    var trimDraft by remember { mutableStateOf<TrimDraft?>(null) }
    var moveDraft by remember { mutableStateOf<MoveDraft?>(null) }
    val bitmaps = remember { mutableStateMapOf<String, ImageBitmap>() }
    val textMeasurer = rememberTextMeasurer()
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val longPressMs = LocalViewConfiguration.current.longPressTimeoutMillis

    // Proyecto mostrado: durante un recorte se ve el resultado antes de confirmarlo.
    val draft = trimDraft
    val shownTrack = if (draft == null) track else runCatching {
        EditCommand.Trim(draft.clipId, draft.sourceStartUs, draft.sourceDurationUs).apply(project)
            .tracks.first { it.id == track.id }
    }.getOrDefault(track)

    val latestProject by rememberUpdatedState(project)
    val latestTrack by rememberUpdatedState(track)
    val latestPosition by rememberUpdatedState(positionUs)
    val latestSelected by rememberUpdatedState(selectedClipId)

    BoxWithConstraints(modifier.fillMaxWidth().height(TIMELINE_HEIGHT)) {
        val widthPx = with(density) { maxWidth.toPx() }
        val trackTopPx = with(density) { TRACK_TOP.toPx() }
        val trackHeightPx = with(density) { TRACK_HEIGHT.toPx() }
        val handlePx = with(density) { HANDLE_WIDTH.toPx() }
        val thumbHeightPx = trackHeightPx.roundToInt()
        fun geometry() = TimelineGeometry(widthPx, with(density) { dpPerSecond.dp.toPx() }, latestPosition)

        fun tileWidth(media: MediaRef): Float {
            val aspect = if (media.width > 0 && media.height > 0) media.width.toFloat() / media.height
            else latestProject.canvas.width.toFloat() / latestProject.canvas.height
            return trackHeightPx * aspect.coerceIn(0.4f, 2.4f)
        }

        // Carga de miniaturas de lo visible; se cancela y reinicia al desplazar o hacer zoom.
        LaunchedEffect(thumbnails, widthPx) {
            snapshotFlow {
                val g = TimelineGeometry(widthPx, with(density) { dpPerSecond.dp.toPx() }, latestPosition)
                latestTrack.clips.filter { g.isVisible(it.timelineStartUs, it.timelineEndUs, widthPx / 2) }.flatMap { clip ->
                    val media = latestProject.mediaById(clip.mediaId) ?: return@flatMap emptyList()
                    if (media.id in missingMediaIds) return@flatMap emptyList()
                    g.tiles(clip, media, tileWidth(media), widthPx / 2).map { tile ->
                        val time = thumbnails.quantize(tile.sourceUs)
                        Triple("${media.uri}|$time|$thumbHeightPx", media, time)
                    }
                }.distinctBy { it.first }
            }.distinctUntilChanged().collectLatest { tiles ->
                val keys = tiles.mapTo(HashSet()) { it.first }
                bitmaps.keys.retainAll(keys)
                for ((key, media, time) in tiles) {
                    if (key in bitmaps) continue
                    val bitmap = thumbnails.frame(media, time, thumbHeightPx) ?: continue
                    bitmaps[key] = bitmap.asImageBitmap()
                }
            }
        }

        Canvas(
            Modifier
                .fillMaxWidth()
                .height(TIMELINE_HEIGHT)
                .semantics { contentDescription = "Línea de tiempo" }
                .pointerInput(widthPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val g = geometry()
                        val clips = latestTrack.clips
                        val onTrack = down.position.y in trackTopPx..(trackTopPx + trackHeightPx)
                        val clipUnder = if (onTrack) clips.lastOrNull { down.position.x in g.xOf(it.timelineStartUs)..g.xOf(it.timelineEndUs) } else null

                        // Asas del clip seleccionado.
                        val selected = clips.firstOrNull { it.id == latestSelected }
                        val edge = selected?.takeIf { onTrack }?.let { clip ->
                            val start = g.xOf(clip.timelineStartUs)
                            val end = g.xOf(clip.timelineEndUs)
                            when {
                                down.position.x in (start - handlePx)..(start + handlePx / 2) -> TrimEdge.START
                                down.position.x in (end - handlePx / 2)..(end + handlePx) -> TrimEdge.END
                                else -> null
                            }
                        }
                        if (selected != null && edge != null) {
                            val media = latestProject.mediaById(selected.mediaId) ?: return@awaitEachGesture
                            down.consume()
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                val (start, duration) = trimmedRange(selected, media, edge, g.durationOf(change.position.x - down.position.x))
                                trimDraft = TrimDraft(selected.id, start, duration)
                                change.consume()
                                if (!change.pressed) break
                            }
                            trimDraft?.let { result ->
                                if (result.sourceStartUs != selected.sourceStartUs || result.sourceDurationUs != selected.sourceDurationUs) {
                                    onTrim(result.clipId, result.sourceStartUs, result.sourceDurationUs)
                                }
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
                                if ((change.position - down.position).getDistance() > touchSlop) return@withTimeoutOrNull Pending.SCRUB
                            }
                        } ?: if (clipUnder != null) Pending.MOVE else Pending.SCRUB

                        when (pending) {
                            Pending.TAP -> {
                                if (onTrack) {
                                    onSelect(clipUnder?.id?.takeIf { it != latestSelected })
                                } else {
                                    onScrubStart()
                                    onScrub(g.timeAt(down.position.x).coerceIn(0, latestProject.durationUs), true)
                                }
                            }
                            Pending.SCRUB -> {
                                onScrubStart()
                                val startUs = latestPosition
                                var last = startUs
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.changes.count { it.pressed } >= 2) break
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    last = (startUs - g.durationOf(change.position.x - down.position.x)).coerceIn(0, latestProject.durationUs)
                                    change.consume()
                                    if (!change.pressed) break
                                    onScrub(last, false)
                                }
                                onScrub(last, true)
                            }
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
                            Pending.MOVE -> {
                                val moving = clipUnder ?: return@awaitEachGesture
                                onSelect(moving.id)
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
            val g = TimelineGeometry(size.width, with(density) { dpPerSecond.dp.toPx() }, positionUs)
            drawRuler(g, textMeasurer, project.durationUs)
            val moving = moveDraft
            for (clip in shownTrack.clips) {
                if (!g.isVisible(clip.timelineStartUs, clip.timelineEndUs)) continue
                val media = project.mediaById(clip.mediaId) ?: continue
                val alpha = if (moving?.clipId == clip.id) 0.35f else 1f
                drawClip(g, clip, media, clip.mediaId in missingMediaIds, clip.id == selectedClipId && moving == null, trackTopPx, trackHeightPx, handlePx, alpha, bitmaps, thumbHeightPx, thumbnails, textMeasurer, ::tileWidth)
            }
            if (moving != null) {
                shownTrack.clips.firstOrNull { it.id == moving.clipId }?.let { clip ->
                    val width = (g.xOf(clip.timelineEndUs) - g.xOf(clip.timelineStartUs)).coerceAtMost(size.width / 3)
                    drawRoundRect(
                        color = FotogramiaColors.Accent.copy(alpha = 0.85f),
                        topLeft = Offset(moving.x - width / 2, trackTopPx - 6.dp.toPx()),
                        size = Size(width, trackHeightPx),
                        cornerRadius = CornerRadius(6.dp.toPx()),
                    )
                    val target = dropIndex(shownTrack.clips, clip.id, g.timeAt(moving.x))
                    val others = shownTrack.clips.filter { it.id != clip.id }
                    val markerUs = when {
                        others.isEmpty() -> 0L
                        target >= others.size -> others.last().timelineEndUs
                        else -> others[target].timelineStartUs
                    }
                    val mx = g.xOf(markerUs)
                    drawLine(FotogramiaColors.Accent, Offset(mx, trackTopPx - 4.dp.toPx()), Offset(mx, trackTopPx + trackHeightPx + 4.dp.toPx()), 3.dp.toPx())
                }
            }
            // Cabezal.
            val cx = g.centerX
            drawLine(Color.White, Offset(cx, 0f), Offset(cx, size.height), 2.dp.toPx())
            val head = Path().apply {
                moveTo(cx - 6.dp.toPx(), 0f)
                lineTo(cx + 6.dp.toPx(), 0f)
                lineTo(cx, 8.dp.toPx())
                close()
            }
            drawPath(head, Color.White)
        }
    }
}

private val TICK_STEPS_US = longArrayOf(
    100_000, 250_000, 500_000, 1_000_000, 2_000_000, 5_000_000, 10_000_000, 15_000_000,
    30_000_000, 60_000_000, 120_000_000, 300_000_000, 600_000_000,
)

private fun DrawScope.drawRuler(g: TimelineGeometry, textMeasurer: TextMeasurer, durationUs: Long) {
    val minLabelPx = 72.dp.toPx()
    val step = TICK_STEPS_US.firstOrNull { g.xOf(it) - g.xOf(0) >= minLabelPx } ?: TICK_STEPS_US.last()
    val firstUs = (g.timeAt(0f).coerceAtLeast(0) / step) * step
    val endUs = minOf(g.timeAt(size.width), durationUs + step)
    val style = TextStyle(color = FotogramiaColors.TextSecondary, fontSize = 10.sp)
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
        val label = if (missing) "Falta el medio" else durationLabel(clip.timelineDurationUs)
        val layout = textMeasurer.measure(label, TextStyle(color = Color.White, fontSize = 10.sp))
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
        for (x in floatArrayOf(x0, x1)) {
            drawLine(FotogramiaColors.OnAccent, Offset(x, top + height * 0.35f), Offset(x, top + height * 0.65f), 2.dp.toPx())
        }
    }
}

private fun durationLabel(us: Long): String = String.format(Locale.ROOT, "%.1f s", us / 1_000_000.0)
