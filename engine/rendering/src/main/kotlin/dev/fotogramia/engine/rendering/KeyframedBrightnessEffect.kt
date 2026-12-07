package dev.fotogramia.engine.rendering

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import dev.fotogramia.engine.model.AnimatedValue

/**
 * Brillo aditivo animable. [amount] se evalúa en tiempo relativo del clip; [clipPtsStartUs] es
 * el tiempo de presentación que Media3 asigna al primer cuadro del clip.
 */
@UnstableApi
class KeyframedBrightnessEffect(
    private val amount: AnimatedValue,
    private val clipPtsStartUs: Long,
) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        Program(useHdr)

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean =
        !amount.isAnimated && amount.constant == 0f

    private inner class Program(useHdr: Boolean) : TimedShaderProgram(FRAGMENT, useHdr) {
        override fun updateUniforms(presentationTimeUs: Long) {
            glProgram.setFloatUniform("uAmount", amount.valueAt(presentationTimeUs - clipPtsStartUs))
        }
    }

    private companion object {
        const val FRAGMENT = """
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform float uAmount;
            varying vec2 vTexCoord;
            void main() {
                vec4 color = texture2D(uTexSampler, vTexCoord);
                gl_FragColor = vec4(clamp(color.rgb + uAmount, 0.0, 1.0), color.a);
            }
        """
    }
}
