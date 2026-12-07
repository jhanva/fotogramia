package dev.fotogramia.engine.rendering

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.CanvasOverlay
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.TextAlignment
import dev.fotogramia.engine.model.TextSpec
import kotlin.math.ceil

/** Clip de texto listo para dibujar: tiempos en la base de presentación de la composición. */
data class TextLayer(
    val startPtsUs: Long,
    val endPtsUs: Long,
    val spec: TextSpec,
    val transform: ClipTransform,
)

/**
 * Overlay de composición que dibuja los clips de texto activos en cada cuadro con
 * `android.graphics` y fuentes del sistema (sin descargas). [layers] va en orden de dibujo.
 */
@UnstableApi
class TextLayerOverlay(private val layers: List<TextLayer>) : CanvasOverlay(/* useInputFrameSize= */ true) {

    override fun onDraw(canvas: Canvas, presentationTimeUs: Long) {
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        for (layer in layers) {
            if (presentationTimeUs < layer.startPtsUs || presentationTimeUs >= layer.endPtsUs) continue
            TextPainter.draw(canvas, layer.spec, layer.transform, presentationTimeUs - layer.startPtsUs)
        }
    }
}

/** Dibujo compartido por el export y las vistas previas de la UI, para que coincidan. */
object TextPainter {

    fun draw(canvas: Canvas, spec: TextSpec, transform: ClipTransform, clipTimeUs: Long) {
        if (spec.content.isBlank()) return
        val width = canvas.width.toFloat()
        val height = canvas.height.toFloat()
        val sizePx = spec.sizeFraction * height
        val fill = paint(spec, sizePx)
        val maxWidth = (width * 0.9f / transform.scale.valueAt(clipTimeUs).coerceAtLeast(0.1f)).toInt().coerceAtLeast(1)
        val textWidth = ceil(spec.content.lines().maxOf { fill.measureText(it) }).toInt().coerceIn(1, maxWidth)
        val alignment = when (spec.align) {
            TextAlignment.START -> Layout.Alignment.ALIGN_NORMAL
            TextAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlignment.END -> Layout.Alignment.ALIGN_OPPOSITE
        }
        val layout = layout(spec.content, fill, textWidth, alignment)
        val opacity = transform.opacity.valueAt(clipTimeUs).coerceIn(0f, 1f)

        canvas.save()
        canvas.translate(width / 2f + transform.offsetX.valueAt(clipTimeUs) * width, height / 2f - transform.offsetY.valueAt(clipTimeUs) * height)
        canvas.rotate(-transform.rotationDegrees.valueAt(clipTimeUs))
        val scale = transform.scale.valueAt(clipTimeUs)
        canvas.scale(if (transform.flipHorizontal) -scale else scale, if (transform.flipVertical) -scale else scale)
        canvas.translate(-layout.width / 2f, -layout.height / 2f)
        val bounds = RectF(0f, 0f, layout.width.toFloat(), layout.height.toFloat())
        canvas.saveLayerAlpha(RectF(bounds).apply { inset(-sizePx, -sizePx) }, (opacity * 255).toInt())
        if (Color.alpha(spec.backgroundColor) > 0) {
            val pad = sizePx * 0.25f
            canvas.drawRoundRect(RectF(bounds).apply { inset(-pad, -pad) }, pad, pad, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = spec.backgroundColor })
        }
        if (spec.strokeWidth > 0f) {
            val stroke = paint(spec, sizePx).apply {
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                strokeWidth = spec.strokeWidth * sizePx
                color = spec.strokeColor
                clearShadowLayer()
            }
            layout(spec.content, stroke, textWidth, alignment).draw(canvas)
        }
        layout.draw(canvas)
        canvas.restore()
        canvas.restore()
    }

    private fun paint(spec: TextSpec, sizePx: Float) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sizePx
        color = spec.color
        typeface = typeface(spec)
        if (spec.shadow) setShadowLayer(sizePx * 0.08f, 0f, sizePx * 0.05f, Color.argb(160, 0, 0, 0))
    }

    fun typeface(spec: TextSpec): Typeface = SystemTypefaces.resolve(spec.font, spec.bold, spec.italic)

    private fun layout(text: String, paint: TextPaint, width: Int, alignment: Layout.Alignment): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(alignment)
            .setIncludePad(false)
            .build()
}
