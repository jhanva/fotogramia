package dev.fotogramia.engine.timeline

import androidx.media3.common.audio.GainProcessor
import androidx.media3.common.util.UnstableApi
import dev.fotogramia.engine.model.GainEnvelope

/**
 * Procesador de Media3 para una envolvente. `GainProcessor` cuenta las muestras desde el
 * `positionOffsetUs` del último vaciado, que en un `EditedMediaItem` recortado vale 0 al inicio
 * del clip (no el inicio en la fuente): la posición es directamente tiempo relativo del clip.
 * Medido en el S23 con `LayerExportTest.pistaDeAudioConVolumenYFundido`. [offsetUs] es el
 * inicio del ítem dentro del clip cuando el clip se reparte en cuerpo y cola (ADR-0014).
 */
@UnstableApi
fun GainEnvelope.toProcessor(offsetUs: Long = 0): GainProcessor = GainProcessor(object : GainProcessor.GainProvider {
    override fun getGainFactorAtSamplePosition(samplePosition: Long, sampleRate: Int): Float =
        gainAt(offsetUs + samplePosition * 1_000_000L / sampleRate)

    // Nunca es unidad: solo se crea el procesador cuando la envolvente cambia algo.
    override fun isUnityUntil(samplePosition: Long, sampleRate: Int): Long = samplePosition
})
