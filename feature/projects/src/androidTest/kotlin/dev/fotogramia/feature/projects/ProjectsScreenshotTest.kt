package dev.fotogramia.feature.projects

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaRoot
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.core.storage.ProjectSummary
import dev.fotogramia.core.storage.TemplateSummary
import dev.fotogramia.core.testing.Golden
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Regresión visual de la lista de proyectos (Fase 5, bloque E); referencias del S23 Ultra. */
@RunWith(AndroidJUnit4::class)
class ProjectsScreenshotTest {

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

    private fun show(state: ProjectsUiState = this.state, fontScale: Float = 1f) {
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
        rule.waitForIdle()
    }

    @Test
    fun lista() {
        show()
        Golden.check("proyectos-lista", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    /** Hoja "Qué cambió" (Fase 6, bloque G), sobre la superficie de la hoja. */
    @Test
    fun queCambio() {
        rule.setContent {
            FotogramiaRoot {
                Box(Modifier.background(FotogramiaColors.Surface).safeDrawingPadding().padding(top = 24.dp)) { WhatsNewContent(onDismiss = {}) }
            }
        }
        Golden.check("inicio-que-cambio", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun listaVacia() {
        show(ProjectsUiState(loading = false))
        Golden.check("proyectos-vacia", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun listaConLetraAlDoble() {
        show(fontScale = 2f)
        Golden.check("proyectos-letra-doble", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun menuDeOpciones() {
        show()
        rule.onNodeWithContentDescription("Opciones de Viaje").performClick()
        rule.waitForIdle()
        Golden.check("proyectos-menu", rule.onNode(isPopup()).captureToImage().asAndroidBitmap())
    }

    @Test
    fun dialogoDeProyectoNuevo() {
        show()
        rule.onNodeWithText("Más formatos").performClick()
        rule.waitForIdle()
        Golden.check("proyectos-nuevo", rule.onNode(isDialog()).captureToImage().asAndroidBitmap())
    }

    @Test
    fun dialogoDeProyectoDanado() {
        show()
        rule.onNodeWithText("Proyecto dañado").performClick()
        rule.waitForIdle()
        Golden.check("proyectos-danado", rule.onNode(isDialog()).captureToImage().asAndroidBitmap())
    }
}

/** Dos días después de la fecha de modificación de los proyectos de prueba: "Hace 2 días". */
private const val NOW_MS = 1_765_000_000_000L + 2 * 86_400_000L
