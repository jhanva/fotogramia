package dev.fotogramia.engine.rendering

import android.content.Context
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import dev.fotogramia.engine.model.ClipKey
import dev.fotogramia.engine.model.ClipMask
import dev.fotogramia.engine.model.MaskShape

/**
 * Máscara geométrica y clave de color de un clip (ADR-0014), aplicadas sobre el medio antes de
 * ajustarlo al lienzo. Versión GLSL de [MatteMath].
 */
@UnstableApi
class MatteEffect(private val mask: ClipMask?, private val key: ClipKey?) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(useHdr)

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = mask == null && key == null

    private inner class Program(useHdr: Boolean) : TimedShaderProgram(FRAGMENT, useHdr) {
        private var aspect = 1f

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            aspect = inputWidth.toFloat() / inputHeight
            return super.configure(inputWidth, inputHeight)
        }

        override fun updateUniforms(presentationTimeUs: Long) {
            glProgram.setFloatUniform("uAspect", aspect)
            val m = mask
            glProgram.setFloatUniform("uMaskShape", if (m == null) -1f else m.shape.ordinal.toFloat())
            if (m != null) {
                glProgram.setFloatsUniform("uMaskCenter", floatArrayOf(m.centerX, m.centerY))
                glProgram.setFloatsUniform("uMaskHalf", floatArrayOf(m.width * aspect / 2f, m.height / 2f))
                glProgram.setFloatUniform("uMaskAngle", Math.toRadians(m.rotationDegrees.toDouble()).toFloat())
                glProgram.setFloatUniform("uMaskFeather", maxOf(m.feather * minOf(aspect, 1f), 1e-4f))
                glProgram.setFloatUniform("uMaskInverted", if (m.inverted) 1f else 0f)
            } else {
                glProgram.setFloatsUniform("uMaskCenter", floatArrayOf(0.5f, 0.5f))
                glProgram.setFloatsUniform("uMaskHalf", floatArrayOf(1f, 1f))
                glProgram.setFloatUniform("uMaskAngle", 0f)
                glProgram.setFloatUniform("uMaskFeather", 1e-4f)
                glProgram.setFloatUniform("uMaskInverted", 0f)
            }
            when (val k = key) {
                is ClipKey.Chroma -> {
                    glProgram.setFloatUniform("uKeyMode", 1f)
                    glProgram.setFloatsUniform(
                        "uKeyColor",
                        floatArrayOf(((k.color shr 16) and 0xFF) / 255f, ((k.color shr 8) and 0xFF) / 255f, (k.color and 0xFF) / 255f),
                    )
                    glProgram.setFloatUniform("uKeyA", k.similarity)
                    glProgram.setFloatUniform("uKeyB", maxOf(k.smoothness, 1e-4f))
                    glProgram.setFloatUniform("uKeyC", k.spill)
                }
                is ClipKey.Luma -> {
                    glProgram.setFloatUniform("uKeyMode", if (k.keepDark) 3f else 2f)
                    glProgram.setFloatsUniform("uKeyColor", floatArrayOf(0f, 0f, 0f))
                    glProgram.setFloatUniform("uKeyA", k.threshold)
                    glProgram.setFloatUniform("uKeyB", maxOf(k.smoothness, 1e-4f))
                    glProgram.setFloatUniform("uKeyC", 0f)
                }
                null -> {
                    glProgram.setFloatUniform("uKeyMode", 0f)
                    glProgram.setFloatsUniform("uKeyColor", floatArrayOf(0f, 0f, 0f))
                    glProgram.setFloatUniform("uKeyA", 0f)
                    glProgram.setFloatUniform("uKeyB", 1f)
                    glProgram.setFloatUniform("uKeyC", 0f)
                }
            }
        }
    }

    private companion object {
        val FRAGMENT = """
            precision highp float;
            uniform sampler2D uTexSampler;
            uniform float uAspect;
            uniform float uMaskShape;
            uniform vec2 uMaskCenter;
            uniform vec2 uMaskHalf;
            uniform float uMaskAngle;
            uniform float uMaskFeather;
            uniform float uMaskInverted;
            uniform float uKeyMode;
            uniform vec3 uKeyColor;
            uniform float uKeyA;
            uniform float uKeyB;
            uniform float uKeyC;
            varying vec2 vTexCoord;

            const float SPILL_RANGE = ${MatteMath.SPILL_RANGE};

            vec2 cbcr(vec3 c) {
                return vec2(-0.168736 * c.r - 0.331264 * c.g + 0.5 * c.b, 0.5 * c.r - 0.418688 * c.g - 0.081312 * c.b);
            }

            float maskAlpha(vec2 uv) {
                if (uMaskShape < -0.5) return 1.0;
                vec2 d = vec2((uv.x - uMaskCenter.x) * uAspect, uv.y - uMaskCenter.y);
                float c = cos(uMaskAngle);
                float s = sin(uMaskAngle);
                vec2 l = vec2(d.x * c - d.y * s, d.x * s + d.y * c);
                float dist;
                if (uMaskShape < ${MaskShape.RECTANGLE.ordinal}.5) {
                    vec2 q = abs(l) - uMaskHalf;
                    dist = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0);
                } else if (uMaskShape < ${MaskShape.ELLIPSE.ordinal}.5) {
                    dist = (length(l / uMaskHalf) - 1.0) * min(uMaskHalf.x, uMaskHalf.y);
                } else {
                    dist = l.y;
                }
                float a = 1.0 - smoothstep(-uMaskFeather * 0.5, uMaskFeather * 0.5, dist);
                return uMaskInverted > 0.5 ? 1.0 - a : a;
            }

            void main() {
                vec4 color = texture2D(uTexSampler, vTexCoord);
                vec2 uv = vec2(vTexCoord.x, 1.0 - vTexCoord.y);
                float alpha = maskAlpha(uv);
                vec3 rgb = color.rgb;
                if (uKeyMode > 0.5 && uKeyMode < 1.5) {
                    float d = distance(cbcr(rgb), cbcr(uKeyColor));
                    alpha *= smoothstep(uKeyA, uKeyA + uKeyB, d);
                    float spill = uKeyC * (1.0 - smoothstep(uKeyA, uKeyA + SPILL_RANGE, d));
                    rgb = mix(rgb, vec3(dot(rgb, vec3(0.299, 0.587, 0.114))), spill);
                } else if (uKeyMode > 1.5) {
                    float y = dot(rgb, vec3(0.299, 0.587, 0.114));
                    float kept = smoothstep(uKeyA, uKeyA + uKeyB, y);
                    alpha *= uKeyMode > 2.5 ? 1.0 - kept : kept;
                }
                gl_FragColor = vec4(rgb, color.a * alpha);
            }
        """
    }
}
