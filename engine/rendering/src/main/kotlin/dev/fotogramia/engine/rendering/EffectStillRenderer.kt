package dev.fotogramia.engine.rendering

import android.content.Context
import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import dev.fotogramia.engine.model.EffectCatalog
import dev.fotogramia.engine.model.EffectInstance
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Aplica efectos del catálogo a una imagen fija fuera del pipeline de Media3 (ADR-0025), con los
 * mismos fragment shaders de `assets/effects`, el mismo vértice que [TimedShaderProgram] y los
 * mismos uniforms ([CatalogEffect.setUniforms]). Sirve para las miniaturas de los filtros.
 *
 * Tiene su propio contexto EGL fuera de pantalla. Las llamadas se serializan y el contexto se
 * suelta al terminar cada una, así que puede usarse desde cualquier hilo de fondo, nunca desde el
 * principal. Solo admite efectos con shader propio: ni LUT ni desenfoque.
 */
@OptIn(UnstableApi::class)
class EffectStillRenderer(private val context: Context) : AutoCloseable {
    private var display: EGLDisplay? = null
    private var eglContext: EGLContext? = null
    private var surface: EGLSurface? = null
    private val programs = HashMap<String, GlProgram>()

    /** `true` si [effectId] tiene un shader que este renderizador sabe aplicar. */
    fun supports(effectId: String): Boolean =
        effectId != EffectCatalog.LUT && effectId != EffectCatalog.BLUR && EffectCatalog.manifest(effectId) != null

    /** Devuelve una imagen nueva, del tamaño de [source], con [effects] aplicados en orden en el tiempo de clip [clipTimeUs]. */
    @Synchronized
    fun render(source: Bitmap, effects: List<EffectInstance>, clipTimeUs: Long = 0L): Bitmap {
        require(effects.all { supports(it.effectId) }) { "Efecto no admitido en una imagen fija" }
        val input = if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)
        val width = input.width
        val height = input.height
        ensureContext()
        EGL14.eglMakeCurrent(display, surface, surface, eglContext)
        GlUtil.checkEglException("No se pudo activar el contexto")
        val textures = IntArray(2)
        val fbos = IntArray(2)
        val sourceTexture = GlUtil.createTexture(input)
        try {
            for (i in 0..1) {
                textures[i] = GlUtil.createTexture(width, height, /* useHighPrecisionColorComponents= */ false)
                fbos[i] = GlUtil.createFboForTexture(textures[i])
            }
            var current = sourceTexture
            var target = 0
            val texel = floatArrayOf(1f / width, 1f / height)
            val pixelScale = minOf(width, height) / CatalogEffect.REFERENCE_SIDE
            for (effect in effects) {
                val manifest = EffectCatalog.manifest(effect.effectId)!!
                val program = programs.getOrPut(manifest.id) {
                    GlProgram(TimedShaderProgram.VERTEX_SHADER, CatalogEffect.loadShader(context, manifest.id)).also {
                        it.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
                    }
                }
                GlUtil.focusFramebufferUsingCurrentContext(fbos[target], width, height)
                program.use()
                program.setSamplerTexIdUniform("uTexSampler", current, /* texUnitIndex= */ 0)
                CatalogEffect.setUniforms(program, manifest, effect.params, clipTimeUs, texel, pixelScale)
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GlUtil.checkGlError()
                current = textures[target]
                target = 1 - target
            }
            return if (effects.isEmpty()) input.copy(Bitmap.Config.ARGB_8888, false) else read(fbos[1 - target], width, height)
        } finally {
            GlUtil.deleteTexture(sourceTexture)
            for (i in 0..1) {
                if (fbos[i] != 0) GlUtil.deleteFbo(fbos[i])
                if (textures[i] != 0) GlUtil.deleteTexture(textures[i])
            }
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        }
    }

    /**
     * Las filas de glReadPixels empiezan abajo, pero el vértice ya lee la textura con la primera
     * fila de la imagen en t = 0, así que el resultado queda derecho.
     */
    private fun read(fbo: Int, width: Int, height: Int): Bitmap {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        val buffer = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
        GlUtil.checkGlError()
        buffer.rewind()
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(buffer) }
    }

    private fun ensureContext() {
        if (eglContext != null) return
        val newDisplay = GlUtil.getDefaultEglDisplay()
        val newContext = GlUtil.createEglContext(newDisplay)
        surface = GlUtil.createFocusedPlaceholderEglSurface(newContext, newDisplay)
        display = newDisplay
        eglContext = newContext
    }

    @Synchronized
    override fun close() {
        val currentDisplay = display ?: return
        EGL14.eglMakeCurrent(currentDisplay, surface, surface, eglContext)
        for (program in programs.values) {
            try {
                program.delete()
            } catch (e: GlUtil.GlException) {
                // El contexto se destruye igual y libera el programa.
            }
        }
        programs.clear()
        EGL14.eglMakeCurrent(currentDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        surface?.let { GlUtil.destroyEglSurface(currentDisplay, it) }
        GlUtil.destroyEglContext(currentDisplay, eglContext)
        display = null
        eglContext = null
        surface = null
    }
}
