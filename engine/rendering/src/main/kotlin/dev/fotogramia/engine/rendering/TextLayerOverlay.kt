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
import dev.fotogramia.engine.model.Karaoke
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
            val frame = KaraokeFrame.at(spec, layout, clipTimeUs, sizePx)
            frame?.drawBox(canvas)
            // La palabra activa crecida se dibuja aparte y entera: debajo no debe quedar la normal.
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
     * activas, recortando a su zona del layout, para que coincidan letra a letra con el texto. La
     * palabra que suena puede además llevar caja (dibujada antes que el texto) y crecer.
     */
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
        // Las palabras ya dichas (relleno) solo cambian de color.
        frame.earlier?.let { earlier ->
            canvas.save()
            canvas.clipPath(earlier)
            layout(spec.content, highlight, textWidth, alignment).draw(canvas)
            canvas.restore()
        }
        canvas.save()
        if (frame.scale > 1f) {
            // Crece desde su centro: se recorta al rectángulo de la palabra con holgura para el contorno.
            canvas.scale(frame.scale, frame.scale, frame.bounds.centerX(), frame.bounds.centerY())
            canvas.clipRect(frame.clipBounds)
            if (spec.strokeWidth > 0f) layout(spec.content, strokePaint(spec, sizePx), textWidth, alignment).draw(canvas)
        } else {
            canvas.clipPath(frame.active)
        }
        layout(spec.content, highlight, textWidth, alignment).draw(canvas)
        canvas.restore()
    }

    /**
     * Zonas del resaltado karaoke en un instante. [active] es la palabra que suena y [earlier] las
     * ya dichas cuando el estilo es de relleno; [bounds] es el rectángulo de la palabra activa y
     * [clipBounds] el mismo con holgura para el contorno y el tamaño extra.
     */
    private class KaraokeFrame(
        val karaoke: Karaoke,
        val active: Path,
        val earlier: Path?,
        val bounds: RectF,
        val clipBounds: RectF,
        private val sizePx: Float,
    ) {
        val scale: Float get() = karaoke.highlightScale

        /** Caja de color tras la palabra activa, ya con el tamaño extra aplicado. */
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
