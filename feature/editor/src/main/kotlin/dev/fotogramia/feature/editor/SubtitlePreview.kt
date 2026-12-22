package dev.fotogramia.feature.editor

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.fotogramia.engine.model.SubtitleSample
import dev.fotogramia.engine.model.SubtitleStyle
import dev.fotogramia.engine.rendering.TextPainter

private class FrameBuffer { var bitmap: Bitmap? = null }

/** Pausa al final de la frase de muestra antes de repetirla. */
private const val HOLD_US = 900_000L

/**
 * Vista previa animada de unos subtítulos en un cuadro vertical 9:16. Dibuja una frase de muestra
 * con [TextPainter], el mismo código que usan la vista previa del proyecto y el export, así que
 * el resaltado de cada palabra, su caja y su tamaño salen igual que en el video.
 */
@Composable
internal fun SubtitlePreview(style: SubtitleStyle, modifier: Modifier = Modifier) {
    val cues = remember(style.maxLines, style.maxWordsPerLine, style.maxLineChars) { SubtitleSample.cues(style) }
    val specs = remember(style, cues) { cues.map { style.specFor(it) } }
    val transform = remember(style.offsetY) { style.place() }
    val totalUs = cues.last().endUs + HOLD_US
    val buffer = remember { FrameBuffer() }
    val clock by rememberInfiniteTransition(label = "vista previa de subtítulos").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween((totalUs / 1000).toInt(), easing = LinearEasing), RepeatMode.Restart),
        label = "reloj",
    )
    Canvas(
        modifier
            .aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(8.dp))
            .semantics { contentDescription = "Vista previa animada de los subtítulos" },
    ) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF52667C), Color(0xFF1B2330))))
        val timeUs = (clock * totalUs).toLong()
        val index = cues.indexOfLast { it.startUs <= timeUs }
        if (index >= 0 && timeUs < cues[index].endUs) {
            // Se dibuja en un bitmap del tamaño del cuadro, como el export: el lienzo de Compose
            // no mide el cuadro sino su ventana, y el texto se centraría y escalaría mal.
            val width = size.width.toInt().coerceAtLeast(1)
            val height = size.height.toInt().coerceAtLeast(1)
            val bitmap = buffer.bitmap?.takeIf { it.width == width && it.height == height }
                ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { buffer.bitmap = it }
            bitmap.eraseColor(android.graphics.Color.TRANSPARENT)
            TextPainter.draw(AndroidCanvas(bitmap), specs[index], transform, timeUs - cues[index].startUs, cues[index].durationUs)
            drawImage(bitmap.asImageBitmap())
        }
    }
}
