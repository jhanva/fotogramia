package dev.fotogramia.feature.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaIcons
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.Interpolation
import kotlin.math.hypot

/** Curvas que ofrece el editor, con su nombre en la UI (ADR-0016). */
internal val CURVE_PRESETS: List<Pair<String, Interpolation>> = listOf(
    "Lineal" to Interpolation.Linear,
    "Entrada" to Interpolation.EaseIn,
    "Salida" to Interpolation.EaseOut,
    "Suave" to Interpolation.EaseInOut,
    "Mantener" to Interpolation.Hold,
    "Resorte" to Interpolation.Spring(),
    "Rebote" to Interpolation.Bounce,
)

/**
 * Barra de keyframes de la transformación: ir al anterior, poner o quitar el del cabezal en las
 * cinco propiedades, ir al siguiente. [clipTimeUs] es el cabezal en tiempo de clip.
 */
@Composable
internal fun KeyframeBar(
    transform: ClipTransform,
    clipTimeUs: Long,
    clipDurationUs: Long,
    onCommit: (ClipTransform) -> Unit,
    onSeek: (Long) -> Unit,
) {
    val onKey = transform.hasKeyframeAt(clipTimeUs)
    KeyframeBar(
        allTimes = transform.keyframeTimes,
        onKey = onKey,
        clipTimeUs = clipTimeUs,
        clipDurationUs = clipDurationUs,
        onToggle = { onCommit(if (onKey) transform.withoutKeyframeAt(clipTimeUs) else transform.withKeyframeAt(clipTimeUs)) },
        onSeek = onSeek,
    )
}

/**
 * Barra de keyframes genérica (ADR-0016): [allTimes] son los keyframes de lo que se edita en
 * tiempo de clip, [onKey] si hay uno en el cabezal y [onToggle] lo pone o lo quita.
 */
@Composable
internal fun KeyframeBar(
    allTimes: List<Long>,
    onKey: Boolean,
    clipTimeUs: Long,
    clipDurationUs: Long,
    onToggle: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    val times = allTimes.filter { it in 0..clipDurationUs }
    val previous = times.lastOrNull { it < clipTimeUs - TOLERANCE_US }
    val next = times.firstOrNull { it > clipTimeUs + TOLERANCE_US }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = FotogramiaSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        IconButton(onClick = { previous?.let(onSeek) }, enabled = previous != null) {
            Icon(FotogramiaIcons.KeyframePrevious, contentDescription = "Keyframe anterior")
        }
        IconButton(onClick = onToggle) {
            Icon(
                if (onKey) FotogramiaIcons.KeyframeRemove else FotogramiaIcons.KeyframeAdd,
                contentDescription = if (onKey) "Quitar keyframe" else "Añadir keyframe",
                tint = if (onKey) FotogramiaColors.Accent else FotogramiaColors.TextPrimary,
            )
        }
        IconButton(onClick = { next?.let(onSeek) }, enabled = next != null) {
            Icon(FotogramiaIcons.KeyframeNext, contentDescription = "Keyframe siguiente")
        }
        Text(
            when {
                times.isEmpty() -> "Sin animación"
                onKey -> "En keyframe · ${times.size} en total"
                else -> "${times.size} keyframes"
            },
            style = MaterialTheme.typography.labelMedium,
            color = FotogramiaColors.TextSecondary,
            modifier = Modifier.padding(start = FotogramiaSpacing.sm).weight(1f),
        )
    }
}

/**
 * Curva del tramo que empieza en el keyframe del cabezal: presets y una Bézier propia con dos
 * tiradores. Se muestra solo cuando el cabezal está sobre un keyframe con otro después.
 */
@Composable
internal fun CurvePicker(current: Interpolation, onPick: (Interpolation) -> Unit) {
    SectionLabel("Curva hasta el siguiente keyframe")
    ChipRow {
        CURVE_PRESETS.forEach { (name, curve) -> Chip(name, current == curve) { onPick(curve) } }
        val custom = current is Interpolation.CubicBezier && CURVE_PRESETS.none { it.second == current }
        Chip("Personalizada", custom) { if (!custom) onPick(Interpolation.CubicBezier(0.3f, 0f, 0.3f, 1f)) }
    }
    val bezier = current as? Interpolation.CubicBezier
    if (bezier != null) {
        BezierEditor(bezier, onPick)
    } else {
        CurvePreview(current)
    }
}

/** Dibujo de solo lectura de una curva que no es Bézier (mantener, resorte, rebote). */
@Composable
private fun CurvePreview(curve: Interpolation) {
    Box(Modifier.fillMaxWidth().padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.xs)) {
        Canvas(Modifier.fillMaxWidth().height(CURVE_HEIGHT).semantics { contentDescription = "Vista de la curva" }) {
            drawCurveFrame()
            drawEasing(curve)
        }
    }
}

/**
 * Editor de una Bézier cúbica: los tiradores se arrastran; x queda en [0, 1] y y puede salirse
 * para pasarse del valor y volver. El cambio se confirma al soltar.
 */
