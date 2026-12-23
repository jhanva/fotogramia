package dev.fotogramia.feature.editor

import dev.fotogramia.engine.model.FrameRates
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
    fun canvasReading(width: Int, height: Int, frameRateNum: Int, frameRateDen: Int): String =
        "${minOf(width, height)}p${fpsLabel(frameRateNum.toDouble() / frameRateDen.coerceAtLeast(1))}"

    /** "30", "29.97", "59.65": enteros sin decimales y el resto con dos. */
    fun fpsLabel(fps: Double): String = if (fps % 1.0 == 0.0) fps.toInt().toString() else String.format(Locale.ROOT, "%.2f", fps)

    /**
     * Línea bajo las frecuencias del panel de lienzo: lo que mide el primer video frente a lo que
     * fija el proyecto, y qué hará el export con la diferencia. [mediaFps] es `null` si ningún video
     * tiene frecuencia medida; [unmeasured] avisa de los videos importados antes de medirla.
     */
    fun frameRateNote(canvasFps: Double, mediaFps: Double?, unmeasured: Boolean): String {
        val project = "Proyecto a ${fpsLabel(canvasFps)} fps."
        if (mediaFps == null) {
            return if (unmeasured) {
                "$project No se conoce la frecuencia de los videos importados antes de esta versión: " +
                    "se limitan a ${fpsLabel(canvasFps)} fps. Elige Auto para medirla."
            } else {
                project
            }
        }
        val media = fpsLabel(mediaFps)
        return when {
            FrameRates.exceeds(mediaFps, canvasFps) -> "$project El video es de $media fps: se descartan cuadros para no pasar de ${fpsLabel(canvasFps)}."
            mediaFps < canvasFps * 0.98 -> "$project El video es de $media fps: no se inventan cuadros, sale a su frecuencia."
            else -> "$project El video es de $media fps: coincide."
        }
    }
}
