package dev.fotogramia.engine.rendering

import android.content.Context
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.EffectManifest
import dev.fotogramia.engine.model.EffectUnit
import java.io.IOException

/**
 * Efecto del catálogo (ADR-0017): el fragment shader `assets/effects/<id>.frag` con un uniform
 * `u_<param>` por parámetro del manifiesto, evaluado en tiempo de clip. Todos reciben además
 * `uTexelSize` (1 / tamaño del cuadro) y `uTime` (segundos de clip). Los parámetros en píxeles se
 * escalan al tamaño del cuadro.
 */
@UnstableApi
class CatalogEffect(
    private val manifest: EffectManifest,
    private val params: Map<String, AnimatedValue>,
    private val clipPtsStartUs: Long,
) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        Program(loadShader(context, manifest.id), useHdr)

    private inner class Program(fragment: String, useHdr: Boolean) : TimedShaderProgram(fragment, useHdr) {
        private var texel = floatArrayOf(0f, 0f)
        private var pixelScale = 1f

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            texel = floatArrayOf(1f / inputWidth, 1f / inputHeight)
            pixelScale = minOf(inputWidth, inputHeight) / REFERENCE_SIDE
            return super.configure(inputWidth, inputHeight)
        }

        override fun updateUniforms(presentationTimeUs: Long) {
            val clipUs = presentationTimeUs - clipPtsStartUs
            setUniforms(glProgram, manifest, params, clipUs, texel, pixelScale)
        }
    }

    companion object {
        /** Los parámetros en píxeles se refieren a un cuadro de 1080 de lado corto. */
        const val REFERENCE_SIDE = 1080f

        /**
         * Uniforms del shader de [manifest] en el tiempo de clip [clipUs]: `uTexelSize`, `uTime` y
         * `u_<param>`. Lo comparten el pipeline de Media3 y [EffectStillRenderer].
         */
        fun setUniforms(
            program: GlProgram,
            manifest: EffectManifest,
            params: Map<String, AnimatedValue>,
            clipUs: Long,
            texel: FloatArray,
            pixelScale: Float,
        ) {
            program.setFloatsUniformIfPresent("uTexelSize", texel)
            program.setFloatsUniformIfPresent("uTime", floatArrayOf(clipUs / 1_000_000f))
            for (param in manifest.params) {
                val value = (params[param.id] ?: AnimatedValue.of(param.default)).valueAt(clipUs).coerceIn(param.min, param.max)
                val scaled = if (param.unit == EffectUnit.PIXELS) value * pixelScale else value
                program.setFloatsUniformIfPresent("u_${param.id}", floatArrayOf(scaled))
            }
        }

        /** Texto del shader de [effectId] en los assets del módulo. */
        fun loadShader(context: Context, effectId: String): String = try {
            context.assets.open("effects/$effectId.frag").bufferedReader().use { it.readText() }
        } catch (e: IOException) {
            throw VideoFrameProcessingException("No se encontró el shader del efecto $effectId", e)
        }
    }
}
