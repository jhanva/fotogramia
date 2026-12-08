package dev.fotogramia.engine.model

/**
 * Ganancia de un clip a lo largo de su duración: [volume] (animable, ADR-0018) con rampas
 * lineales de entrada y de salida. Los tiempos son relativos al inicio del clip. La usan el
 * compilador (export y preview) y la forma de onda de la timeline.
 */
data class GainEnvelope(
    val volume: AnimatedValue,
    val durationUs: Long,
    val fadeInUs: Long,
    val fadeOutUs: Long,
) {
    constructor(volume: Float, durationUs: Long, fadeInUs: Long, fadeOutUs: Long) :
        this(AnimatedValue.of(volume), durationUs, fadeInUs, fadeOutUs)

    val isUnity: Boolean get() = volume.isOne && fadeInUs == 0L && fadeOutUs == 0L

    fun gainAt(clipTimeUs: Long): Float {
        var gain = volume.valueAt(clipTimeUs)
        if (fadeInUs > 0 && clipTimeUs < fadeInUs) gain *= (clipTimeUs.coerceAtLeast(0).toFloat() / fadeInUs)
        val untilEnd = durationUs - clipTimeUs
        if (fadeOutUs > 0 && untilEnd < fadeOutUs) gain *= (untilEnd.coerceAtLeast(0).toFloat() / fadeOutUs)
        return gain
    }

    companion object {
        fun of(clip: Clip) = GainEnvelope(clip.volume, clip.timelineDurationUs, clip.fadeInUs, clip.fadeOutUs)
    }
}
