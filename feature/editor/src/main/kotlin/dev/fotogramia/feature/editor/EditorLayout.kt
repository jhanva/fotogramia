package dev.fotogramia.feature.editor

import java.util.Locale

/** Tamaño de la zona de la línea de tiempo frente a la vista previa (Fase 6 D). */
enum class TimelineSize { COMPACT, EXPANDED }

/**
 * Reparto vertical del editor, sin dependencias de Compose para poder probarlo. Las medidas van en
 * dp. En compacto la línea de tiempo muestra la pista principal y [COMPACT_LANES] carriles y el
 * resto se desplaza; ampliada muestra todos los que quepan sin bajar la vista previa de
 * [MIN_PREVIEW_SHARE] del alto del editor.
 */
object EditorLayout {
    const val COMPACT_LANES = 2
    const val MIN_PREVIEW_SHARE = 0.4f

    /** Arrastre mínimo, en dp, para cambiar de posición al soltar el divisor. */
    const val SNAP_THRESHOLD_DP = 24f

    /**
     * Alto de la zona de la línea de tiempo: el contenido entero si cabe en el tope de [size]; si
     * no, el tope (y se desplaza). [shared] es el alto que se reparten vista previa y línea de
     * tiempo. Con un panel abierto, [panelCapDp] manda sobre [size]: el panel toma el alto de la
     * línea de tiempo y no el de la vista previa.
     */
    fun regionHeight(contentDp: Float, compactCapDp: Float, sharedDp: Float, size: TimelineSize, panelCapDp: Float? = null): Float {
        val cap = panelCapDp ?: when (size) {
            TimelineSize.COMPACT -> compactCapDp
            TimelineSize.EXPANDED -> maxOf(compactCapDp, sharedDp * (1 - MIN_PREVIEW_SHARE))
        }
        return minOf(contentDp, cap)
    }

    /** El divisor solo aparece si hay algo que ampliar. */
    fun canExpand(contentDp: Float, compactCapDp: Float): Boolean = contentDp > compactCapDp + 0.5f

    /** Posición al soltar tras arrastrar [dragDp] (negativo hacia arriba, que amplía la línea de tiempo). */
    fun settle(current: TimelineSize, dragDp: Float): TimelineSize = when {
        dragDp <= -SNAP_THRESHOLD_DP -> TimelineSize.EXPANDED
        dragDp >= SNAP_THRESHOLD_DP -> TimelineSize.COMPACT
        else -> current
    }

    /** Lectura compacta del lienzo para la barra superior: "1080p30", "2160p29.97". */
    fun canvasReading(width: Int, height: Int, frameRateNum: Int, frameRateDen: Int): String {
        val fps = frameRateNum.toDouble() / frameRateDen.coerceAtLeast(1)
        val rate = if (fps % 1.0 == 0.0) fps.toInt().toString() else String.format(Locale.ROOT, "%.2f", fps)
        return "${minOf(width, height)}p$rate"
    }
}
