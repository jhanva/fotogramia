package dev.fotogramia.engine.rendering

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import kotlin.math.cos
import kotlin.math.sin

/**
 * Efecto de composición que pinta un color sólido o un degradado lineal donde las capas no cubren
 * el lienzo (alfa menor que 1) y deja la salida opaca. Los colores son ARGB; [angleDegrees] 0 va
 * de izquierda a derecha y 90 de abajo arriba.
 */
@UnstableApi
class BackgroundFillEffect(
    private val startColor: Int,
    private val endColor: Int = startColor,
    private val angleDegrees: Float = 0f,
) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(useHdr)

    private inner class Program(useHdr: Boolean) : TimedShaderProgram(FRAGMENT, useHdr) {
        override fun updateUniforms(presentationTimeUs: Long) {
            glProgram.setFloatsUniform("uStart", rgb(startColor))
            glProgram.setFloatsUniform("uEnd", rgb(endColor))
            val radians = Math.toRadians(angleDegrees.toDouble())
            glProgram.setFloatsUniform("uDirection", floatArrayOf(cos(radians).toFloat(), sin(radians).toFloat()))
        }
    }

    private fun rgb(color: Int) = floatArrayOf(
        ((color shr 16) and 0xFF) / 255f,
        ((color shr 8) and 0xFF) / 255f,
        (color and 0xFF) / 255f,
    )

    private companion object {
        /** La proyección de la coordenada sobre la dirección, llevada a 0..1, elige el color. */
        const val FRAGMENT = """
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform vec3 uStart;
            uniform vec3 uEnd;
            uniform vec2 uDirection;
            varying vec2 vTexCoord;
            void main() {
                vec4 color = texture2D(uTexSampler, vTexCoord);
                vec2 centered = vTexCoord - 0.5;
                float extent = 0.5 * (abs(uDirection.x) + abs(uDirection.y));
                float t = clamp(dot(centered, uDirection) / (2.0 * extent) + 0.5, 0.0, 1.0);
                vec3 background = mix(uStart, uEnd, t);
                gl_FragColor = vec4(mix(background, color.rgb, color.a), 1.0);
            }
        """
    }
}
