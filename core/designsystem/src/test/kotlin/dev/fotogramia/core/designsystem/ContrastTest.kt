package dev.fotogramia.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import kotlin.math.pow

/**
 * Contraste de las parejas de color que se usan para texto (Fase 5, bloque D), con la fórmula de
 * WCAG 2.x. Texto normal: 4,5:1 (nivel AA). Los controles desactivados están exentos.
 */
class ContrastTest {

    private fun channel(value: Int): Double {
        val c = value / 255.0
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun luminance(color: Color): Double {
        val argb = color.toArgb()
        return 0.2126 * channel((argb shr 16) and 0xFF) + 0.7152 * channel((argb shr 8) and 0xFF) + 0.0722 * channel(argb and 0xFF)
    }

    private fun ratio(a: Color, b: Color): Double {
        val (light, dark) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (light + 0.05) / (dark + 0.05)
    }

    @Test
    fun textoSobreFondosCumpleAA() {
        val c = FotogramiaColors
        val backgrounds = mapOf(
            "Background" to c.Background, "Surface" to c.Surface, "SurfaceRaised" to c.SurfaceRaised, "SurfaceHigh" to c.SurfaceHigh,
        )
        val texts = mapOf(
            "TextPrimary" to c.TextPrimary, "TextSecondary" to c.TextSecondary, "Accent" to c.Accent,
            "Negative" to c.Negative, "Positive" to c.Positive,
        )
        for ((bgName, bg) in backgrounds) {
            for ((textName, text) in texts) {
                assertWithMessage("$textName sobre $bgName").that(ratio(text, bg)).isAtLeast(AA)
            }
        }
        assertWithMessage("OnAccent sobre Accent").that(ratio(c.OnAccent, c.Accent)).isAtLeast(AA)
        for ((name, text) in mapOf("TextPrimary" to c.TextPrimary, "Accent" to c.Accent)) {
            assertWithMessage("$name sobre AccentContainer").that(ratio(text, c.AccentContainer)).isAtLeast(AA)
        }
    }

    @Test
    fun formulaDeReferencia() {
        assertWithMessage("blanco sobre negro").that(ratio(Color.White, Color.Black)).isWithin(0.01).of(21.0)
    }

    private companion object {
        const val AA = 4.5
    }
}
