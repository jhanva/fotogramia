package dev.fotogramia.engine.playback

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import dev.fotogramia.engine.timeline.CadenceStrategy
import org.junit.runner.Description
import org.junit.runner.notification.RunListener

/**
 * Elige la variante de cadencia de la vista previa (ver [CadenceStrategy]) para toda una corrida de
 * instrumentación, sin tocar las pruebas que se ejecutan: cualquier prueba que cree un
 * `CompositionPreviewEngine` en el mismo proceso compila con esa variante.
 *
 * Se activa con `-e listener dev.fotogramia.engine.playback.CadenciaVarianteListener` y se configura con
 * `-e cadencia.variante effect|early+effect|early`; con Gradle, los mismos nombres con el prefijo
 * `-Pandroid.testInstrumentationRunnerArguments.`. Sin `cadencia.variante` no cambia nada (variante
 * verificada). Un valor desconocido falla la corrida: una medición con la variante equivocada no sirve.
 * Deja en el registro la línea `CADENCIA_VARIANTE` con la variante efectiva de cada prueba.
 */
class CadenciaVarianteListener : RunListener() {

    override fun testRunStarted(description: Description) {
        val requested = InstrumentationRegistry.getArguments().getString(ARGUMENT)?.takeIf { it.isNotBlank() }
        if (requested != null) {
            require(CadenceStrategy.values().any { it.id.equals(requested.trim(), ignoreCase = true) }) {
                "Variante de cadencia desconocida: $requested (válidas: ${CadenceStrategy.values().joinToString { it.id }})"
            }
            System.setProperty(CadenceStrategy.PROPERTY, requested.trim())
        }
        Log.i(TAG, "CADENCIA_VARIANTE corrida=${CadenceStrategy.configured().id} pedida=${requested ?: "(ninguna)"}")
    }

    override fun testStarted(description: Description) {
        Log.i(TAG, "CADENCIA_VARIANTE prueba=${description.displayName} variante=${CadenceStrategy.configured().id}")
    }

    companion object {
        const val ARGUMENT = "cadencia.variante"
        private const val TAG = "FotogramiaCadencia"
    }
}