@Composable
private fun BezierEditor(curve: Interpolation.CubicBezier, onCommit: (Interpolation) -> Unit) {
    var draft by remember(curve) { mutableStateOf(curve) }
    var handle by remember(curve) { mutableIntStateOf(-1) }
    val commit by rememberUpdatedState(onCommit)
    val accent = FotogramiaColors.Accent
    Box(Modifier.fillMaxWidth().padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.xs)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(CURVE_HEIGHT)
                .semantics { contentDescription = "Editor de curva Bézier" }
                .pointerInput(curve) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            val box = CurveBox(size.width.toFloat(), size.height.toFloat())
                            val d1 = hypot(offset.x - box.x(draft.x1), offset.y - box.y(draft.y1))
                            val d2 = hypot(offset.x - box.x(draft.x2), offset.y - box.y(draft.y2))
                            handle = if (d1 <= d2) 1 else 2
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val box = CurveBox(size.width.toFloat(), size.height.toFloat())
                            val x = box.valueX(change.position.x).coerceIn(0f, 1f)
                            val y = box.valueY(change.position.y).coerceIn(-Y_OVERSHOOT, 1f + Y_OVERSHOOT)
                            draft = if (handle == 1) draft.copy(x1 = x, y1 = y) else draft.copy(x2 = x, y2 = y)
                        },
                        onDragEnd = {
                            if (draft != curve) commit(draft)
                            handle = -1
                        },
                        onDragCancel = {
                            draft = curve
                            handle = -1
                        },
                    )
                },
        ) {
            val box = CurveBox(size.width, size.height)
            drawCurveFrame()
            val start = Offset(box.x(0f), box.y(0f))
            val end = Offset(box.x(1f), box.y(1f))
            val p1 = Offset(box.x(draft.x1), box.y(draft.y1))
            val p2 = Offset(box.x(draft.x2), box.y(draft.y2))
            drawLine(FotogramiaColors.TextSecondary, start, p1, strokeWidth = 1.dp.toPx())
            drawLine(FotogramiaColors.TextSecondary, end, p2, strokeWidth = 1.dp.toPx())
            drawEasing(draft)
            drawCircle(accent, radius = (if (handle == 1) 9 else 7).dp.toPx(), center = p1)
            drawCircle(accent, radius = (if (handle == 2) 9 else 7).dp.toPx(), center = p2)
        }
    }
}

/** Marco de la curva: y = 0 y y = 1 en una banda central, con margen para pasarse. */
private class CurveBox(val width: Float, val height: Float) {
    private val top = height * MARGIN
    private val bottom = height * (1f - MARGIN)
    fun x(value: Float) = value * width
    fun y(value: Float) = bottom - value * (bottom - top)
    fun valueX(px: Float) = px / width
    fun valueY(px: Float) = (bottom - px) / (bottom - top)

    companion object {
        const val MARGIN = 0.2f
    }
}

private fun DrawScope.drawCurveFrame() {
    drawRoundRect(FotogramiaColors.SurfaceRaised, cornerRadius = CornerRadius(8.dp.toPx()))
    val box = CurveBox(size.width, size.height)
    for (level in listOf(0f, 1f)) {
        drawLine(
            FotogramiaColors.Outline,
            Offset(0f, box.y(level)),
            Offset(size.width, box.y(level)),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
        )
    }
}

private fun DrawScope.drawEasing(curve: Interpolation, color: Color = FotogramiaColors.Accent) {
    val box = CurveBox(size.width, size.height)
    val path = Path()
    val steps = 64
    for (i in 0..steps) {
        val t = i / steps.toFloat()
        val x = box.x(t)
        val y = box.y(curve.ease(t))
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
}

/** Rombo de keyframe para la timeline, centrado en [center]. */
internal fun DrawScope.drawKeyframeDiamond(center: Offset, radius: Float, color: Color, outline: Color) {
    val path = Path().apply {
        moveTo(center.x, center.y - radius)
        lineTo(center.x + radius, center.y)
        lineTo(center.x, center.y + radius)
        lineTo(center.x - radius, center.y)
        close()
    }
    drawPath(path, color)
    drawPath(path, outline, style = Stroke(width = 1.dp.toPx()))
}

private val CURVE_HEIGHT = 88.dp
// Lo que cabe en el margen del marco: MARGIN / (1 - 2 * MARGIN).
private const val Y_OVERSHOOT = 0.33f
private const val TOLERANCE_US = AnimatedValue.KEYFRAME_TOLERANCE_US

/**
 * Curva del tramo que empieza en el keyframe de [timeUs], tomada de la primera propiedad que lo
 * tiene y no es el último; `null` si no hay tramo que editar.
 */
internal fun curveAt(transform: ClipTransform, timeUs: Long): Interpolation? =
    listOf(transform.scale, transform.offsetX, transform.offsetY, transform.rotationDegrees, transform.opacity)
        .firstNotNullOfOrNull { value ->
            val key = value.keyframeAt(timeUs)
            if (key != null && value.keyframes.last() !== key) key.interpolation else null
        }
