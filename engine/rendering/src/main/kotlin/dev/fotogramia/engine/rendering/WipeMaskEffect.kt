package dev.fotogramia.engine.rendering

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import dev.fotogramia.engine.model.Interpolation

/**
 * Máscara de cortinilla de izquierda a derecha sobre el clip de la capa superior durante una
 * transición. Si [revealing] es verdadero el clip aparece desde la izquierda; si es falso
 * desaparece hacia la derecha dejando ver la capa inferior.
 *
 * Los tiempos están en la misma base que el tiempo de presentación que entrega Media3.
 */
@UnstableApi
class WipeMaskEffect(
    private val startPtsUs: Long,
    private val durationUs: Long,
    private val easing: Interpolation,
    private val revealing: Boolean,
) : GlEffect {

    init {
        require(durationUs > 0) { "La cortinilla debe durar más de cero" }
    }

    fun progressAt(presentationTimeUs: Long): Float {
        val linear = ((presentationTimeUs - startPtsUs).toFloat() / durationUs).coerceIn(0f, 1f)
        return easing.ease(linear)
    }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(useHdr)

    private inner class Program(useHdr: Boolean) : TimedShaderProgram(FRAGMENT, useHdr) {
        override fun updateUniforms(presentationTimeUs: Long) {
            glProgram.setFloatUniform("uProgress", progressAt(presentationTimeUs))
            glProgram.setFloatUniform("uRevealing", if (revealing) 1f else 0f)
        }
    }

    private companion object {
        const val FRAGMENT = """
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform float uProgress;
            uniform float uRevealing;
            varying vec2 vTexCoord;
            void main() {
                vec4 color = texture2D(uTexSampler, vTexCoord);
                float inside = step(vTexCoord.x, uProgress);
                float visible = mix(1.0 - inside, inside, uRevealing);
                gl_FragColor = vec4(color.rgb, color.a * visible);
            }
        """
    }
}
