package dev.fotogramia.engine.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AnimatedValueTest {

    @Test
    fun `sin keyframes devuelve la constante`() {
        assertThat(AnimatedValue.of(0.7f).valueAt(123)).isEqualTo(0.7f)
    }

    @Test
    fun `interpola linealmente y mantiene los extremos`() {
        val value = AnimatedValue(
            keyframes = listOf(Keyframe(1_000_000, 0f), Keyframe(3_000_000, 1f)),
        )
        assertThat(value.valueAt(0)).isEqualTo(0f)
        assertThat(value.valueAt(2_000_000)).isWithin(1e-6f).of(0.5f)
        assertThat(value.valueAt(5_000_000)).isEqualTo(1f)
    }

    @Test
    fun `cada tramo usa la interpolacion de su keyframe inicial`() {
        val value = AnimatedValue(
            keyframes = listOf(
                Keyframe(0, 0f, Interpolation.Hold),
                Keyframe(1_000_000, 1f, Interpolation.Linear),
                Keyframe(2_000_000, 3f),
            ),
        )
        assertThat(value.valueAt(900_000)).isEqualTo(0f)
        assertThat(value.valueAt(1_500_000)).isWithin(1e-6f).of(2f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rechaza keyframes desordenados`() {
        AnimatedValue(keyframes = listOf(Keyframe(2, 0f), Keyframe(1, 1f)))
    }
}
