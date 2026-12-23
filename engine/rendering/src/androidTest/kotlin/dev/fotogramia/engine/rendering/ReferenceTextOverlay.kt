package dev.fotogramia.engine.rendering

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.CanvasOverlay
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.Karaoke
import dev.fotogramia.engine.model.TextAlignment
import dev.fotogramia.engine.model.TextFrame
import dev.fotogramia.engine.model.TextMotion
import dev.fotogramia.engine.model.TextSpec
import kotlin.math.ceil

/**
 * Referencia de las pruebas de paridad: el overlay de texto tal como era antes de optimizarlo
 * (limpia y dibuja todo el cuadro y convierte todo el cuadro en cada cuadro con texto activo),
 * conservado sin cambios para comparar su salida píxel a píxel con la de [TextLayerOverlay] y para
 * medir cuánto se ahorra. No es código de producción.
 */
@UnstableApi
internal class ReferenceTextOverlay(private val layers: List<TextLayer>) : CanvasOverlay(/* useInputFrameSize= */ true) {

    /** Píxeles que se procesaron (limpiados y convertidos) a lo largo de la vida del overlay. */
    var processedPixels = 0L
        private set

    override fun onDraw(canvas: Canvas, presentationTimeUs: Long) {
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        processedPixels += canvas.width.toLong() * canvas.height
        for (layer in layers) {
            if (presentationTimeUs < layer.startPtsUs || presentationTimeUs >= layer.endPtsUs) continue
            ReferenceTextPainter.draw(canvas, layer.spec, layer.transform, presentationTimeUs - layer.startPtsUs, layer.durationUs)
        }
    }

    private var straight: Bitmap? = null
    private var pixels = IntArray(0)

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
        processedPixels += width.toLong() * height
        return target
    }
}

/** El dibujo de texto anterior a la optimización (sin caché de diseños ni cálculo de límites). */
internal object ReferenceTextPainter {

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
            if (visible < spec.content.length) canvas.clipPath(revealedArea(layout, visible, outer))
            val frame = KaraokeFrame.at(spec, layout, clipTimeUs, sizePx)
            frame?.drawBox(canvas)
            val replaced = frame?.takeIf { it.scale > 1f }
            if (replaced != null) {
                canvas.save()
                canvas.clipOutRect(replaced.clipBounds)
            }
            if (spec.strokeWidth > 0f) layout(spec.content, strokePaint(spec, sizePx), textWidth, alignment).draw(canvas)
            layout.draw(canvas)
            if (replaced != null) canvas.restore()
            if (frame != null) drawKaraoke(canvas, spec, frame, sizePx, textWidth, alignment)
        }
        canvas.restore()
        canvas.restore()
    }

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

    private fun drawKaraoke(
        canvas: Canvas,
        spec: TextSpec,
        frame: KaraokeFrame,
        sizePx: Float,
        textWidth: Int,
        alignment: Layout.Alignment,
    ) {
        val highlight = paint(spec, sizePx).apply {
            color = frame.karaoke.highlightColor
            clearShadowLayer()
        }
        frame.earlier?.let { earlier ->
            canvas.save()
            canvas.clipPath(earlier)
            layout(spec.content, highlight, textWidth, alignment).draw(canvas)
            canvas.restore()
        }
        canvas.save()
        if (frame.scale > 1f) {
            canvas.scale(frame.scale, frame.scale, frame.bounds.centerX(), frame.bounds.centerY())
            canvas.clipRect(frame.clipBounds)
            if (spec.strokeWidth > 0f) layout(spec.content, strokePaint(spec, sizePx), textWidth, alignment).draw(canvas)
        } else {
            canvas.clipPath(frame.active)
        }
        layout(spec.content, highlight, textWidth, alignment).draw(canvas)
        canvas.restore()
    }

    private class KaraokeFrame(
        val karaoke: Karaoke,
        val active: Path,
        val earlier: Path?,
        val bounds: RectF,
        val clipBounds: RectF,
        private val sizePx: Float,
    ) {
        val scale: Float get() = karaoke.highlightScale

        fun drawBox(canvas: Canvas) {
            if (Color.alpha(karaoke.highlightBackground) == 0) return
            val pad = sizePx * 0.12f
            val box = RectF(bounds)
            val grow = scale - 1f
            box.inset(-(bounds.width() * grow / 2f + pad), -(bounds.height() * grow / 2f + pad * 0.5f))
            canvas.drawRoundRect(box, pad, pad, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = karaoke.highlightBackground })
        }

        companion object {
            fun at(spec: TextSpec, layout: StaticLayout, clipTimeUs: Long, sizePx: Float): KaraokeFrame? {
                val karaoke = spec.karaoke ?: return null
                val ranges = karaoke.highlightedRanges(clipTimeUs, spec.content.length)
                if (ranges.isEmpty()) return null
                fun area(list: List<IntRange>) = Path().also { path ->
                    val piece = Path()
                    for (range in list) {
                        piece.reset()
                        layout.getSelectionPath(range.first, range.last + 1, piece)
                        path.addPath(piece)
                    }
                }
                val active = area(ranges.takeLast(1))
                val bounds = RectF().also { active.computeBounds(it, true) }
                val stroke = spec.strokeWidth * sizePx / 2f
                val clipBounds = RectF(bounds).apply { inset(-stroke - sizePx * 0.05f, -stroke) }
                val earlier = ranges.dropLast(1).takeIf { it.isNotEmpty() }?.let(::area)
                return KaraokeFrame(karaoke, active, earlier, bounds, clipBounds, sizePx)
            }
        }
    }

    private fun strokePaint(spec: TextSpec, sizePx: Float) = paint(spec, sizePx).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeWidth = spec.strokeWidth * sizePx
        color = spec.strokeColor
        clearShadowLayer()
    }

    private fun paint(spec: TextSpec, sizePx: Float) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sizePx
        color = spec.color
        typeface = SystemTypefaces.resolve(spec.font, spec.bold, spec.italic)
        if (spec.shadow) setShadowLayer(sizePx * 0.08f, 0f, sizePx * 0.05f, Color.argb(160, 0, 0, 0))
    }

    private fun layout(text: String, paint: TextPaint, width: Int, alignment: Layout.Alignment): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(alignment)
            .setIncludePad(false)
            .build()
}
