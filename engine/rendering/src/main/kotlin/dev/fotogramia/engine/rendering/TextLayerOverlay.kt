package dev.fotogramia.engine.rendering

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
import dev.fotogramia.engine.model.TextFrame
import dev.fotogramia.engine.model.TextMotion
import kotlin.math.ceil

/** Clip de texto listo para dibujar: tiempos en la base de presentación de la composición. */
data class TextLayer(
    val startPtsUs: Long,
    val endPtsUs: Long,
    val spec: TextSpec,
    val transform: ClipTransform,
) {
    val durationUs: Long get() = endPtsUs - startPtsUs
}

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
            TextPainter.draw(canvas, layer.spec, layer.transform, presentationTimeUs - layer.startPtsUs, layer.durationUs)
        }
    }

    private var straight: Bitmap? = null
    private var pixels = IntArray(0)

    /**
     * El shader de superposiciones de Media3 mezcla con alfa sin premultiplicar
     * (`rgb * a + video * (1 - a)`), pero un `Canvas` de Android dibuja premultiplicado: sin
     * convertirlo, todo lo semitransparente (fundidos, opacidad, bordes suavizados, sombra) sale
     * oscurecido. `getPixels` devuelve los colores sin premultiplicar y se copian a un bitmap que
     * los guarda así, que es lo que `GLUtils.texImage2D` sube a la textura.
     */
    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val drawn = super.getBitmap(presentationTimeUs)
        if (layers.none { presentationTimeUs >= it.startPtsUs && presentationTimeUs < it.endPtsUs }) return drawn
        val width = drawn.width
        val height = drawn.height
        val target = straight?.takeIf { it.width == width && it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { isPremultiplied = false }.also { straight = it }
        if (pixels.size != width * height) pixels = IntArray(width * height)
        drawn.getPixels(pixels, 0, width, 0, 0, width, height)
        target.setPixels(pixels, 0, width, 0, 0, width, height)
        return target
    }
}

/** Dibujo compartido por el export y las vistas previas de la UI, para que coincidan. */
object TextPainter {

    /**
     * Dibuja [spec] con la transformación del clip y su animación (ADR-0019) en el tiempo de clip
     * [clipTimeUs] de un clip de [durationUs].
     */
    fun draw(canvas: Canvas, spec: TextSpec, transform: ClipTransform, clipTimeUs: Long, durationUs: Long = Long.MAX_VALUE) {
        if (spec.content.isBlank()) return
        val motion = if (durationUs == Long.MAX_VALUE) TextFrame.IDENTITY else TextMotion.at(spec, clipTimeUs, durationUs)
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
        val visible = TextMotion.visibleChars(spec.content, motion.reveal, motion.byWords)
        val opacity = (transform.opacity.valueAt(clipTimeUs) * motion.alpha).coerceIn(0f, 1f)
        if (opacity <= 0f) return

        canvas.save()
        canvas.translate(
            width / 2f + (transform.offsetX.valueAt(clipTimeUs) + motion.dx) * width,
            height / 2f - (transform.offsetY.valueAt(clipTimeUs) + motion.dy) * height,
        )
        canvas.rotate(-transform.rotationDegrees.valueAt(clipTimeUs))
        val scale = transform.scale.valueAt(clipTimeUs) * motion.scale
        canvas.scale(if (transform.flipHorizontal) -scale else scale, if (transform.flipVertical) -scale else scale)
        canvas.translate(-layout.width / 2f, -layout.height / 2f)
        val bounds = RectF(0f, 0f, layout.width.toFloat(), layout.height.toFloat())
        val outer = RectF(bounds).apply { inset(-sizePx, -sizePx) }
        canvas.saveLayerAlpha(outer, (opacity * 255).toInt())
        if (motion.wipe < 1f) canvas.clipRect(outer.left, outer.top, outer.left + outer.width() * motion.wipe, outer.bottom)
        if (Color.alpha(spec.backgroundColor) > 0) {
            val pad = sizePx * 0.25f
            canvas.drawRoundRect(RectF(bounds).apply { inset(-pad, -pad) }, pad, pad, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = spec.backgroundColor })
        }
        if (visible > 0) {
            // Se dibuja siempre el texto entero recortado hasta lo revelado, para que cada letra
            // aparezca ya en su sitio final y la caja no cambie.
            if (visible < spec.content.length) canvas.clipPath(revealedArea(layout, visible, outer))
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
            drawKaraoke(canvas, spec, layout, clipTimeUs, sizePx, textWidth, alignment)
        }
        canvas.restore()
        canvas.restore()
    }

    /**
     * Zona del texto revelado hasta el carácter [end]: las líneas anteriores enteras y la última
     * hasta ese carácter. Se extiende a [outer] por arriba, por los lados y por abajo en la última
     * línea del texto para no cortar el contorno ni la sombra.
     */
    private fun revealedArea(layout: StaticLayout, end: Int, outer: RectF): Path {
        val lastLine = layout.getLineForOffset(end - 1)
        val path = Path()
        for (line in 0..lastLine) {
            val top = if (line == 0) outer.top else layout.getLineTop(line).toFloat()
            val bottom = if (line == layout.lineCount - 1) outer.bottom else layout.getLineBottom(line).toFloat()
            val right = if (line < lastLine) outer.right else layout.getPrimaryHorizontal(end).let { if (end == layout.getLineEnd(line)) outer.right else it }
            path.addRect(outer.left, top, right, bottom, Path.Direction.CW)
        }
        return path
    }

    /**
     * Resaltado karaoke (ADR-0022): vuelve a dibujar en el color de resalte solo las palabras
     * activas, recortando a su zona del layout, para que coincidan letra a letra con el texto.
     */
    private fun drawKaraoke(
        canvas: Canvas,
        spec: TextSpec,
        layout: StaticLayout,
        clipTimeUs: Long,
        sizePx: Float,
        textWidth: Int,
        alignment: Layout.Alignment,
    ) {
        val karaoke = spec.karaoke ?: return
        val ranges = karaoke.highlightedRanges(clipTimeUs, spec.content.length)
        if (ranges.isEmpty()) return
        val area = Path()
        val piece = Path()
        for (range in ranges) {
            piece.reset()
            layout.getSelectionPath(range.first, range.last + 1, piece)
            area.addPath(piece)
        }
        val highlight = paint(spec, sizePx).apply {
            color = karaoke.highlightColor
            clearShadowLayer()
        }
        canvas.save()
        canvas.clipPath(area)
        layout(spec.content, highlight, textWidth, alignment).draw(canvas)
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
