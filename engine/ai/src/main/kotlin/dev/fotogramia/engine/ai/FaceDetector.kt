package dev.fotogramia.engine.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Cara detectada, en fracciones de la imagen (origen arriba a la izquierda). */
data class Face(val centerX: Float, val centerY: Float, val width: Float, val height: Float, val score: Float) {
    val area: Float get() = width * height
}

/**
 * Decodificación de BlazeFace de rango completo (ADR-0022), con los parámetros de su gráfico de
 * MediaPipe: una capa de anclas de paso 4 sobre 192x192 (48x48 = 2304, tamaño fijo), 16 valores
 * por ancla (caja y 6 puntos), puntuación con sigmoide y supresión de solapes.
 */
object BlazeFaceDecoder {
    const val INPUT_SIZE = 192
    const val ANCHORS = 2304
    const val COORDS = 16
    private const val GRID = INPUT_SIZE / 4
    const val MIN_SCORE = 0.6f
    private const val SCORE_CLIP = 100f
    const val NMS_IOU = 0.3f

    /** Centros de las anclas (x, y intercalados), en fracciones de la entrada. */
    val anchors: FloatArray = FloatArray(ANCHORS * 2).also { a ->
        var i = 0
        for (y in 0 until GRID) for (x in 0 until GRID) {
            a[i++] = (x + 0.5f) / GRID
            a[i++] = (y + 0.5f) / GRID
        }
    }

    /**
     * Caras en coordenadas de la entrada cuadrada. [regressors] tiene [ANCHORS] x [COORDS] valores
     * y [scores] [ANCHORS] logits.
     */
    fun decode(regressors: FloatArray, scores: FloatArray, minScore: Float = MIN_SCORE): List<Face> {
        require(regressors.size == ANCHORS * COORDS && scores.size == ANCHORS) { "Tamaños de salida inesperados" }
        val candidates = mutableListOf<Face>()
        for (i in 0 until ANCHORS) {
            val logit = scores[i].coerceIn(-SCORE_CLIP, SCORE_CLIP)
            val score = 1f / (1f + exp(-logit))
            if (score < minScore) continue
            val base = i * COORDS
            val cx = regressors[base] / INPUT_SIZE + anchors[i * 2]
            val cy = regressors[base + 1] / INPUT_SIZE + anchors[i * 2 + 1]
            val w = regressors[base + 2] / INPUT_SIZE
            val h = regressors[base + 3] / INPUT_SIZE
            if (w > 0f && h > 0f) candidates += Face(cx, cy, w, h, score)
        }
        return suppress(candidates)
    }

    /** Supresión de no máximos: de mayor a menor puntuación, descarta las que solapan demasiado. */
    fun suppress(faces: List<Face>, iouLimit: Float = NMS_IOU): List<Face> {
        val kept = mutableListOf<Face>()
        for (face in faces.sortedByDescending { it.score }) {
            if (kept.none { iou(it, face) > iouLimit }) kept += face
        }
        return kept
    }

    fun iou(a: Face, b: Face): Float {
        val left = max(a.centerX - a.width / 2, b.centerX - b.width / 2)
        val right = min(a.centerX + a.width / 2, b.centerX + b.width / 2)
        val top = max(a.centerY - a.height / 2, b.centerY - b.height / 2)
        val bottom = min(a.centerY + a.height / 2, b.centerY + b.height / 2)
        val intersection = max(0f, right - left) * max(0f, bottom - top)
        val union = a.area + b.area - intersection
        return if (union <= 0f) 0f else intersection / union
    }

    /**
     * Pasa una cara de la entrada cuadrada con bandas a la imagen original de [width] x [height]
     * (la imagen se ajustó centrada sin deformar).
     */
    fun unletterbox(face: Face, width: Int, height: Int): Face {
        val scale = min(INPUT_SIZE.toFloat() / width, INPUT_SIZE.toFloat() / height)
        val fracW = width * scale / INPUT_SIZE
        val fracH = height * scale / INPUT_SIZE
        val padX = (1f - fracW) / 2f
        val padY = (1f - fracH) / 2f
        return face.copy(
            centerX = (face.centerX - padX) / fracW,
            centerY = (face.centerY - padY) / fracH,
            width = face.width / fracW,
            height = face.height / fracH,
        )
    }
}

/** Detector de caras sobre bitmaps con BlazeFace de rango completo (hasta unos 5 m). */
class FaceDetector(private val model: LiteRtModel) : Closeable {

    private val input = ByteBuffer.allocateDirect(4 * BlazeFaceDecoder.INPUT_SIZE * BlazeFaceDecoder.INPUT_SIZE * 3).order(ByteOrder.nativeOrder())
    private val boxIndex = (0 until model.outputCount).first { model.outputShape(it).last() == BlazeFaceDecoder.COORDS }
    private val scoreIndex = (0 until model.outputCount).first { it != boxIndex }
    private val boxes = ByteBuffer.allocateDirect(4 * BlazeFaceDecoder.ANCHORS * BlazeFaceDecoder.COORDS).order(ByteOrder.nativeOrder())
    private val scores = ByteBuffer.allocateDirect(4 * BlazeFaceDecoder.ANCHORS).order(ByteOrder.nativeOrder())
    private val square = Bitmap.createBitmap(BlazeFaceDecoder.INPUT_SIZE, BlazeFaceDecoder.INPUT_SIZE, Bitmap.Config.ARGB_8888)
    private val pixels = IntArray(BlazeFaceDecoder.INPUT_SIZE * BlazeFaceDecoder.INPUT_SIZE)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Caras de [bitmap], de la más probable a la menos, en fracciones del bitmap. */
    fun detect(bitmap: Bitmap): List<Face> {
        val size = BlazeFaceDecoder.INPUT_SIZE.toFloat()
        val scale = min(size / bitmap.width, size / bitmap.height)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        Canvas(square).apply {
            drawColor(Color.BLACK)
            drawBitmap(bitmap, null, RectF((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2), paint)
        }
        square.getPixels(pixels, 0, square.width, 0, 0, square.width, square.height)
        input.rewind()
        for (p in pixels) {
            // BlazeFace espera RGB en [-1, 1].
            input.putFloat(((p shr 16) and 0xFF) / 127.5f - 1f)
            input.putFloat(((p shr 8) and 0xFF) / 127.5f - 1f)
            input.putFloat((p and 0xFF) / 127.5f - 1f)
        }
        input.rewind()
        boxes.rewind()
        scores.rewind()
        model.run(arrayOf(input), mapOf(boxIndex to boxes, scoreIndex to scores))
        val regressors = FloatArray(BlazeFaceDecoder.ANCHORS * BlazeFaceDecoder.COORDS).also { boxes.rewind(); boxes.asFloatBuffer().get(it) }
        val logits = FloatArray(BlazeFaceDecoder.ANCHORS).also { scores.rewind(); scores.asFloatBuffer().get(it) }
        return BlazeFaceDecoder.decode(regressors, logits).map { BlazeFaceDecoder.unletterbox(it, bitmap.width, bitmap.height) }
    }

    override fun close() {
        model.close()
        square.recycle()
    }
}
