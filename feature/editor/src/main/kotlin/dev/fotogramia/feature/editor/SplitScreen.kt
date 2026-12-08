package dev.fotogramia.feature.editor

import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.CropRect
import dev.fotogramia.engine.model.MediaRef

/**
 * Pantalla dividida: cada clip se recorta al centro con la proporción de medio lienzo, de modo que
 * al ajustarlo al lienzo ocupa justo su mitad, y se desplaza un cuarto de lienzo hacia su lado.
 */
object SplitScreen {

    /** Transformaciones de la primera mitad (izquierda o arriba) y de la segunda. */
    fun layout(canvas: Canvas, first: MediaRef?, second: MediaRef?): Pair<ClipTransform, ClipTransform> {
        val sideBySide = canvas.width >= canvas.height
        val halfAspect = if (sideBySide) canvas.width / 2f / canvas.height else canvas.width.toFloat() / (canvas.height / 2f)
        fun half(media: MediaRef?, sign: Float) = ClipTransform(
            crop = centerCrop(media, halfAspect),
            offsetX = AnimatedValue.of(if (sideBySide) 0.25f * sign else 0f),
            // En el modelo y va hacia arriba: la primera mitad (arriba) tiene desplazamiento positivo.
            offsetY = AnimatedValue.of(if (sideBySide) 0f else -0.25f * sign),
        )
        return half(first, -1f) to half(second, 1f)
    }

    /** Recorte centrado de la fuente con proporción [targetAspect] (ancho / alto). */
    fun centerCrop(media: MediaRef?, targetAspect: Float): CropRect {
        if (media == null || media.width <= 0 || media.height <= 0) return CropRect.FULL
        val sourceAspect = media.width.toFloat() / media.height
        return if (sourceAspect > targetAspect) {
            val w = (targetAspect / sourceAspect).coerceAtLeast(CropRect.MIN_SIZE)
            CropRect(left = (1 - w) / 2, right = (1 + w) / 2)
        } else {
            val h = (sourceAspect / targetAspect).coerceAtLeast(CropRect.MIN_SIZE)
            CropRect(top = (1 - h) / 2, bottom = (1 + h) / 2)
        }
    }
}
