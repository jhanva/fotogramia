package dev.fotogramia.engine.rendering

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.Karaoke
import dev.fotogramia.engine.model.TextAlignment
import dev.fotogramia.engine.model.TextMotion
import dev.fotogramia.engine.model.TextSpec
import java.util.Arrays
import kotlin.math.ceil
import kotlin.math.floor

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
 *
 * Media3 sube el bitmap a la GPU cuando cambia su instancia o su `generationId`, así que el coste
 * por cuadro depende de cuánto se toca el bitmap:
 *  - Si el estado de ninguna capa cambió respecto al cuadro anterior (texto fijo, entre
 *    animaciones, entre palabras karaoke) se devuelve el mismo bitmap sin tocarlo: ni se limpia,
 *    ni se redibuja, ni se convierte, ni se vuelve a subir.
 *  - Si cambió, solo se limpia, dibuja y convierte la región que ocupan las capas que cambiaron
 *    y las que se solapan con ellas (ver [TextRepaintPlanner]), no el cuadro entero.
 *  - Los diseños de texto (`StaticLayout`) se conservan mientras la capa está activa.
 *
 * El resultado es idéntico píxel a píxel al de limpiar y dibujar todo el cuadro cada vez.
 */
@UnstableApi
class TextLayerOverlay(private val layers: List<TextLayer>) : BitmapOverlay() {

    @Volatile private var canvasWidth = 0
    @Volatile private var canvasHeight = 0

    /** Lienzo donde dibuja `android.graphics`, con alfa premultiplicado. */
    private var drawn: Bitmap? = null
    private var canvas: Canvas? = null

    /**
     * El shader de superposiciones de Media3 mezcla con alfa sin premultiplicar
     * (`rgb * a + video * (1 - a)`), pero un `Canvas` de Android dibuja premultiplicado: sin
     * convertirlo, todo lo semitransparente (fundidos, opacidad, bordes suavizados, sombra) sale
     * oscurecido. `getPixels` devuelve los colores sin premultiplicar y se copian a este bitmap, que
     * los guarda así, que es lo que `GLUtils.texImage2D` sube a la textura.
     */
    private var straight: Bitmap? = null
    private var pixels = IntArray(0)

    private val planner = TextRepaintPlanner(layers.size)
    private val states = arrayOfNulls<TextLayerState>(layers.size)
    private val placements = arrayOfNulls<TextPlacement>(layers.size)
    private val caches = arrayOfNulls<TextLayoutCache>(layers.size)

    internal val stats = TextOverlayStats()

    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        canvasWidth = videoSize.width
        canvasHeight = videoSize.height
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val width = canvasWidth
        val height = canvasHeight
        check(width > 0 && height > 0) { "El overlay de texto se usó sin configurar el tamaño del cuadro" }
        ensureBuffers(width, height)
        placements.fill(null)
        for (index in layers.indices) {
            val layer = layers[index]
            if (presentationTimeUs < layer.startPtsUs || presentationTimeUs >= layer.endPtsUs) {
                states[index] = null
                caches[index] = null
            } else {
                states[index] = TextLayerState.at(layer.spec, layer.transform, presentationTimeUs - layer.startPtsUs, layer.durationUs)
            }
        }
        when (val plan = planner.plan(states) { index -> placementOf(index, width, height)?.bounds }) {
            RepaintPlan.Unchanged -> stats.onUnchanged()
            is RepaintPlan.Redraw -> redraw(plan, width, height)
        }
        return checkNotNull(straight)
    }

    private fun cacheOf(index: Int): TextLayoutCache =
        caches[index] ?: TextLayoutCache(layers[index].spec).also { caches[index] = it }

    private fun placementOf(index: Int, width: Int, height: Int): TextPlacement? {
        placements[index]?.let { return it }
        val layer = layers[index]
        val state = states[index] ?: return null
        return TextPainter.place(width, height, layer.spec, layer.transform, state, cacheOf(index))?.also { placements[index] = it }
    }

    private fun redraw(plan: RepaintPlan.Redraw, width: Int, height: Int) {
        val canvas = checkNotNull(canvas)
        val region = plan.region
        canvas.save()
        canvas.clipRect(region.left, region.top, region.right, region.bottom)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        for (index in plan.layers) {
            val placement = placementOf(index, width, height) ?: continue
            TextPainter.render(canvas, layers[index].spec, placement, cacheOf(index))
        }
        canvas.restore()

        val count = region.width * region.height
        if (pixels.size < count) pixels = IntArray(count)
        if (plan.layers.isEmpty()) {
            // Solo se borró: no hace falta leer el lienzo para saber que está vacío.
            Arrays.fill(pixels, 0, count, 0)
        } else {
            checkNotNull(drawn).getPixels(pixels, 0, region.width, region.left, region.top, region.width, region.height)
        }
        checkNotNull(straight).setPixels(pixels, 0, region.width, region.left, region.top, region.width, region.height)
        stats.onRedraw(region, plan.layers.size)
    }

    private fun ensureBuffers(width: Int, height: Int) {
        val current = drawn
        if (current != null && straight != null && current.width == width && current.height == height) return
        current?.recycle()
        straight?.recycle()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        drawn = bitmap
        canvas = Canvas(bitmap)
        straight = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { isPremultiplied = false }
        planner.reset()
        stats.onReallocation()
    }

    override fun release() {
        super.release()
        canvas = null
        drawn?.recycle()
        drawn = null
        straight?.recycle()
        straight = null
        pixels = IntArray(0)
        planner.reset()
        caches.fill(null)
    }
}

