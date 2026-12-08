package dev.fotogramia.engine.rendering

import android.content.Context
import android.net.Uri
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.CubeLut
import dev.fotogramia.engine.model.EffectCatalog
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Tabla `.cube` aplicada con intensidad animable (ADR-0017). La tabla se lee de [lutUri] al crear
 * el programa, en el hilo de GL, y se sube como un atlas 2D: un corte de azul por casilla en una
 * rejilla casi cuadrada, para no pasar del tamaño máximo de textura con tablas de 65.
 */
@UnstableApi
class LutEffect(
    private val lutUri: String,
    private val intensity: AnimatedValue,
    private val clipPtsStartUs: Long,
) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        val lut = try {
            val text = context.contentResolver.openInputStream(Uri.parse(lutUri))?.bufferedReader()?.use { it.readText() }
                ?: throw VideoFrameProcessingException("No se pudo abrir la LUT")
            CubeLut.parse(text)
        } catch (e: IllegalArgumentException) {
            throw VideoFrameProcessingException("LUT inválida: ${e.message}", e)
        } catch (e: java.io.IOException) {
            throw VideoFrameProcessingException("No se pudo leer la LUT", e)
        }
        return Program(CatalogEffect.loadShader(context, EffectCatalog.LUT), lut, useHdr)
    }

    private inner class Program(fragment: String, lut: CubeLut, useHdr: Boolean) : TimedShaderProgram(fragment, useHdr) {
        private val atlas = LutAtlas.of(lut)
        private val textureId: Int = try {
            uploadAtlas(atlas)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }

        override fun updateUniforms(presentationTimeUs: Long) {
            glProgram.setSamplerTexIdUniform("uLut", textureId, /* texUnitIndex= */ 1)
            glProgram.setFloatsUniformIfPresent("uLutSize", floatArrayOf(atlas.size.toFloat()))
            glProgram.setFloatsUniformIfPresent("uLutColumns", floatArrayOf(atlas.columns.toFloat()))
            glProgram.setFloatsUniformIfPresent("uLutAtlas", floatArrayOf(atlas.width.toFloat(), atlas.height.toFloat()))
            val value = intensity.valueAt(presentationTimeUs - clipPtsStartUs).coerceIn(0f, 1f)
            glProgram.setFloatsUniformIfPresent("u_${EffectCatalog.INTENSITY}", floatArrayOf(value))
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

    private fun uploadAtlas(atlas: LutAtlas): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, atlas.width, atlas.height, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, atlas.pixels,
        )
        GlUtil.checkGlError()
        return ids[0]
    }
}

/** Atlas RGBA de 8 bits de una tabla: la casilla (b mod columnas, b / columnas) es el corte de azul b. */
internal class LutAtlas(val size: Int, val columns: Int, val width: Int, val height: Int, val pixels: ByteBuffer) {
    companion object {
        fun of(lut: CubeLut): LutAtlas {
            val n = lut.size
            val columns = ceil(sqrt(n.toDouble())).toInt()
            val rows = (n + columns - 1) / columns
            val width = columns * n
            val height = rows * n
            val buffer = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
            for (b in 0 until n) {
                val x0 = (b % columns) * n
                val y0 = (b / columns) * n
                for (g in 0 until n) for (r in 0 until n) {
                    val color = lut.entry(r, g, b)
                    val offset = ((y0 + g) * width + x0 + r) * 4
                    for (c in 0..2) buffer.put(offset + c, (color[c] * 255f).roundToInt().coerceIn(0, 255).toByte())
                    buffer.put(offset + 3, 255.toByte())
                }
            }
            buffer.rewind()
            return LutAtlas(n, columns, width, height, buffer)
        }
    }
}
