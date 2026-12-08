package dev.fotogramia.engine.rendering

import dev.fotogramia.engine.model.ClipKey
import dev.fotogramia.engine.model.ClipMask
import dev.fotogramia.engine.model.MaskShape
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Referencia en Kotlin de máscaras y claves de color (ADR-0014); `MatteEffect` hace lo mismo en
 * GLSL. Coordenadas normalizadas del medio con origen arriba a la izquierda; [aspect] es ancho
 * entre alto del medio.
 */
object MatteMath {

    private const val MIN_WIDTH = 1e-4f

    /** Visibilidad de la máscara en ([x], [y]): 1 dentro, 0 fuera, con borde suave. */
    fun maskAlpha(mask: ClipMask, x: Float, y: Float, aspect: Float): Float {
        // Unidades de alto del medio, para que la rotación conserve la forma.
        val dx = (x - mask.centerX) * aspect
        val dy = y - mask.centerY
        val angle = Math.toRadians(mask.rotationDegrees.toDouble()).toFloat()
        val c = cos(angle)
        val s = sin(angle)
        // Rotación visual en sentido horario: deshace el giro antihorario de la máscara.
        val lx = dx * c - dy * s
        val ly = dx * s + dy * c
        val halfX = mask.width * aspect / 2f
        val halfY = mask.height / 2f
        val distance = when (mask.shape) {
            MaskShape.RECTANGLE -> {
                val qx = abs(lx) - halfX
                val qy = abs(ly) - halfY
                sqrt(max(qx, 0f) * max(qx, 0f) + max(qy, 0f) * max(qy, 0f)) + min(max(qx, qy), 0f)
            }
            MaskShape.ELLIPSE -> {
                val kx = lx / halfX
                val ky = ly / halfY
                (sqrt(kx * kx + ky * ky) - 1f) * min(halfX, halfY)
            }
            MaskShape.LINEAR -> ly
        }
        val feather = max(mask.feather * min(aspect, 1f), MIN_WIDTH)
        val alpha = 1f - smoothstep(-feather / 2f, feather / 2f, distance)
        return if (mask.inverted) 1f - alpha else alpha
    }

    /** Visibilidad de un color (componentes 0..1) tras la clave. */
    fun keyAlpha(key: ClipKey, r: Float, g: Float, b: Float): Float = when (key) {
        is ClipKey.Chroma -> {
            val d = chromaDistance(key.color, r, g, b)
            smoothstep(key.similarity, key.similarity + max(key.smoothness, MIN_WIDTH), d)
        }
        is ClipKey.Luma -> {
            val y = luma(r, g, b)
            val kept = smoothstep(key.threshold, key.threshold + max(key.smoothness, MIN_WIDTH), y)
            if (key.keepDark) 1f - kept else kept
        }
    }

    /** Cuánto se desatura un píxel conservado por estar teñido del color clave. */
    fun spillAmount(key: ClipKey.Chroma, r: Float, g: Float, b: Float): Float {
        val d = chromaDistance(key.color, r, g, b)
        return key.spill * (1f - smoothstep(key.similarity, key.similarity + SPILL_RANGE, d))
    }

    const val SPILL_RANGE = 0.25f

    fun chromaDistance(color: Int, r: Float, g: Float, b: Float): Float {
        val kr = ((color shr 16) and 0xFF) / 255f
        val kg = ((color shr 8) and 0xFF) / 255f
        val kb = (color and 0xFF) / 255f
        val dcb = cb(r, g, b) - cb(kr, kg, kb)
        val dcr = cr(r, g, b) - cr(kr, kg, kb)
        return sqrt(dcb * dcb + dcr * dcr)
    }

    fun luma(r: Float, g: Float, b: Float) = 0.299f * r + 0.587f * g + 0.114f * b
    private fun cb(r: Float, g: Float, b: Float) = -0.168736f * r - 0.331264f * g + 0.5f * b
    private fun cr(r: Float, g: Float, b: Float) = 0.5f * r - 0.418688f * g - 0.081312f * b

    private fun smoothstep(edge0: Float, edge1: Float, v: Float): Float {
        val t = ((v - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