/** Dónde y cómo cae un clip de texto en un lienzo: lo que hace falta para dibujarlo y para saber qué píxeles toca. */
internal class TextPlacement(
    val state: TextLayerState,
    val sizePx: Float,
    val textWidth: Int,
    val alignment: Layout.Alignment,
    val layout: StaticLayout,
    val flipHorizontal: Boolean,
    val flipVertical: Boolean,
    /** Píxeles que puede tocar el dibujo, dentro del lienzo; `null` si cae entero fuera. */
    val bounds: PixelBounds?,
)

/**
 * Diseños y pinceles de un clip de texto que no cambian de un cuadro al siguiente. El diseño solo
 * se rehace si cambia el tamaño de letra o el ancho disponible. Se descarta al terminar el clip.
 */
internal class TextLayoutCache(private val spec: TextSpec) {
    private var naturalSize = Float.NaN
    private var natural = 1
    private var layoutSize = Float.NaN
    private var layoutWidth = -1
    private var fill: StaticLayout? = null
    private var stroke: StaticLayout? = null
    private var highlight: StaticLayout? = null
    private var karaokeRanges: List<IntRange>? = null
    private var karaokeFrame: TextPainter.KaraokeFrame? = null

    val backgroundPaint: Paint by lazy { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = spec.backgroundColor } }

    /** Ancho del renglón más largo con el tamaño [sizePx], sin limitar al ancho del lienzo. */
    fun naturalWidth(sizePx: Float): Int {
        if (sizePx != naturalSize) {
            val paint = TextPainter.paint(spec, sizePx)
            natural = ceil(spec.content.lines().maxOf { paint.measureText(it) }).toInt()
            naturalSize = sizePx
        }
        return natural
    }

    fun fill(sizePx: Float, width: Int, alignment: Layout.Alignment): StaticLayout {
        if (sizePx != layoutSize || width != layoutWidth) {
            fill = TextPainter.layout(spec.content, TextPainter.paint(spec, sizePx), width, alignment)
            stroke = null
            highlight = null
            karaokeRanges = null
            karaokeFrame = null
            layoutSize = sizePx
            layoutWidth = width
        }
        return checkNotNull(fill)
    }

    fun stroke(sizePx: Float, width: Int, alignment: Layout.Alignment): StaticLayout =
        stroke ?: TextPainter.layout(spec.content, TextPainter.strokePaint(spec, sizePx), width, alignment).also { stroke = it }

    fun highlight(sizePx: Float, width: Int, alignment: Layout.Alignment): StaticLayout =
        highlight ?: TextPainter.layout(spec.content, TextPainter.highlightPaint(spec, sizePx), width, alignment).also { highlight = it }

    /** Zonas del karaoke para [ranges] sobre [layout]; se rehacen solo cuando cambia la palabra activa. */
    fun karaoke(layout: StaticLayout, ranges: List<IntRange>, sizePx: Float): TextPainter.KaraokeFrame? {
        if (ranges.isEmpty()) return null
        if (karaokeRanges != ranges) {
            karaokeFrame = TextPainter.KaraokeFrame.at(spec, layout, ranges, sizePx)
            karaokeRanges = ranges
        }
        return karaokeFrame
    }
}

