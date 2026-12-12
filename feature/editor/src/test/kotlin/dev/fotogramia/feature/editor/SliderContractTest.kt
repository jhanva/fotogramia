package dev.fotogramia.feature.editor

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SliderContractTest {

    private val range = -1f..1f

    @Test
    fun arrastreRelativoSinSaltar() {
        // Media pista hacia la derecha recorre la mitad del rango desde el valor actual.
        assertThat(SliderContract.drag(0f, 50f, 100f, range)).isWithin(1e-6f).of(1f)
        assertThat(SliderContract.drag(-0.5f, 25f, 100f, range)).isWithin(1e-6f).of(0f)
        assertThat(SliderContract.drag(0.9f, 100f, 100f, range)).isEqualTo(1f)
        assertThat(SliderContract.drag(0.3f, 10f, 0f, range)).isEqualTo(0.3f)
    }

    @Test
    fun toqueAvanzaUnPasoFino() {
        assertThat(SliderContract.step(0f, up = true, range)).isWithin(1e-6f).of(0.02f)
        assertThat(SliderContract.step(0f, up = false, range)).isWithin(1e-6f).of(-0.02f)
        assertThat(SliderContract.step(1f, up = true, range)).isEqualTo(1f)
    }

    @Test
    fun pulgarProporcional() {
        assertThat(SliderContract.thumbX(0f, 200f, range)).isWithin(1e-6f).of(100f)
        assertThat(SliderContract.thumbX(-3f, 200f, range)).isEqualTo(0f)
    }
}
