package dev.fotogramia.feature.editor

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Cuándo vibra un deslizador al pasar por su valor neutro (ADR-0023). */
class SliderNeutralTest {

    @Test
    fun cruzarElNeutroEnCualquierSentido() {
        assertThat(crosses(-0.2f, 0.1f, 0f)).isTrue()
        assertThat(crosses(0.3f, -0.1f, 0f)).isTrue()
    }

    @Test
    fun llegarExactoAlNeutro() {
        assertThat(crosses(0.5f, 1f, 1f)).isTrue()
    }

    @Test
    fun salirDelNeutroOMoverseDeUnLadoNoVibra() {
        assertThat(crosses(0f, 0.2f, 0f)).isFalse()
        assertThat(crosses(0.2f, 0.4f, 0f)).isFalse()
        assertThat(crosses(-0.4f, -0.2f, 0f)).isFalse()
    }
}
