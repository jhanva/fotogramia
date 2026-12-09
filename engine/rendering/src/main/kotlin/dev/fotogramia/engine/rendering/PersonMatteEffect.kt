package dev.fotogramia.engine.rendering

import android.content.Context
import android.opengl.GLES20
import android.util.Log
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import dev.fotogramia.engine.ai.AndroidModelStore
import dev.fotogramia.engine.ai.LiteRtModel
import dev.fotogramia.engine.ai.ModelIds
import dev.fotogramia.engine.ai.PersonSegmenter
import dev.fotogramia.engine.model.PersonMatte
import dev.fotogramia.engine.model.PersonMatteMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Recorte de persona cuadro a cuadro (ADR-0022). En cada cuadro reduce el medio al tamaño del
 * segmentador de selfies, lo lee a la CPU, obtiene la máscara con LiteRT y la usa para volver
 * transparente o desenfocar el fondo. Va en coordenadas del medio, como [MatteEffect].
 *
 * El segmentador corre en CPU (XNNPACK) dentro del hilo de GL de Media3: el delegado de GPU
 * necesitaría su propio contexto y competiría con el de Media3.
 */
@UnstableApi
class PersonMatteEffect(private val person: PersonMatte) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(context.applicationContext, useHdr)

    private inner class Program(private val context: Context, useHdr: Boolean) : TimedShaderProgram(FRAGMENT, useHdr) {
        private val copyProgram = try {
            GlProgram(VERTEX_SHADER, COPY_FRAGMENT).also {
                it.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            }
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        private var segmenter: PersonSegmenter? = null
        private var smallTexture = 0
        private var smallFbo = 0
        private var maskTexture = 0
        private var pixels: ByteBuffer = ByteBuffer.allocate(0)
        private var mask = FloatArray(0)
        private var previous = FloatArray(0)
        private var maskBytes: ByteBuffer = ByteBuffer.allocate(0)
        private var lastPtsUs = Long.MIN_VALUE
        private var aspect = 1f
        private val viewport = IntArray(4)
        private val framebuffer = IntArray(1)

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            aspect = inputWidth.toFloat() / inputHeight
            val modelId = if (inputWidth > inputHeight) ModelIds.SELFIE_SEGMENTER_LANDSCAPE else ModelIds.SELFIE_SEGMENTER
            if (segmenter == null) {
                val spec = AndroidModelStore.manifest(context).byId(modelId)
                segmenter = PersonSegmenter(LiteRtModel.fromAsset(context.assets, spec, preferGpu = false, threads = THREADS))
                val s = segmenter!!
                try {
                    smallTexture = GlUtil.createTexture(s.width, s.height, false)
                    smallFbo = GlUtil.createFboForTexture(smallTexture)
                    maskTexture = createMaskTexture()
                } catch (e: GlUtil.GlException) {
                    throw VideoFrameProcessingException(e)
                }
                pixels = ByteBuffer.allocateDirect(s.width * s.height * 4).order(ByteOrder.nativeOrder())
                mask = FloatArray(s.width * s.height)
                previous = FloatArray(s.width * s.height)
                maskBytes = ByteBuffer.allocateDirect(s.width * s.height)
            }
            return super.configure(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                updateMask(inputTexId, presentationTimeUs)
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e, presentationTimeUs)
            }
            super.drawFrame(inputTexId, presentationTimeUs)
        }

        /** Reduce el cuadro, lo segmenta y sube la máscara; deja el framebuffer como estaba. */
        private fun updateMask(inputTexId: Int, presentationTimeUs: Long) {
            val s = segmenter ?: return
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, framebuffer, 0)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, viewport, 0)
            GlUtil.focusFramebufferUsingCurrentContext(smallFbo, s.width, s.height)
            copyProgram.use()
            copyProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            copyProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            pixels.rewind()
            GLES20.glReadPixels(0, 0, s.width, s.height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
            GlUtil.checkGlError()
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer[0])
            GLES20.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])

            val start = System.nanoTime()
            s.segment(pixels, mask)
            // Suavizado temporal: evita que el borde tiemble entre cuadros seguidos; tras un salto se reinicia.
            val continuous = lastPtsUs != Long.MIN_VALUE && presentationTimeUs > lastPtsUs && presentationTimeUs - lastPtsUs < MAX_GAP_US
            maskBytes.rewind()
            for (i in mask.indices) {
                val value = if (continuous) previous[i] + (mask[i] - previous[i]) * TEMPORAL_WEIGHT else mask[i]
                previous[i] = value
                maskBytes.put((value.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte())
            }
            maskBytes.rewind()
            lastPtsUs = presentationTimeUs
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTexture)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, s.width, s.height, 0, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, maskBytes)
            GlUtil.checkGlError()
            val ms = (System.nanoTime() - start) / 1_000_000
            if (abs(presentationTimeUs) < FIRST_FRAME_LOG_US) Log.i(TAG, "Segmentación ${s.width}x${s.height} en $ms ms")
        }

        override fun updateUniforms(presentationTimeUs: Long) {
            glProgram.setSamplerTexIdUniform("uMask", maskTexture, 1)
            glProgram.setFloatUniform("uMode", if (person.mode == PersonMatteMode.BLUR) 1f else 0f)
            glProgram.setFloatUniform("uEdge", EDGE_MIN + person.softness * EDGE_RANGE)
            // Radio en coordenadas de textura: fracción del lado corto, corregida por la proporción.
            val radius = person.blur
            glProgram.setFloatsUniform("uRadius", if (aspect >= 1f) floatArrayOf(radius / aspect, radius) else floatArrayOf(radius, radius * aspect))
        }

        override fun release() {
            super.release()
            try {
                copyProgram.delete()
                if (smallFbo != 0) GlUtil.deleteFbo(smallFbo)
                if (smallTexture != 0) GlUtil.deleteTexture(smallTexture)
                if (maskTexture != 0) GlUtil.deleteTexture(maskTexture)
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            } finally {
                segmenter?.close()
                segmenter = null
            }
        }

        private fun createMaskTexture(): Int {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GlUtil.checkGlError()
            return ids[0]
        }
    }

    private companion object {
        const val TAG = "FotogramiaIA"
        const val THREADS = 4
        const val TEMPORAL_WEIGHT = 0.6f
        const val MAX_GAP_US = 150_000L
        const val EDGE_MIN = 0.04f
        const val EDGE_RANGE = 0.3f
        const val FIRST_FRAME_LOG_US = 40_000L

        /** Copia invertida en vertical: la fila 0 leída es la de arriba, como espera el modelo. */
        const val COPY_FRAGMENT = """
            precision mediump float;
            uniform sampler2D uTexSampler;
            varying vec2 vTexCoord;
            void main() {
                gl_FragColor = texture2D(uTexSampler, vec2(vTexCoord.x, 1.0 - vTexCoord.y));
            }
        """

        /** Desenfoque de disco con 24 muestras en tres anillos, mezclado fuera de la persona. */
        val FRAGMENT = """
            precision highp float;
            uniform sampler2D uTexSampler;
            uniform sampler2D uMask;
            uniform float uMode;
            uniform float uEdge;
            uniform vec2 uRadius;
            varying vec2 vTexCoord;

            vec4 blurred(vec2 uv) {
                vec4 sum = texture2D(uTexSampler, uv);
                float count = 1.0;
                for (int ring = 1; ring <= 3; ring++) {
                    float r = float(ring) / 3.0;
                    for (int i = 0; i < 8; i++) {
                        float a = (float(i) + 0.5 * float(ring)) * 0.785398;
                        sum += texture2D(uTexSampler, uv + vec2(cos(a), sin(a)) * uRadius * r);
                        count += 1.0;
                    }
                }
                return sum / count;
            }

            void main() {
                vec4 color = texture2D(uTexSampler, vTexCoord);
                float m = texture2D(uMask, vec2(vTexCoord.x, 1.0 - vTexCoord.y)).r;
                float person = smoothstep(0.5 - uEdge, 0.5 + uEdge, m);
                if (uMode < 0.5) {
                    gl_FragColor = vec4(color.rgb, color.a * person);
                } else {
                    gl_FragColor = mix(blurred(vTexCoord), color, person);
                }
            }
        """
    }
}