/** Dibujo compartido por el export y las vistas previas de la UI, para que coincidan. */
object TextPainter {

    /**
     * Dibuja [spec] con la transformación del clip y su animación (ADR-0019) en el tiempo de clip
     * [clipTimeUs] de un clip de [durationUs].
     */
    fun draw(canvas: Canvas, spec: TextSpec, transform: ClipTransform, clipTimeUs: Long, durationUs: Long = Long.MAX_VALUE) {
        val state = TextLayerState.at(spec, transform, clipTimeUs, durationUs)
        val cache = TextLayoutCache(spec)
        val placement = place(canvas.width, canvas.height, spec, transform, state, cache) ?: return
        render(canvas, spec, placement, cache)
    }

    /**
     * Calcula la colocación de [spec] en un lienzo de [width] por [height] para [state], o `null` si
     * no se ve (texto en blanco o sin opacidad).
     */
    internal fun place(
        width: Int,
        height: Int,
        spec: TextSpec,
        transform: ClipTransform,
        state: TextLayerState,
        cache: TextLayoutCache,
    ): TextPlacement? {
        if (spec.content.isBlank()) return null
        if (state.opacity <= 0f) return null
        val widthPx = width.toFloat()
        val heightPx = height.toFloat()
        val sizePx = spec.sizeFraction * heightPx
        val maxWidth = (widthPx * 0.9f / state.scale.coerceAtLeast(0.1f)).toInt().coerceAtLeast(1)
        val textWidth = cache.naturalWidth(sizePx).coerceIn(1, maxWidth)
        val alignment = when (spec.align) {
            TextAlignment.START -> Layout.Alignment.ALIGN_NORMAL
            TextAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlignment.END -> Layout.Alignment.ALIGN_OPPOSITE
        }
        val layout = cache.fill(sizePx, textWidth, alignment)
        val motion = state.motion

        // Todo el dibujo del clip queda dentro de `outer` (lo recorta su capa), así que su caja
        // transformada acota los píxeles tocados; un píxel de margen cubre el suavizado de bordes.
        val layoutWidth = layout.width.toFloat()
        val layoutHeight = layout.height.toFloat()
        val scale = state.scale * motion.scale
        val matrix = Matrix().apply {
            postTranslate(-layoutWidth / 2f, -layoutHeight / 2f)
            postScale(if (transform.flipHorizontal) -scale else scale, if (transform.flipVertical) -scale else scale)
            postRotate(-state.rotationDegrees)
            postTranslate(
                widthPx / 2f + (state.offsetX + motion.dx) * widthPx,
                heightPx / 2f - (state.offsetY + motion.dy) * heightPx,
            )
        }
        val box = RectF(-sizePx, -sizePx, layoutWidth + sizePx, layoutHeight + sizePx)
        matrix.mapRect(box)
        val bounds = if (box.left.isFinite() && box.top.isFinite() && box.right.isFinite() && box.bottom.isFinite()) {
            PixelBounds(
                floor(box.left).toInt() - 1,
                floor(box.top).toInt() - 1,
                ceil(box.right).toInt() + 1,
                ceil(box.bottom).toInt() + 1,
            ).clippedTo(width, height)
        } else {
            PixelBounds(0, 0, width, height)
        }
        return TextPlacement(state, sizePx, textWidth, alignment, layout, transform.flipHorizontal, transform.flipVertical, bounds)
    }

