package dev.fotogramia.feature.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.fotogramia.core.designsystem.FotogramiaRoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Contrato de los deslizadores de parámetros (Fase 6, bloque F) sobre el componente real. */
@RunWith(AndroidJUnit4::class)
class ValueSliderTest {

    @get:Rule
    val rule = createComposeRule()

    private var value by mutableFloatStateOf(0f)
    private val commits = mutableListOf<Float>()

    private fun show() {
        rule.setContent {
            FotogramiaRoot {
                ValueSlider("Ganancia", value, -1f..1f, { "%.2f".format(it) }, neutral = 0f) {
                    commits += it
                    value = it
                }
            }
        }
    }

    private val slider = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

    @Test
    fun toqueAlLadoDaUnPasoFinoSinSaltar() {
        show()
        // Tocar cerca del extremo derecho no salta al máximo: avanza un paso.
        rule.onNode(slider).performTouchInput { click(Offset(width * 0.9f, centerY)) }
        rule.waitForIdle()
        assertEquals(0.02f, value, 1e-4f)
    }

    @Test
    fun dobleToqueVuelveAlNeutro() {
        value = 0.5f
        show()
        rule.onNode(slider).performTouchInput { doubleClick(Offset(width * 0.1f, centerY)) }
        rule.waitForIdle()
        assertEquals(0f, value, 0f)
    }

    @Test
    fun arrastreRelativo() {
        show()
        // Un arrastre de un cuarto del ancho mueve un cuarto del rango desde el valor actual, más
        // allá del umbral de toque.
        rule.onNode(slider).performTouchInput {
            swipe(Offset(centerX, centerY), Offset(centerX + width / 4f, centerY), durationMillis = 300)
        }
        rule.waitForIdle()
        assertEquals(1, commits.size)
        assertTrue("valor $value", value in 0.3f..0.5f)
    }

    @Test
    fun restablecerConTalkBack() {
        value = -0.4f
        show()
        val node = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNode()
        rule.runOnIdle { node.config[SemanticsActions.CustomActions].first { it.label == "Restablecer" }.action() }
        rule.waitForIdle()
        assertEquals(0f, value, 0f)
    }
}
