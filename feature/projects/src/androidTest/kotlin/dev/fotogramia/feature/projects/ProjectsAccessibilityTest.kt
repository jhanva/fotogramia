package dev.fotogramia.feature.projects

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fotogramia.core.designsystem.FotogramiaRoot
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.core.storage.ProjectSummary
import dev.fotogramia.core.storage.TemplateSummary
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Lista de proyectos con los chequeos automáticos de accesibilidad (Fase 5, bloque D): etiquetas,
 * áreas táctiles y contraste, también con la letra al doble de tamaño.
 */
@RunWith(AndroidJUnit4::class)
class ProjectsAccessibilityTest {

    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private val state = ProjectsUiState(
        projects = listOf(
            ProjectSummary("p1", "Viaje", 12_000_000, 3, 1_765_000_000_000, 1080, 1920),
            ProjectSummary("p2", "Proyecto dañado", 0, 0, 1_765_000_000_000, 0, 0, damaged = true),
        ),
        templates = listOf(TemplateSummary("t1", "Plantilla", 1080, 1920, 2)),
        loading = false,
    )

    private fun show(fontScale: Float = 1f) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                FotogramiaRoot {
                    ProjectsScreen(
                        state = state, thumbnails = ThumbnailCache(context),
                        onOpen = {}, onOpenSettings = {}, onCreate = { _, _ -> },
                        onRename = { _, _ -> }, onDuplicate = {}, onDelete = {}, onUseTemplate = {},
                        onDeleteTemplate = {}, onMessageShown = {}, nowMs = { NOW_MS },
                    )
                }
            }
        }
    }

    @Test
    fun listaYDialogosPasanLosChequeos() {
        rule.enableAccessibilityChecks()
        show()
        rule.onRoot().tryPerformAccessibilityChecks()
        rule.onNodeWithContentDescription("Opciones de Viaje").performClick()
        rule.onRoot().tryPerformAccessibilityChecks()
        rule.onNodeWithText("Renombrar").performClick()
        rule.onRoot().tryPerformAccessibilityChecks()
    }

    @Test
    fun nuevoProyectoPasaLosChequeos() {
        rule.enableAccessibilityChecks()
        show()
        rule.onNodeWithText("Más formatos").performClick()
        rule.onRoot().tryPerformAccessibilityChecks()
    }

    @Test
    fun queCambioPasaLosChequeos() {
        rule.enableAccessibilityChecks()
        rule.setContent { FotogramiaRoot { WhatsNewContent(onDismiss = {}) } }
        rule.onRoot().tryPerformAccessibilityChecks()
    }

    @Test
    fun conLetraAlDobleSeVenLasAcciones() {
        show(fontScale = 2f)
        rule.onNodeWithText("Más formatos").assertIsDisplayed()
        rule.onNodeWithContentDescription("Ajustes").assertIsDisplayed()
        // Con letra grande los recientes quedan más abajo: se llega desplazando la cuadrícula.
        // El primer contenedor desplazable es la cuadrícula; el segundo, la fila de plantillas.
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasContentDescription("Opciones de Viaje"))
        rule.onNodeWithContentDescription("Opciones de Viaje").assertIsDisplayed()
    }
}

/** Dos días después de la fecha de modificación de los proyectos de prueba: "Hace 2 días". */
private const val NOW_MS = 1_765_000_000_000L + 2 * 86_400_000L
