package dev.fotogramia.feature.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.SpeedPoint
import dev.fotogramia.engine.model.SpeedRamp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow

/**
 * Velocidad del clip (ADR-0015): constante con deslizador logarítmico de 0,1x a 10x, o curva con
 * rampas predefinidas y puntos editables. "Mantener tono" afecta al audio en ambos casos.
 */
@Composable
fun SpeedPanel(clip: Clip, onCommit: (speed: Double, ramp: SpeedRamp?, keepPitch: Boolean) -> Unit, onClose: () -> Unit) {
    var curveTab by remember(clip.id) { mutableStateOf(clip.speedRamp != null) }
    // La curva necesita más alto que los demás paneles para editarse sin desplazar.
    Panel("Velocidad", onClose, maxHeight = if (curveTab) 260.dp else 168.dp) {
        ChipRow {
            Chip("Normal", !curveTab) {
                curveTab = false
                if (clip.speedRamp != null) onCommit(1.0, null, clip.keepPitch)
            }
            Chip("Curva", curveTab) { curveTab = true }
            Chip("Mantener tono", clip.keepPitch) { onCommit(clip.speed, clip.speedRamp, !clip.keepPitch) }
        }
        if (!curveTab) {
            ValueSlider("Velocidad", positionOf(clip.speed.toFloat()), 0f..1f, { speedLabel(speedOf(it)) }, neutral = positionOf(1f)) {
                onCommit(snap(speedOf(it)).toDouble(), null, clip.keepPitch)
            }
            ChipRow {
                listOf(0.5, 1.0, 2.0, 4.0).forEach { value ->
                    Chip(speedLabel(value.toFloat()), clip.speedRamp == null && clip.speed == value) { onCommit(value, null, clip.keepPitch) }
                }
            }
        } else {
            ChipRow {
                Chip("Ninguna", clip.speedRamp == null) { onCommit(1.0, null, clip.keepPitch) }
                SpeedRamp.PRESETS.forEach { (name, ramp) ->
                    Chip(name, clip.speedRamp == ramp) { onCommit(1.0, ramp, clip.keepPitch) }
                }
            }
            val constant = clip.speed.toFloat()
            CurveEditor(clip.speedRamp ?: SpeedRamp.of(0f to constant, 1f to constant)) { onCommit(1.0, it, clip.keepPitch) }
            Text(
                "Arrastra un punto. Doble toque añade uno; mantener pulsado lo quita.",
                style = MaterialTheme.typography.labelSmall,
                color = FotogramiaColors.TextSecondary,
                modifier = Modifier.padding(horizontal = FotogramiaSpacing.lg),
            )
        }
        Text(
            "Duración: ${seconds(clip.sourceDurationUs.toFloat())} a ${seconds(clip.timelineDurationUs.toFloat())}",
            style = MaterialTheme.typography.labelMedium,
            color = FotogramiaColors.TextSecondary,
            modifier = Modifier.padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.xs),
        )
    }
}

