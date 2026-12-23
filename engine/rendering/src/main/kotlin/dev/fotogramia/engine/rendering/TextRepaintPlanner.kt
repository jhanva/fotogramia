package dev.fotogramia.engine.rendering

import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.TextFrame
import dev.fotogramia.engine.model.TextMotion
import dev.fotogramia.engine.model.TextSpec

/**
 * Todo lo que cambia el dibujo de un clip de texto en un instante (ADR-0019 y ADR-0022). Dos
 * estados iguales producen exactamente los mismos píxeles, así que `TextLayerOverlay` solo vuelve
 * a dibujar cuando el estado de alguna capa cambia. Es una función pura del modelo: se prueba en
 * la JVM sin tocar `android.graphics`.
 */
internal data class TextLayerState(
    val motion: TextFrame,
    val offsetX: Float,
    val offsetY: Float,
    val rotationDegrees: Float,
    /** Escala de la transformación del clip, sin la de la animación de texto. */
    val scale: Float,
    /** Opacidad final (transformación por animación), ya acotada a 0..1. */
    val opacity: Float,
    /** Rangos karaoke resaltados; vacío sin karaoke. */
    val highlighted: List<IntRange>,
) {
    companion object {
        /**
         * Estado de [spec] en el tiempo de clip [clipTimeUs] de un clip de [durationUs]. Con
         * `Long.MAX_VALUE` como duración no se aplican animaciones (vista previa de un estilo).
         */
        fun at(spec: TextSpec, transform: ClipTransform, clipTimeUs: Long, durationUs: Long): TextLayerState {
            val motion = if (durationUs == Long.MAX_VALUE) TextFrame.IDENTITY else TextMotion.at(spec, clipTimeUs, durationUs)
            return TextLayerState(
                motion = motion,
                offsetX = transform.offsetX.valueAt(clipTimeUs),
                offsetY = transform.offsetY.valueAt(clipTimeUs),
                rotationDegrees = transform.rotationDegrees.valueAt(clipTimeUs),
                scale = transform.scale.valueAt(clipTimeUs),
                opacity = (transform.opacity.valueAt(clipTimeUs) * motion.alpha).coerceIn(0f, 1f),
                highlighted = spec.karaoke?.highlightedRanges(clipTimeUs, spec.content.length).orEmpty(),
            )
        }
    }
}

/** Rectángulo de píxeles con el borde derecho e inferior excluidos. */
internal data class PixelBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val isEmpty: Boolean get() = right <= left || bottom <= top
    val area: Long get() = if (isEmpty) 0L else width.toLong() * height.toLong()

    fun union(other: PixelBounds) = PixelBounds(
        minOf(left, other.left),
        minOf(top, other.top),
        maxOf(right, other.right),
        maxOf(bottom, other.bottom),
    )

    fun intersects(other: PixelBounds) = left < other.right && other.left < right && top < other.bottom && other.top < bottom

    /** La parte de este rectángulo que cae dentro de un lienzo de [width] por [height], o `null` si no queda nada. */
    fun clippedTo(width: Int, height: Int): PixelBounds? =
        PixelBounds(maxOf(left, 0), maxOf(top, 0), minOf(right, width), minOf(bottom, height)).takeUnless { it.isEmpty }

    companion object {
        fun union(a: PixelBounds?, b: PixelBounds?): PixelBounds? = when {
            a == null -> b
            b == null -> a
            else -> a.union(b)
        }
    }
}

/** Qué hay que hacer con el bitmap de un cuadro. */
internal sealed interface RepaintPlan {
    /** Ninguna capa cambió: el bitmap anterior vale tal cual y no hay que limpiarlo ni subirlo de nuevo. */
    data object Unchanged : RepaintPlan

    /**
     * Limpiar [region], dibujar en ella las capas [layers] (índices en orden de dibujo, ya sin las
     * que no se ven) y convertir solo esa región. Fuera de [region] el bitmap sigue válido.
     */
    class Redraw(val region: PixelBounds, val layers: List<Int>) : RepaintPlan
}

