package dev.fotogramia.feature.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.engine.model.Canvas as ProjectCanvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.MediaRef

/**
 * Manipulación directa sobre el visor mientras el panel Transformar está abierto: arrastrar mueve,
 * pellizcar escala y girar con dos dedos rota. Se dibuja el contorno del clip y el cambio se
 * confirma al soltar, como un solo paso de deshacer; el visor se actualiza entonces.
 */
@Composable
fun ViewerTransformOverlay(
    canvas: ProjectCanvas,
    clip: Clip,
    media: MediaRef?,
    clipTimeUs: Long,
    onCommit: (ClipTransform) -> Unit,
    modifier: Modifier = Modifier,
) {
    var draft by remember(clip.id, clip.transform) { mutableStateOf(clip.transform) }
    val latest by rememberUpdatedState(clip.transform)
    val time by rememberUpdatedState(clipTimeUs)
    Canvas(
        modifier
            .semantics { contentDescription = "Arrastra para mover, pellizca para escalar y gira con dos dedos" }
            .pointerInput(clip.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var current = latest
                    val at = time
                    do {
                        val event = awaitPointerEvent()
                        val pan = event.calculatePan()
                        val zoom = event.calculateZoom()
                        val rotation = event.calculateRotation()
                        current = current.copy(
                            offsetX = current.offsetX.withValueAt(at, (current.offsetX.valueAt(at) + pan.x / size.width).coerceIn(-1f, 1f)),
                            offsetY = current.offsetY.withValueAt(at, (current.offsetY.valueAt(at) - pan.y / size.height).coerceIn(-1f, 1f)),
                            scale = current.scale.withValueAt(at, (current.scale.valueAt(at) * zoom).coerceIn(0.1f, 3f)),
                            // La rotación de la pantalla es horaria; la del modelo, antihoraria.
                            rotationDegrees = current.rotationDegrees.withValueAt(at, current.rotationDegrees.valueAt(at) - rotation),
                        )
                        draft = current
                        event.changes.forEach { if (it.position != it.previousPosition) it.consume() }
                    } while (event.changes.any { it.pressed })
                    if (current != latest) onCommit(current)
                }
            },
    ) {
        val box = contentSize(canvas, clip, media, size)
        val t = draft
        val scale = t.scale.valueAt(clipTimeUs)
        val w = box.width * scale
        val h = box.height * scale
        translate(size.width / 2 + t.offsetX.valueAt(clipTimeUs) * size.width, size.height / 2 - t.offsetY.valueAt(clipTimeUs) * size.height) {
            rotate(-t.rotationDegrees.valueAt(clipTimeUs), pivot = Offset.Zero) {
                drawRect(
                    FotogramiaColors.Accent,
                    topLeft = Offset(-w / 2, -h / 2),
                    size = Size(w, h),
                    style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 6.dp.toPx()))),
                )
            }
        }
    }
}

/** Tamaño del clip ajustado al lienzo antes de transformarlo, en píxeles del visor. */
private fun contentSize(canvas: ProjectCanvas, clip: Clip, media: MediaRef?, viewer: Size): Size {
    val text = clip.text
    if (text != null) {
        val lines = text.content.lines()
        val height = text.sizeFraction * viewer.height * 1.25f * lines.size
        val width = (lines.maxOf { it.length } * text.sizeFraction * viewer.height * 0.6f).coerceAtMost(viewer.width * 0.9f)
        return Size(width, height)
    }
    val crop = clip.transform.crop
    val sourceAspect = if (media != null && media.width > 0 && media.height > 0) {
        media.width * (crop.right - crop.left) / (media.height * (crop.bottom - crop.top))
    } else {
        canvas.width.toFloat() / canvas.height
    }
    val viewerAspect = viewer.width / viewer.height
    return if (sourceAspect > viewerAspect) Size(viewer.width, viewer.width / sourceAspect) else Size(viewer.height * sourceAspect, viewer.height)
}
