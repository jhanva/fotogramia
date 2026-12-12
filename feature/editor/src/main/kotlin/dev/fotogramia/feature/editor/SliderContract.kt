package dev.fotogramia.feature.editor

/**
 * Contrato común de los deslizadores de parámetros (Fase 6, bloque F; ADR-0023), al estilo de los
 * editores de foto profesionales:
 * - arrastrar mueve el valor de forma relativa, sin saltar al punto tocado;
 * - un toque a un lado del pulgar avanza un paso fino hacia ese lado;
 * - un doble toque vuelve al valor neutro.
 */
object SliderContract {

    /** Pasos finos en todo el rango. */
    const val FINE_STEPS = 100

    /** Valor tras arrastrar [dx] px sobre una pista de [widthPx] px, partiendo de [start]. */
    fun drag(start: Float, dx: Float, widthPx: Float, range: ClosedFloatingPointRange<Float>): Float {
        if (widthPx <= 0f) return start
        val span = range.endInclusive - range.start
        return (start + dx / widthPx * span).coerceIn(range.start, range.endInclusive)
    }

    /** Valor tras un toque: un paso fino hacia arriba si [up], hacia abajo si no. */
    fun step(value: Float, up: Boolean, range: ClosedFloatingPointRange<Float>, steps: Int = FINE_STEPS): Float {
        val delta = (range.endInclusive - range.start) / steps
        return (value + if (up) delta else -delta).coerceIn(range.start, range.endInclusive)
    }

    /** Posición x del pulgar para [value] en una pista de [widthPx] px. */
    fun thumbX(value: Float, widthPx: Float, range: ClosedFloatingPointRange<Float>): Float {
        val span = range.endInclusive - range.start
        if (span <= 0f) return 0f
        return (value.coerceIn(range.start, range.endInclusive) - range.start) / span * widthPx
    }
}
