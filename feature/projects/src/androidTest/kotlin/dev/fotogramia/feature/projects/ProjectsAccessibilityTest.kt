package dev.fotogramia.feature.projects

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fotogramia.core.designsystem.FotogramiaTheme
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
                FotogramiaTheme {
                    ProjectsScreen(
                        state = state, thumbnails = ThumbnailCache(context),
                        onOpen = {}, onOpenDiagnostics = {}, onOpenModels = {}, onCreate = { _, _ -> },
                        onRename = { _, _ -> }, onDuplicate = {}, onDelete = {}, onUseTemplate = {},
                        onDeleteTemplate = {}, onMessageShown = {},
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
        rule.onNodeWithText("Nuevo proyecto").performClick()
        rule.onRoot().tryPerformAccessibilityChecks()
    }

    @Test
    fun conLetraAlDobleSeVenLasAcciones() {
        show(fontScale = 2f)
        rule.onNodeWithText("Nuevo proyecto").assertIsDisplayed()
        rule.onNodeWithContentDescription("Opciones de Viaje").assertIsDisplayed()
    }
}
