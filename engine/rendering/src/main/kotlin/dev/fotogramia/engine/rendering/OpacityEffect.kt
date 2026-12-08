package dev.fotogramia.engine.rendering

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import dev.fotogramia.engine.model.AnimatedValue

/** Multiplica el alfa del clip; el compositor lo mezcla con las capas de debajo. */
@UnstableApi
class OpacityEffect(
    private val opacity: AnimatedValue,
    private val clipPtsStartUs: Long,
) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(useHdr)

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = !opacity.isAnimated && opacity.constant >= 1f

    private inner class Program(useHdr: Boolean) : TimedShaderProgram(FRAGMENT, useHdr) {
        override fun updateUniforms(presentationTimeUs: Long) {
            glProgram.setFloatUniform("uOpacity", opacity.valueAt(presentationTimeUs - clipPtsStartUs).coerceIn(0f, 1f))
        }
    }

    private companion object {
        const val FRAGMENT = """
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform float uOpacity;
            varying vec2 vTexCoord;
            void main() {
                vec4 color = texture2D(uTexSampler, vTexCoord);
                gl_FragColor = vec4(color.rgb, color.a * uOpacity);
            }
        """
    }
}
