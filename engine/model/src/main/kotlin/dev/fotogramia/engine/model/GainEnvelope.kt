package dev.fotogramia.engine.model

/**
 * Ganancia de un clip a lo largo de su duración: [volume] constante con rampas lineales de
 * entrada y de salida. Los tiempos son relativos al inicio del clip. La usan el compilador (export
 * y preview) y la forma de onda de la timeline.
 */
data class GainEnvelope(
    val volume: Float,
    val durationUs: Long,
    val fadeInUs: Long,
    val fadeOutUs: Long,
) {
    val isUnity: Boolean get() = volume == 1f && fadeInUs == 0L && fadeOutUs == 0L

    fun gainAt(clipTimeUs: Long): Float {
        var gain = volume
        if (fadeInUs > 0 && clipTimeUs < fadeInUs) gain *= (clipTimeUs.coerceAtLeast(0).toFloat() / fadeInUs)
        val untilEnd = durationUs - clipTimeUs
        if (fadeOutUs > 0 && untilEnd < fadeOutUs) gain *= (untilEnd.coerceAtLeast(0).toFloat() / fadeOutUs)
        return gain
    }

    companion object {
        fun of(clip: Clip) = GainEnvelope(clip.volume, clip.timelineDurationUs, clip.fadeInUs, clip.fadeOutUs)
    }
}
