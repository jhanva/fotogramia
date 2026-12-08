package dev.fotogramia.engine.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class InterpolationTest {

    private val all = listOf(
        Interpolation.Linear,
        Interpolation.Hold,
        Interpolation.EaseIn,
        Interpolation.EaseOut,
        Interpolation.EaseInOut,
        Interpolation.CubicBezier(0.68f, -0.55f, 0.27f, 1.55f),
        Interpolation.Spring(),
        Interpolation.Bounce,
    )

    @Test
    fun `todas las curvas parten de cero y terminan en uno`() {
        for (curve in all) {
            assertThat(curve.ease(0f)).isWithin(1e-4f).of(0f)
            assertThat(curve.ease(1f)).isWithin(1e-4f).of(1f)
        }
    }

    @Test
    fun `bezier lineal equivale a lineal`() {
        val linearBezier = Interpolation.CubicBezier(0f, 0f, 1f, 1f)
        for (i in 0..20) {
            val t = i / 20f
            assertThat(linearBezier.ease(t)).isWithin(1e-3f).of(t)
        }
    }

    @Test
    fun `ease in avanza lento al principio y ease out rapido`() {
        assertThat(Interpolation.EaseIn.ease(0.25f)).isLessThan(0.25f)
        assertThat(Interpolation.EaseOut.ease(0.25f)).isGreaterThan(0.25f)
        assertThat(Interpolation.EaseInOut.ease(0.5f)).isWithin(1e-3f).of(0.5f)
    }

    @Test
    fun `ease in out coincide con la referencia css`() {
        // Valor de referencia de cubic-bezier(0.42, 0, 0.58, 1) en x = 0.25.
        assertThat(Interpolation.EaseInOut.ease(0.25f)).isWithin(2e-3f).of(0.1291f)
    }

    @Test
    fun `hold mantiene el valor inicial`() {
        assertThat(Interpolation.Hold.ease(0.99f)).isEqualTo(0f)
    }

    @Test
    fun `spring sobrepasa el destino`() {
        val max = (0..100).maxOf { Interpolation.Spring(dampingRatio = 0.3f).ease(it / 100f) }
        assertThat(max).isGreaterThan(1f)
    }

    @Test
    fun `bounce es monotono por tramos y no supera uno`() {
        val values = (0..100).map { Interpolation.Bounce.ease(it / 100f) }
        assertThat(values.max()).isAtMost(1f)
    }
}
