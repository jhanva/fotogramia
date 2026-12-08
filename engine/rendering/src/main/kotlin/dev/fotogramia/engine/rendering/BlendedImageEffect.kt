package dev.fotogramia.engine.rendering

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import dev.fotogramia.engine.model.BlendMode
import dev.fotogramia.engine.model.ClipTransform
import java.io.IOException

/**
 * Capa de imagen con modo de fusión, dibujada sobre la salida del compositor (ADR-0017). Media3
 * solo mezcla secuencias por opacidad, así que la imagen no entra en el compositor: este efecto
 * de composición la coloca igual que `LayerTransformation` (ajuste al lienzo, escala, rotación y
 * desplazamiento, con keyframes) y la mezcla con [mode] entre [startUs] y [endUs] de proyecto.
 */
@UnstableApi
class BlendedImageEffect(
    private val imageUri: String,
    private val mode: BlendMode,
    private val transform: ClipTransform,
    private val startUs: Long,
    private val endUs: Long,
) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        val bitmap = try {
            val source = ImageDecoder.createSource(context.contentResolver, Uri.parse(imageUri))
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = maxOf(info.size.width, info.size.height)
                if (longest > MAX_SIDE) {
                    val factor = MAX_SIDE.toFloat() / longest
                    decoder.setTargetSize((info.size.width * factor).toInt().coerceAtLeast(1), (info.size.height * factor).toInt().coerceAtLeast(1))
                }
            }
        } catch (e: IOException) {
            throw VideoFrameProcessingException("No se pudo leer la imagen fusionada", e)
        }
        // GLUtils solo sube ARGB_8888; una imagen de gama amplia puede decodificarse en F16.
        val argb = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false).also { bitmap.recycle() }
        return Program(CatalogEffect.loadShader(context, "blend"), argb, useHdr)
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = false

    private inner class Program(fragment: String, bitmap: Bitmap, useHdr: Boolean) : TimedShaderProgram(fragment, useHdr) {
        private val imageAspect: Float
        private val textureId: Int
        private var canvasAspect = 1f

        init {
            val crop = transform.crop
            imageAspect = bitmap.width * (crop.right - crop.left) / (bitmap.height * (crop.bottom - crop.top))
            textureId = try {
                upload(bitmap)
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            } finally {
                bitmap.recycle()
            }
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            canvasAspect = inputWidth.toFloat() / inputHeight
            return super.configure(inputWidth, inputHeight)
        }

        override fun updateUniforms(presentationTimeUs: Long) {
            val active = presentationTimeUs in startUs until endUs
            val t = presentationTimeUs - startUs
            // Ajuste al lienzo: la imagen ocupa todo el ancho o todo el alto.
            val half = if (imageAspect > canvasAspect) floatArrayOf(1f, canvasAspect / imageAspect) else floatArrayOf(imageAspect / canvasAspect, 1f)
            val crop = transform.crop
            glProgram.setSamplerTexIdUniform("uImage", textureId, /* texUnitIndex= */ 1)
            glProgram.setFloatsUniformIfPresent("uMode", floatArrayOf(mode.ordinal.toFloat()))
            glProgram.setFloatsUniformIfPresent("uOpacity", floatArrayOf(if (active) transform.opacity.valueAt(t).coerceIn(0f, 1f) else 0f))
            glProgram.setFloatsUniformIfPresent("uAspect", floatArrayOf(canvasAspect))
            glProgram.setFloatsUniformIfPresent("uOffset", floatArrayOf(transform.offsetX.valueAt(t) * 2f, transform.offsetY.valueAt(t) * 2f))
            glProgram.setFloatsUniformIfPresent("uScale", floatArrayOf(transform.scale.valueAt(t).coerceAtLeast(0.01f)))
            glProgram.setFloatsUniformIfPresent("uRotation", floatArrayOf(Math.toRadians(transform.rotationDegrees.valueAt(t).toDouble()).toFloat()))
            glProgram.setFloatsUniformIfPresent("uHalfExtent", half)
            glProgram.setFloatsUniformIfPresent("uCrop", floatArrayOf(crop.left, crop.top, crop.right, crop.bottom))
            glProgram.setFloatsUniformIfPresent(
                "uFlip",
                floatArrayOf(if (transform.flipHorizontal) 1f else 0f, if (transform.flipVertical) 1f else 0f),
            )
        }

        override fun release() {
            super.release()
            try {
                GlUtil.deleteTexture(textureId)
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            }
        }
    }

    private fun upload(bitmap: Bitmap): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        GlUtil.checkGlError()
        return ids[0]
    }

    private companion object {
        /** Lado máximo de la textura de la imagen; basta para 4K y acota la memoria. */
        const val MAX_SIDE = 4096
    }
}
