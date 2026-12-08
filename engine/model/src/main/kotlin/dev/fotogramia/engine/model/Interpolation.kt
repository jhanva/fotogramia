package dev.fotogramia.engine.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Curva de interpolación entre dos keyframes. [ease] recibe el progreso lineal en [0, 1] y
 * devuelve el progreso interpolado; spring y bounce pueden salirse de [0, 1].
 */
private const val BEZIER_EPSILON = 1e-5f

@Serializable
sealed interface Interpolation {
    fun ease(t: Float): Float

    @Serializable
    @SerialName("linear")
    data object Linear : Interpolation {
        override fun ease(t: Float) = t.coerceIn(0f, 1f)
    }

    /** Mantiene el valor del keyframe inicial hasta el siguiente. */
    @Serializable
    @SerialName("hold")
    data object Hold : Interpolation {
        override fun ease(t: Float) = if (t >= 1f) 1f else 0f
    }

    @Serializable
    @SerialName("bezier")
    data class CubicBezier(val x1: Float, val y1: Float, val x2: Float, val y2: Float) : Interpolation {
        init {
            require(x1 in 0f..1f && x2 in 0f..1f) { "Las coordenadas x de la curva deben estar en [0, 1]" }
        }

        override fun ease(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            if (x == 0f || x == 1f) return x
            return sampleY(solveForParameter(x))
        }

        private fun sampleX(s: Float) = bezier(s, x1, x2)
        private fun sampleY(s: Float) = bezier(s, y1, y2)

        private fun bezier(s: Float, p1: Float, p2: Float): Float {
            val inv = 1f - s
            return 3f * inv * inv * s * p1 + 3f * inv * s * s * p2 + s * s * s
        }

        private fun derivativeX(s: Float): Float {
            val inv = 1f - s
            return 3f * inv * inv * x1 + 6f * inv * s * (x2 - x1) + 3f * s * s * (1f - x2)
        }

        /** Newton-Raphson con respaldo de bisección: x(s) es monótona porque x1, x2 están en [0, 1]. */
        private fun solveForParameter(x: Float): Float {
            var s = x
            repeat(8) {
                val error = sampleX(s) - x
                if (abs(error) < BEZIER_EPSILON) return s
                val d = derivativeX(s)
                if (abs(d) < 1e-6f) return@repeat
                s -= error / d
            }
            var lo = 0f
            var hi = 1f
            s = x
            repeat(40) {
                val value = sampleX(s)
                if (abs(value - x) < BEZIER_EPSILON) return s
                if (value < x) lo = s else hi = s
                s = (lo + hi) / 2f
            }
            return s
        }
    }

    /** Resorte amortiguado: oscila alrededor del destino y se estabiliza en t = 1. */
    @Serializable
    @SerialName("spring")
    data class Spring(val dampingRatio: Float = 0.5f, val stiffness: Float = 12f) : Interpolation {
        override fun ease(t: Float): Float {
            if (t <= 0f) return 0f
            if (t >= 1f) return 1f
            val zeta = dampingRatio.coerceIn(0.05f, 0.99f)
            val omega = stiffness
            val omegaD = omega * sqrt(1f - zeta * zeta)
            val decay = exp(-zeta * omega * t)
            return 1f - decay * (cos(omegaD * t) + (zeta * omega / omegaD) * sin(omegaD * t))
        }
    }

    /** Rebote al llegar al destino, como una pelota que cae. */
    @Serializable
    @SerialName("bounce")
    data object Bounce : Interpolation {
        override fun ease(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            val n = 7.5625f
            val d = 2.75f
            return when {
                x < 1f / d -> n * x * x
                x < 2f / d -> { val y = x - 1.5f / d; n * y * y + 0.75f }
                x < 2.5f / d -> { val y = x - 2.25f / d; n * y * y + 0.9375f }
                else -> { val y = x - 2.625f / d; n * y * y + 0.984375f }
            }
        }
    }

    companion object {
        val EaseIn = CubicBezier(0.42f, 0f, 1f, 1f)
        val EaseOut = CubicBezier(0f, 0f, 0.58f, 1f)
        val EaseInOut = CubicBezier(0.42f, 0f, 0.58f, 1f)
    }
}
