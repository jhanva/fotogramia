package dev.fotogramia.engine.rendering

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.ClipKey
import dev.fotogramia.engine.model.ClipMask
import dev.fotogramia.engine.model.MaskShape
import org.junit.Test

class MatteMathTest {

    private val aspect = 16f / 9f

    @Test
    fun `rectangulo y elipse dejan ver el centro y ocultan las esquinas`() {
        for (shape in listOf(MaskShape.RECTANGLE, MaskShape.ELLIPSE)) {
            val mask = ClipMask(shape, width = 0.5f, height = 0.5f, feather = 0f)
            assertThat(MatteMath.maskAlpha(mask, 0.5f, 0.5f, aspect)).isEqualTo(1f)
            assertThat(MatteMath.maskAlpha(mask, 0.05f, 0.05f, aspect)).isEqualTo(0f)
            assertThat(MatteMath.maskAlpha(mask.copy(inverted = true), 0.05f, 0.05f, aspect)).isEqualTo(1f)
        }
        // La esquina del rectángulo queda dentro y la de la elipse fuera.
        assertThat(MatteMath.maskAlpha(ClipMask(MaskShape.RECTANGLE, width = 0.5f, height = 0.5f, feather = 0f), 0.73f, 0.73f, aspect)).isEqualTo(1f)
        assertThat(MatteMath.maskAlpha(ClipMask(MaskShape.ELLIPSE, width = 0.5f, height = 0.5f, feather = 0f), 0.73f, 0.73f, aspect)).isEqualTo(0f)
    }

    @Test
    fun `la lineal deja la mitad superior y gira con la rotacion`() {
        val line = ClipMask(MaskShape.LINEAR, feather = 0f)
        assertThat(MatteMath.maskAlpha(line, 0.5f, 0.2f, aspect)).isEqualTo(1f)
        assertThat(MatteMath.maskAlpha(line, 0.5f, 0.8f, aspect)).isEqualTo(0f)
        // Girada 90 grados en sentido antihorario deja visible la mitad izquierda.
        val turned = line.copy(rotationDegrees = 90f)
        assertThat(MatteMath.maskAlpha(turned, 0.2f, 0.5f, aspect)).isEqualTo(1f)
        assertThat(MatteMath.maskAlpha(turned, 0.8f, 0.5f, aspect)).isEqualTo(0f)
    }

    @Test
    fun `el suavizado crea un borde gradual`() {
        val mask = ClipMask(MaskShape.LINEAR, feather = 0.2f)
        assertThat(MatteMath.maskAlpha(mask, 0.5f, 0.5f, aspect)).isWithin(1e-4f).of(0.5f)
        assertThat(MatteMath.maskAlpha(mask, 0.5f, 0.48f, aspect)).isIn(com.google.common.collect.Range.open(0.5f, 1f))
    }

    @Test
    fun `chroma quita el verde, conserva el rojo y desatura el borde`() {
        val key = ClipKey.Chroma()
        assertThat(MatteMath.keyAlpha(key, 0f, 0.69f, 0.25f)).isEqualTo(0f)
        assertThat(MatteMath.keyAlpha(key, 0.9f, 0.1f, 0.1f)).isEqualTo(1f)
        assertThat(MatteMath.spillAmount(key, 0.9f, 0.1f, 0.1f)).isEqualTo(0f)
        val blueKey = ClipKey.Chroma(ClipKey.BLUE)
        assertThat(MatteMath.keyAlpha(blueKey, 0f, 0.28f, 0.73f)).isEqualTo(0f)
        assertThat(MatteMath.keyAlpha(blueKey, 0f, 0.69f, 0.25f)).isEqualTo(1f)
    }

    @Test
    fun `luma quita oscuros o claros`() {
        val key = ClipKey.Luma(threshold = 0.3f, smoothness = 0.05f)
        assertThat(MatteMath.keyAlpha(key, 0.05f, 0.05f, 0.05f)).isEqualTo(0f)
        assertThat(MatteMath.keyAlpha(key, 0.9f, 0.9f, 0.9f)).isEqualTo(1f)
        val dark = key.copy(keepDark = true)
        assertThat(MatteMath.keyAlpha(dark, 0.05f, 0.05f, 0.05f)).isEqualTo(1f)
        assertThat(MatteMath.keyAlpha(dark, 0.9f, 0.9f, 0.9f)).isEqualTo(0f)
    }
}
