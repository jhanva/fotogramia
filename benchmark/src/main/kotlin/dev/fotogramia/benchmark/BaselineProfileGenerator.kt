package dev.fotogramia.benchmark

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Genera el perfil de referencia de la app: arranque y lista de proyectos. No abre el editor,
 * porque crear un proyecto en cada iteración dejaría proyectos de prueba en el teléfono.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generar() = rule.collect(packageName = PACKAGE, includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()
        waitForProjects()
    }
}

internal const val PACKAGE = "dev.fotogramia.editor"

/** Espera a que la pantalla de proyectos muestre el botón de proyecto nuevo. */
internal fun MacrobenchmarkScope.waitForProjects() {
    check(device.wait(Until.hasObject(By.text("Nuevo proyecto")), 10_000)) { "No apareció la lista de proyectos" }
}
