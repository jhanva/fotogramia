package dev.fotogramia.engine.rendering

import android.content.Context
import android.graphics.Color
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import dev.fotogramia.engine.model.Interpolation
import dev.fotogramia.engine.model.TransitionType

/**
 * Transición del catálogo sobre uno de los dos clips implicados (ADR-0014), en coordenadas del
 * lienzo. El entrante va en el carril superior y decide con su alfa qué se ve; el saliente, debajo,
 * solo se mueve o se pixela. Fuera de su ventana de tiempo devuelve el cuadro sin cambios. Es la
 * versión GLSL de [TransitionMath], que hace de referencia.
 *
 * Los tiempos están en la misma base que el tiempo de presentación que entrega Media3.
 */
@UnstableApi
class TransitionEffect(
    private val type: TransitionType,
    private val role: Role,
    private val startPtsUs: Long,
    private val durationUs: Long,
    private val easing: Interpolation,
) : GlEffect {

    init {
        require(durationUs > 0) { "La transición debe durar más de cero" }
        require(type != TransitionType.CROSSFADE) { "El fundido lo resuelve el compositor" }
    }

    enum class Role { INCOMING, OUTGOING }

    fun progressAt(presentationTimeUs: Long): Float {
        val linear = ((presentationTimeUs - startPtsUs).toFloat() / durationUs).coerceIn(0f, 1f)
        return easing.ease(linear)
    }

    private fun active(presentationTimeUs: Long): Boolean =
        presentationTimeUs >= startPtsUs && presentationTimeUs < startPtsUs + durationUs

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(useHdr)

    private inner class Program(useHdr: Boolean) : TimedShaderProgram(FRAGMENT, useHdr) {
        private var aspect = 1f

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            aspect = inputWidth.toFloat() / inputHeight
            return super.configure(inputWidth, inputHeight)
        }

        override fun updateUniforms(presentationTimeUs: Long) {
            val dip = TransitionMath.dipColor(type) ?: Color.BLACK
            glProgram.setFloatUniform("uActive", if (active(presentationTimeUs)) 1f else 0f)
            glProgram.setFloatUniform("uType", TransitionMath.code(type).toFloat())
            glProgram.setFloatUniform("uIncoming", if (role == Role.INCOMING) 1f else 0f)
            glProgram.setFloatUniform("uProgress", progressAt(presentationTimeUs))
            glProgram.setFloatUniform("uAspect", aspect)
            glProgram.setFloatsUniform("uDip", floatArrayOf(Color.red(dip) / 255f, Color.green(dip) / 255f, Color.blue(dip) / 255f))
        }
    }

    companion object {
        /** `true` si el saliente también necesita el efecto (empujes y pixelado). */
        fun affectsOutgoing(type: TransitionType): Boolean = TransitionMath.affectsOutgoing(type)

        private fun c(type: TransitionType) = "${TransitionMath.code(type)}.0"

        private val FRAGMENT = """
            precision highp float;
            uniform sampler2D uTexSampler;
            uniform float uActive;
            uniform float uType;
            uniform float uIncoming;
            uniform float uProgress;
            uniform float uAspect;
            uniform vec3 uDip;
            varying vec2 vTexCoord;

            const float EDGE = ${TransitionMath.EDGE};
            const float MAX_BLOCK = ${TransitionMath.MAX_BLOCK};
            const float BLINDS = ${TransitionMath.BLINDS};
            const float MIN_SCALE = ${TransitionMath.MIN_SCALE};
            const float ZOOM_OUT_START = ${TransitionMath.ZOOM_OUT_START};
            const float TAU = 6.28318530718;

            bool isType(float code) { return abs(uType - code) < 0.5; }

            float inside(vec2 s) {
                return step(0.0, s.x) * step(s.x, 1.0) * step(0.0, s.y) * step(s.y, 1.0);
            }

            float field(vec2 uv) {
                if (isType(${c(TransitionType.WIPE_LEFT)})) return uv.x;
                if (isType(${c(TransitionType.WIPE_RIGHT)})) return 1.0 - uv.x;
                if (isType(${c(TransitionType.WIPE_UP)})) return uv.y;
                if (isType(${c(TransitionType.WIPE_DOWN)})) return 1.0 - uv.y;
                if (isType(${c(TransitionType.IRIS)})) {
                    vec2 d = vec2((uv.x - 0.5) * uAspect, uv.y - 0.5);
                    return length(d) / sqrt(uAspect * uAspect * 0.25 + 0.25);
                }
                if (isType(${c(TransitionType.CLOCK)})) {
                    float angle = atan((uv.x - 0.5) * uAspect, 0.5 - uv.y);
                    return mod(angle + TAU, TAU) / TAU;
                }
                return fract(uv.y * BLINDS);
            }

            vec2 direction() {
                if (isType(${c(TransitionType.PUSH_LEFT)}) || isType(${c(TransitionType.SLIDE_LEFT)})) return vec2(-1.0, 0.0);
                if (isType(${c(TransitionType.PUSH_RIGHT)}) || isType(${c(TransitionType.SLIDE_RIGHT)})) return vec2(1.0, 0.0);
                if (isType(${c(TransitionType.PUSH_UP)}) || isType(${c(TransitionType.SLIDE_UP)})) return vec2(0.0, -1.0);
                return vec2(0.0, 1.0);
            }

            vec2 pixelate(vec2 uv, float p) {
                float block = MAX_BLOCK * (1.0 - abs(2.0 * p - 1.0));
                if (block < 0.0001) return uv;
                vec2 b = uAspect < 1.0 ? vec2(block, block * uAspect) : vec2(block / uAspect, block);
                return clamp((floor(uv / b) + 0.5) * b, 0.0, 1.0);
            }

            bool isPush() {
                return uType > ${c(TransitionType.PUSH_LEFT)} - 0.5 && uType < ${c(TransitionType.SLIDE_LEFT)} - 0.5;
            }

            void main() {
                // Coordenadas con origen arriba a la izquierda, como TransitionMath.
                vec2 uv = vec2(vTexCoord.x, 1.0 - vTexCoord.y);
                if (uActive < 0.5) {
                    gl_FragColor = texture2D(uTexSampler, vTexCoord);
                    return;
                }
                float p = clamp(uProgress, 0.0, 1.0);
                vec2 s = uv;
                float alpha = 1.0;
                float tint = 0.0;
                if (uIncoming < 0.5) {
                    // Saliente: siempre opaco; se mueve recortado al borde o se pixela.
                    if (isPush()) s = clamp(uv + direction() * p, 0.0, 1.0);
                    else if (isType(${c(TransitionType.PIXELATE)})) s = pixelate(uv, p);
                    vec4 below = texture2D(uTexSampler, vec2(s.x, 1.0 - s.y));
                    gl_FragColor = below;
                    return;
                }
                if (uType < ${c(TransitionType.WIPE_LEFT)} - 0.5) {
                    // Fundido a negro o a blanco: el color cubre al saliente y luego descubre al entrante.
                    if (p < 0.5) { alpha = 2.0 * p; tint = 1.0; } else { tint = 2.0 - 2.0 * p; }
                } else if (uType < ${c(TransitionType.PUSH_LEFT)} - 0.5) {
                    float threshold = p * (1.0 + 2.0 * EDGE) - EDGE;
                    alpha = 1.0 - smoothstep(threshold - EDGE, threshold + EDGE, field(uv));
                } else if (uType < ${c(TransitionType.ZOOM_IN)} - 0.5) {
                    s = uv - direction() * (1.0 - p);
                    alpha = inside(s);
                } else if (isType(${c(TransitionType.ZOOM_IN)})) {
                    s = (uv - 0.5) / max(p, MIN_SCALE) + 0.5;
                    alpha = p < MIN_SCALE ? 0.0 : inside(s);
                } else if (isType(${c(TransitionType.ZOOM_OUT)})) {
                    float scale = ZOOM_OUT_START + (1.0 - ZOOM_OUT_START) * p;
                    s = (uv - 0.5) / scale + 0.5;
                    alpha = p;
                } else {
                    s = pixelate(uv, p);
                    alpha = step(0.5, p);
                }
                vec4 color = texture2D(uTexSampler, vec2(clamp(s.x, 0.0, 1.0), 1.0 - clamp(s.y, 0.0, 1.0)));
                gl_FragColor = vec4(mix(color.rgb, uDip, tint), color.a * alpha);
            }
        """
    }
}