/**
 * Decide, cuadro a cuadro, qué parte del bitmap del overlay de texto hay que rehacer. Recuerda el
 * estado y los límites con que se dibujó cada capa por última vez.
 *
 * Una capa que cambia obliga a limpiar sus límites anteriores y nuevos. Las capas que no cambian
 * pero se solapan con esa zona se dibujan de nuevo dentro de ella, en su mismo orden, para
 * conservar solapes y mezclas de alfa; las que no la tocan no se procesan.
 */
internal class TextRepaintPlanner(private val layerCount: Int) {

    private class Rendered(val state: TextLayerState, val bounds: PixelBounds?)

    private val rendered = arrayOfNulls<Rendered>(layerCount)
    private val changed = BooleanArray(layerCount)
    private val included = BooleanArray(layerCount)
    private val newBounds = arrayOfNulls<PixelBounds>(layerCount)

    /** Olvida lo dibujado: el bitmap se recreó y está vacío. */
    fun reset() {
        rendered.fill(null)
    }

    /**
     * [states] trae, por capa, su estado en este cuadro o `null` si no está activa. [boundsOf] da
     * los límites en píxeles de una capa visible, o `null` si no pinta nada; solo se llama para las
     * capas que cambiaron.
     */
    fun plan(states: Array<TextLayerState?>, boundsOf: (Int) -> PixelBounds?): RepaintPlan {
        require(states.size == layerCount) { "Número de capas distinto del previsto" }
        var region: PixelBounds? = null
        var anyChanged = false
        for (i in 0 until layerCount) {
            val old = rendered[i]
            val state = states[i]
            changed[i] = state != old?.state
            included[i] = false
            newBounds[i] = null
            if (!changed[i]) continue
            anyChanged = true
            val bounds = if (state == null) null else boundsOf(i)
            newBounds[i] = bounds
            region = PixelBounds.union(PixelBounds.union(region, old?.bounds), bounds)
            included[i] = true
        }
        if (!anyChanged) return RepaintPlan.Unchanged
        commit(states)
        // Sin píxeles de por medio (capas invisibles que siguen invisibles) no hay nada que rehacer.
        var area = region ?: return RepaintPlan.Unchanged
        // Cierre: toda capa que toque la zona, aunque no haya cambiado, entra a redibujarse.
        var grew = true
        while (grew) {
            grew = false
            for (i in 0 until layerCount) {
                if (included[i]) continue
                val bounds = rendered[i]?.bounds ?: continue
                if (bounds.intersects(area)) {
                    included[i] = true
                    area = area.union(bounds)
                    grew = true
                }
            }
        }
        val draw = (0 until layerCount).filter { included[it] && rendered[it]?.bounds != null }
        return RepaintPlan.Redraw(area, draw)
    }

    private fun commit(states: Array<TextLayerState?>) {
        for (i in 0 until layerCount) {
            if (!changed[i]) continue
            rendered[i] = states[i]?.let { Rendered(it, newBounds[i]) }
        }
    }
}

/**
 * Contadores del coste del overlay de texto, para medirlo en las pruebas: cuántos cuadros se
 * saltaron, cuántos se rehicieron y cuántos píxeles se limpiaron y convirtieron.
 */
internal class TextOverlayStats {
    var frames = 0
        private set
    var unchangedFrames = 0
        private set
    var redrawnFrames = 0
        private set
    var layersDrawn = 0
        private set
    var clearedPixels = 0L
        private set
    var convertedPixels = 0L
        private set
    var reallocations = 0
        private set

    fun onUnchanged() {
        frames++
        unchangedFrames++
    }

    fun onRedraw(region: PixelBounds, layers: Int) {
        frames++
        redrawnFrames++
        layersDrawn += layers
        clearedPixels += region.area
        convertedPixels += region.area
    }

    fun onReallocation() {
        reallocations++
    }
}
