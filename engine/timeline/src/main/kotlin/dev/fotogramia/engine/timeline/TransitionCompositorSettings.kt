package dev.fotogramia.engine.timeline

import androidx.media3.common.OverlaySettings
import androidx.media3.common.VideoCompositorSettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.StaticOverlaySettings

/**
 * Compositor de dos carriles: el carril 0 se dibuja encima con la opacidad que indique
 * [LaneLayout.topAlphaAt]; la salida siempre tiene el tamaño del lienzo.
 */
@UnstableApi
class TransitionCompositorSettings(
    private val canvasWidth: Int,
    private val canvasHeight: Int,
    private val layout: LaneLayout,
) : VideoCompositorSettings {

    private val opaque = StaticOverlaySettings.Builder().build()

    override fun getOutputSize(inputSizes: List<Size>): Size = Size(canvasWidth, canvasHeight)

    override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings {
        if (inputId != TOP_LANE) return opaque
        return StaticOverlaySettings.Builder()
            .setAlphaScale(layout.topAlphaAt(presentationTimeUs))
            .build()
    }

    companion object {
        const val TOP_LANE = 0
    }
}