/** Curva de velocidad con escala logarítmica vertical (0,1x abajo, 10x arriba). */
@Composable
private fun CurveEditor(ramp: SpeedRamp, onCommit: (SpeedRamp) -> Unit) {
    var draft by remember(ramp) { mutableStateOf(ramp.points) }
    var dragging by remember(ramp) { mutableIntStateOf(-1) }
    val commit by rememberUpdatedState(onCommit)
    val accent = FotogramiaColors.Accent
    val grid = FotogramiaColors.Outline
    val surface = FotogramiaColors.SurfaceRaised
    Box(Modifier.fillMaxWidth().padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.xs)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(96.dp)
                .semantics { contentDescription = "Curva de velocidad" }
                .pointerInput(ramp) {
                    fun nearest(offset: Offset): Int {
                        val index = draft.indices.minBy { i -> abs(draft[i].position * size.width - offset.x) }
                        return if (abs(draft[index].position * size.width - offset.x) < TOUCH_PX * density) index else -1
                    }
                    detectTapGestures(
                        onDoubleTap = { offset ->
                            val position = (offset.x / size.width).coerceIn(0.02f, 0.98f)
                            if (draft.none { abs(it.position - position) < 0.04f }) {
                                val speed = speedOf(1f - offset.y / size.height)
                                commit(SpeedRamp((draft + SpeedPoint(position, speed)).sortedBy { it.position }))
                            }
                        },
                        onLongPress = { offset ->
                            val index = nearest(offset)
                            if (index > 0 && index < draft.lastIndex) commit(SpeedRamp(draft.filterIndexed { i, _ -> i != index }))
                        },
                    )
                }
                .pointerInput(ramp) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            dragging = draft.indices.minBy { i -> abs(draft[i].position * size.width - offset.x) }
                        },
                        onDrag = { change, _ ->
                            val index = dragging
                            if (index < 0) return@detectDragGestures
                            change.consume()
                            val speed = snap(speedOf(1f - change.position.y / size.height))
                            val point = draft[index]
                            // Los extremos solo se mueven en vertical; los interiores también en horizontal.
                            val position = if (index == 0 || index == draft.lastIndex) {
                                point.position
                            } else {
                                (change.position.x / size.width).coerceIn(draft[index - 1].position + 0.03f, draft[index + 1].position - 0.03f)
                            }
                            draft = draft.toMutableList().also { it[index] = SpeedPoint(position, speed) }
                        },
                        onDragEnd = {
                            if (dragging >= 0 && draft != ramp.points) commit(SpeedRamp(draft))
                            dragging = -1
                        },
                        onDragCancel = {
                            draft = ramp.points
                            dragging = -1
                        },
                    )
                },
        ) {
            drawRoundRect(surface, cornerRadius = CornerRadius(8.dp.toPx()))
            // Líneas guía en 0,5x, 1x, 2x y 5x.
            for (guide in listOf(0.5f, 1f, 2f, 5f)) {
                val y = size.height * (1f - positionOf(guide))
                drawLine(
                    grid,
                    Offset(0f, y),
                    Offset(size.width, y),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = if (guide == 1f) null else PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
                )
            }
            val path = Path()
            draft.forEachIndexed { i, point ->
                val x = point.position * size.width
                val y = size.height * (1f - positionOf(point.speed))
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, accent, style = Stroke(width = 2.dp.toPx()))
            draft.forEachIndexed { i, point ->
                val center = Offset(point.position * size.width, size.height * (1f - positionOf(point.speed)))
                drawCircle(accent, radius = (if (i == dragging) 8 else 6).dp.toPx(), center = center)
            }
        }
        Text("10x", style = MaterialTheme.typography.labelSmall, color = FotogramiaColors.TextSecondary, modifier = Modifier.padding(4.dp))
    }
}

private const val TOUCH_PX = 28f
private val LOG_RANGE = ln(SpeedRamp.MAX_SPEED / SpeedRamp.MIN_SPEED)

/** Posición 0..1 en escala logarítmica para una velocidad, y su inversa. */
private fun positionOf(speed: Float): Float = (ln(speed / SpeedRamp.MIN_SPEED) / LOG_RANGE).coerceIn(0f, 1f)

private fun speedOf(position: Float): Float = SpeedRamp.MIN_SPEED * (SpeedRamp.MAX_SPEED / SpeedRamp.MIN_SPEED).pow(position.coerceIn(0f, 1f))

/** Redondea a valores cómodos: décimas por debajo de 2x y medios por encima. */
private fun snap(speed: Float): Float {
    val step = if (speed < 2f) 0.1f else 0.5f
    return (Math.round(speed / step) * step).coerceIn(SpeedRamp.MIN_SPEED, SpeedRamp.MAX_SPEED)
}

private fun speedLabel(speed: Float): String = String.format(Locale.ROOT, if (speed < 10f) "%.1fx" else "%.0fx", speed)