    /** Dibuja una colocación ya calculada por [place]. */
    internal fun render(canvas: Canvas, spec: TextSpec, placement: TextPlacement, cache: TextLayoutCache) {
        val state = placement.state
        val motion = state.motion
        val layout = placement.layout
        val sizePx = placement.sizePx
        val textWidth = placement.textWidth
        val alignment = placement.alignment
        val width = canvas.width.toFloat()
        val height = canvas.height.toFloat()
        val visible = TextMotion.visibleChars(spec.content, motion.reveal, motion.byWords)

        canvas.save()
        canvas.translate(
            width / 2f + (state.offsetX + motion.dx) * width,
            height / 2f - (state.offsetY + motion.dy) * height,
        )
        canvas.rotate(-state.rotationDegrees)
        val scale = state.scale * motion.scale
        canvas.scale(if (placement.flipHorizontal) -scale else scale, if (placement.flipVertical) -scale else scale)
        canvas.translate(-layout.width / 2f, -layout.height / 2f)
        val bounds = RectF(0f, 0f, layout.width.toFloat(), layout.height.toFloat())
        val outer = RectF(bounds).apply { inset(-sizePx, -sizePx) }
        canvas.saveLayerAlpha(outer, (state.opacity * 255).toInt())
        if (motion.wipe < 1f) canvas.clipRect(outer.left, outer.top, outer.left + outer.width() * motion.wipe, outer.bottom)
        if (Color.alpha(spec.backgroundColor) > 0) {
            val pad = sizePx * 0.25f
            canvas.drawRoundRect(RectF(bounds).apply { inset(-pad, -pad) }, pad, pad, cache.backgroundPaint)
        }
        if (visible > 0) {
            // Se dibuja siempre el texto entero recortado hasta lo revelado, para que cada letra
            // aparezca ya en su sitio final y la caja no cambie.
            if (visible < spec.content.length) canvas.clipPath(revealedArea(layout, visible, outer))
            val frame = cache.karaoke(layout, state.highlighted, sizePx)
            frame?.drawBox(canvas)
            // La palabra activa crecida se dibuja aparte y entera: debajo no debe quedar la normal.
            val replaced = frame?.takeIf { it.scale > 1f }
            if (replaced != null) {
                canvas.save()
                canvas.clipOutRect(replaced.clipBounds)
            }
            if (spec.strokeWidth > 0f) cache.stroke(sizePx, textWidth, alignment).draw(canvas)
            layout.draw(canvas)
            if (replaced != null) canvas.restore()
            if (frame != null) drawKaraoke(canvas, spec, frame, sizePx, textWidth, alignment, cache)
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
        cache: TextLayoutCache,
    ) {
        val highlight = cache.highlight(sizePx, textWidth, alignment)
        // Las palabras ya dichas (relleno) solo cambian de color.
        frame.earlier?.let { earlier ->
            canvas.save()
            canvas.clipPath(earlier)
            highlight.draw(canvas)
            canvas.restore()
        }
        canvas.save()
        if (frame.scale > 1f) {
            // Crece desde su centro: se recorta al rectángulo de la palabra con holgura para el contorno.
            canvas.scale(frame.scale, frame.scale, frame.bounds.centerX(), frame.bounds.centerY())
            canvas.clipRect(frame.clipBounds)
            if (spec.strokeWidth > 0f) cache.stroke(sizePx, textWidth, alignment).draw(canvas)
        } else {
            canvas.clipPath(frame.active)
        }
        highlight.draw(canvas)
        canvas.restore()
    }

    /**
     * Zonas del resaltado karaoke en un instante. [active] es la palabra que suena y [earlier] las
     * ya dichas cuando el estilo es de relleno; [bounds] es el rectángulo de la palabra activa y
     * [clipBounds] el mismo con holgura para el contorno y el tamaño extra.
     */
    internal class KaraokeFrame(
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
            fun at(spec: TextSpec, layout: StaticLayout, ranges: List<IntRange>, sizePx: Float): KaraokeFrame? {
                val karaoke = spec.karaoke ?: return null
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

    internal fun strokePaint(spec: TextSpec, sizePx: Float) = paint(spec, sizePx).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeWidth = spec.strokeWidth * sizePx
        color = spec.strokeColor
        clearShadowLayer()
    }

    /** Pincel del resaltado karaoke: el del texto con el color de resalte y sin sombra. */
    internal fun highlightPaint(spec: TextSpec, sizePx: Float) = paint(spec, sizePx).apply {
        color = checkNotNull(spec.karaoke).highlightColor
        clearShadowLayer()
    }

    internal fun paint(spec: TextSpec, sizePx: Float) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sizePx
        color = spec.color
        typeface = typeface(spec)
        if (spec.shadow) setShadowLayer(sizePx * 0.08f, 0f, sizePx * 0.05f, Color.argb(160, 0, 0, 0))
    }

    fun typeface(spec: TextSpec): Typeface = SystemTypefaces.resolve(spec.font, spec.bold, spec.italic)

    internal fun layout(text: String, paint: TextPaint, width: Int, alignment: Layout.Alignment): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(alignment)
            .setIncludePad(false)
            .build()
}
