package dev.fotogramia.engine.model

import kotlin.math.abs

/** Posición horizontal de la cara principal en el cuadro del tiempo de clip [clipTimeUs] (0 a 1, o `null` si no hay cara). */
data class FaceSample(val clipTimeUs: Long, val centerX: Float?)

/**
 * Reencuadre que sigue la cara al cambiar la proporción del lienzo (ADR-0022): el clip se amplía
 * hasta cubrir el lienzo y se desplaza para centrar la cara, con un movimiento suavizado.
 */
object FaceReframe {

    /** Movimientos de la cara menores que esto (en fracción del cuadro) no mueven el encuadre. */
    const val DEAD_ZONE = 0.04f

    /** Peso del cuadro nuevo en el suavizado exponencial (muestras a unos 5 por segundo). */
    const val SMOOTHING = 0.35f

    /** Error máximo, en fracción del lienzo, al quitar keyframes intermedios. */
    const val TOLERANCE = 0.004f

    /**
     * Escala para que un medio de [mediaWidth] x [mediaHeight], ajustado al lienzo, lo cubra entero;
     * y fracción del ancho del lienzo que ocupa entonces.
     */
    fun coverScale(mediaWidth: Int, mediaHeight: Int, canvas: Canvas): Pair<Float, Float> {
        val mediaAspect = mediaWidth.toFloat() / mediaHeight
        val canvasAspect = canvas.width.toFloat() / canvas.height
        val fitWidth = if (mediaAspect > canvasAspect) 1f else mediaAspect / canvasAspect
        val fitHeight = if (mediaAspect > canvasAspect) canvasAspect / mediaAspect else 1f
        val scale = maxOf(1f / fitWidth, 1f / fitHeight)
        return scale to fitWidth * scale
    }

    /**
     * Transformación de [clip] para [canvas] siguiendo [samples]. [mediaWidth] y [mediaHeight] son
     * las dimensiones de presentación del medio. Conserva rotación, opacidad, volteos y recorte.
     */
    fun transformFor(clip: Clip, mediaWidth: Int, mediaHeight: Int, canvas: Canvas, samples: List<FaceSample>): ClipTransform {
        val crop = clip.transform.crop
        val width = (mediaWidth * (crop.right - crop.left)).toInt().coerceAtLeast(1)
        val height = (mediaHeight * (crop.bottom - crop.top)).toInt().coerceAtLeast(1)
        val (scale, coveredWidth) = coverScale(width, height, canvas)
        val maxOffset = ((coveredWidth - 1f) / 2f).coerceAtLeast(0f)

        // Coordenadas de la cara dentro del recorte, y reflejadas si el clip se voltea.
        val local = samples.map { sample ->
            sample.copy(
                centerX = sample.centerX?.let { x ->
                    val inCrop = ((x - crop.left) / (crop.right - crop.left)).coerceIn(0f, 1f)
                    if (clip.transform.flipHorizontal) 1f - inCrop else inCrop
                },
            )
        }
        val path = smooth(local)
        val offsets = path.map { (time, x) -> time to (-(x - 0.5f) * coveredWidth).coerceIn(-maxOffset, maxOffset) }
        val keyframes = simplify(offsets).map { (time, value) -> Keyframe(time, value) }
        val offsetX = if (keyframes.size <= 1) AnimatedValue.of(keyframes.firstOrNull()?.value ?: 0f) else AnimatedValue(keyframes = keyframes)
        return clip.transform.copy(offsetX = offsetX, offsetY = AnimatedValue.of(0f), scale = AnimatedValue.of(scale))
    }

    /**
     * Rellena las muestras sin cara con la última conocida (o el centro), aplica una zona muerta y
     * un suavizado exponencial hacia delante y hacia atrás, que no retrasa el movimiento.
     */
    internal fun smooth(samples: List<FaceSample>): List<Pair<Long, Float>> {
        if (samples.isEmpty()) return emptyList()
        val sorted = samples.sortedBy { it.clipTimeUs }
        val firstKnown = sorted.firstNotNullOfOrNull { it.centerX } ?: 0.5f
        var last = firstKnown
        val filled = sorted.map { sample -> (sample.centerX ?: last).also { last = it } }

        var anchor = filled.first()
        val held = filled.map { x ->
            if (abs(x - anchor) > DEAD_ZONE) anchor = x
            anchor
        }
        val forward = FloatArray(held.size)
        held.forEachIndexed { i, x -> forward[i] = if (i == 0) x else forward[i - 1] + (x - forward[i - 1]) * SMOOTHING }
        val backward = FloatArray(held.size)
        for (i in held.indices.reversed()) {
            backward[i] = if (i == held.lastIndex) forward[i] else backward[i + 1] + (forward[i] - backward[i + 1]) * SMOOTHING
        }
        return sorted.mapIndexed { i, sample -> sample.clipTimeUs to backward[i] }
    }

    /** Quita los puntos que la interpolación lineal entre sus vecinos ya reproduce (Douglas-Peucker). */
    internal fun simplify(points: List<Pair<Long, Float>>): List<Pair<Long, Float>> {
        if (points.size <= 2) return collapseFlat(points.distinctBy { it.first })
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true
        fun recurse(from: Int, to: Int) {
            if (to - from < 2) return
            val (t0, v0) = points[from]
            val (t1, v1) = points[to]
            var worst = -1
            var worstError = TOLERANCE
            for (i in from + 1 until to) {
                val (t, v) = points[i]
                val expected = if (t1 == t0) v0 else v0 + (v1 - v0) * (t - t0).toFloat() / (t1 - t0)
                val error = abs(v - expected)
                if (error > worstError) {
                    worst = i
                    worstError = error
                }
            }
            if (worst >= 0) {
                keep[worst] = true
                recurse(from, worst)
                recurse(worst, to)
            }
        }
        recurse(0, points.lastIndex)
        val kept = points.filterIndexed { i, _ -> keep[i] }.distinctBy { it.first }
        return collapseFlat(kept)
    }

    /** Un recorrido plano queda en un solo valor. */
    private fun collapseFlat(points: List<Pair<Long, Float>>): List<Pair<Long, Float>> =
        if (points.size == 2 && abs(points[0].second - points[1].second) <= TOLERANCE) listOf(points[0]) else points

    /** Tiempos de clip a muestrear: cada [stepUs] y el último cuadro. */
    fun sampleTimes(clip: Clip, stepUs: Long = 200_000L): List<Long> {
        val duration = clip.timelineDurationUs
        val times = (0 until duration step stepUs).toMutableList()
        if (times.lastOrNull() != duration - 1) times += (duration - 1).coerceAtLeast(0)
        return times
    }
}
