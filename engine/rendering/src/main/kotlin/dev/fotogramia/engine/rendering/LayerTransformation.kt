package dev.fotogramia.engine.rendering

import android.graphics.Matrix
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation
import dev.fotogramia.engine.model.ClipTransform

/**
 * Escala, rotación y desplazamiento de un clip ya ajustado al lienzo (ADR-0013). Media3 aplica la
 * matriz en coordenadas normalizadas (-1 a 1 en cada eje), así que la rotación se calcula en
 * píxeles para no deformar en lienzos no cuadrados. Lo que queda fuera del cuadro es transparente.
 */
@UnstableApi
class LayerTransformation(
    private val transform: ClipTransform,
    private val clipPtsStartUs: Long,
) : MatrixTransformation {

    private var aspect = 1f

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        aspect = inputWidth.toFloat() / inputHeight
        return Size(inputWidth, inputHeight)
    }

    override fun getMatrix(presentationTimeUs: Long): Matrix {
        val t = presentationTimeUs - clipPtsStartUs
        return matrixFor(
            scale = transform.scale.valueAt(t),
            rotationDegrees = transform.rotationDegrees.valueAt(t),
            offsetX = transform.offsetX.valueAt(t),
            offsetY = transform.offsetY.valueAt(t),
            aspect = aspect,
        )
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean =
        !transform.scale.isAnimated && !transform.rotationDegrees.isAnimated &&
            !transform.offsetX.isAnimated && !transform.offsetY.isAnimated &&
            transform.scale.constant == 1f && transform.rotationDegrees.constant == 0f &&
            transform.offsetX.constant == 0f && transform.offsetY.constant == 0f

    companion object {
        /**
         * Matriz en coordenadas normalizadas: lleva x a píxeles proporcionales (multiplica por
         * [aspect]), escala y rota (grados positivos en sentido antihorario), vuelve y desplaza.
         * Un desplazamiento de 0.5 equivale a medio lienzo, es decir, 1 en coordenadas normalizadas.
         */
        fun matrixFor(scale: Float, rotationDegrees: Float, offsetX: Float, offsetY: Float, aspect: Float): Matrix =
            Matrix().apply {
                postScale(aspect, 1f)
                postScale(scale, scale)
                postRotate(rotationDegrees)
                postScale(1f / aspect, 1f)
                postTranslate(offsetX * 2f, offsetY * 2f)
            }
    }
}
