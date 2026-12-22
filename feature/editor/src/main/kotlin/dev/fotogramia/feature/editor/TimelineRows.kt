package dev.fotogramia.feature.editor

/**
 * Geometría vertical de las filas de la línea de tiempo (ADR-0027), sin dependencias de Compose
 * para poder probarla. Las filas van de arriba abajo en el orden visual de las pistas: la
 * principal ocupa [MAIN_HEIGHT_DP] y las demás [LANE_HEIGHT_DP]. Las medidas se expresan en dp;
 * [unit] las convierte a otra unidad (píxeles por dp) para dibujar y detectar toques.
 */
class TimelineRows(private val mainFlags: List<Boolean>, private val unit: Float = 1f) {

    val count: Int get() = mainFlags.size

    private val topsDp: List<Float>
    private val heightsDp: List<Float> = mainFlags.map { if (it) MAIN_HEIGHT_DP else LANE_HEIGHT_DP }

    init {
        var cursor = TOP_DP
        topsDp = heightsDp.map { height -> cursor.also { cursor += height + GAP_DP } }
    }

    fun top(index: Int): Float = topsDp[index] * unit
    fun height(index: Int): Float = heightsDp[index] * unit
    fun bottom(index: Int): Float = top(index) + height(index)
    fun center(index: Int): Float = top(index) + height(index) / 2

    /** Alto del contenido en la unidad elegida: nunca menos que [MIN_HEIGHT_DP]. */
    val contentHeight: Float get() = contentHeightDp * unit

    val contentHeightDp: Float
        get() = maxOf(MIN_HEIGHT_DP, (topsDp.lastOrNull()?.plus(heightsDp.last()) ?: TOP_DP) + BOTTOM_DP)

    /**
     * Fila que recibe un toque en [y]: la propia fila o, entre dos filas, la mitad de la
     * separación que le toca. Sobre la primera fila y bajo la última no hay fila.
     */
    fun indexAt(y: Float): Int? {
        if (mainFlags.isEmpty()) return null
        val half = GAP_DP * unit / 2
        if (y < top(0) || y > bottom(count - 1) + half) return null
        return (0 until count).firstOrNull { y <= bottom(it) + half }
    }

    companion object {
        /** Alto de la regla y del espacio sobre la primera fila, hasta la parte alta de la primera fila. */
        const val TOP_DP = 40f
        const val MAIN_HEIGHT_DP = 72f
        const val LANE_HEIGHT_DP = 34f
        const val GAP_DP = 6f
        const val BOTTOM_DP = 14f

        /** Alto mínimo de la timeline con solo la pista principal. */
        const val MIN_HEIGHT_DP = 136f

        /** Alto del contenido con la principal y [lanes] pistas más, en dp. */
        fun heightDp(lanes: Int): Float = TimelineRows(listOf(true) + List(lanes) { false }).contentHeightDp

        /**
         * Desplazamiento vertical para dejar a la vista la fila [index] en una zona de [regionPx] de
         * alto, o `null` si ya se ve entera con el desplazamiento [scrollPx]. [stickyTopPx] es el
         * alto de la regla fija arriba, que tapa lo que quede bajo ella.
         */
        fun scrollToReveal(rows: TimelineRows, index: Int, scrollPx: Int, regionPx: Float, stickyTopPx: Float): Int? {
            if (index !in 0 until rows.count) return null
            val rowTop = rows.top(index) - rows.unitGap()
            val rowBottom = rows.bottom(index) + rows.unitGap()
            val visibleTop = scrollPx + stickyTopPx
            val visibleBottom = scrollPx + regionPx
            return when {
                rowTop < visibleTop -> (rowTop - stickyTopPx).toInt().coerceAtLeast(0)
                rowBottom > visibleBottom -> (rowBottom - regionPx).toInt().coerceAtLeast(0)
                else -> null
            }
        }
    }

    private fun unitGap(): Float = GAP_DP * unit
}
