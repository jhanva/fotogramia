package dev.fotogramia.engine.timeline

import androidx.media3.common.OverlaySettings
import androidx.media3.common.VideoCompositorSettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.StaticOverlaySettings

/** Carril de video de una composición: qué pista reparte y si es el carril superior o inferior. */
class VideoLane(val layout: LaneLayout, val lane: Lane)

/**
 * Compositor de capas (ADR-0013): la entrada 0 se dibuja encima. Cada carril es transparente en
 * sus huecos (si no, su relleno negro taparía las capas de debajo) y el superior de una pista con
 * transiciones sigue la rampa de los fundidos. La salida siempre tiene el tamaño del lienzo.
 */
@UnstableApi
class LayerCompositorSettings(
    private val canvasWidth: Int,
    private val canvasHeight: Int,
    private val lanes: List<VideoLane>,
) : VideoCompositorSettings {

    override fun getOutputSize(inputSizes: List<Size>): Size = Size(canvasWidth, canvasHeight)

    override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings {
        val lane = lanes.getOrNull(inputId) ?: return OPAQUE
        val alpha = lane.layout.laneAlphaAt(lane.lane, presentationTimeUs)
        return if (alpha >= 1f) OPAQUE else StaticOverlaySettings.Builder().setAlphaScale(alpha).build()
    }

    private companion object {
        val OPAQUE: OverlaySettings = StaticOverlaySettings.Builder().build()
    }
}
