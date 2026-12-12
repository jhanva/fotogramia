package dev.fotogramia.core.designsystem

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * Mapa háptico único de la app (ADR-0023). Solo los cambios de estado con significado vibran; el
 * desplazamiento continuo nunca. Usa las constantes de acción de Android, que el sistema adapta a
 * cada motor de vibración y que respetan el ajuste del usuario.
 */
enum class HapticEvent(internal val type: HapticFeedbackType) {
    /** Un valor encaja en un punto: corte, marca, cabezal o el neutro de un deslizador. */
    Snap(HapticFeedbackType.SegmentTick),

    /** Un elemento se levanta para moverlo tras una pulsación larga. */
    Lift(HapticFeedbackType.GestureThresholdActivate),

    /** Se aplica un panel o termina una tarea larga. */
    Confirm(HapticFeedbackType.Confirm),

    /** La operación no es posible. */
    Reject(HapticFeedbackType.Reject),

    /** Se activa o desactiva una opción. */
    ToggleOn(HapticFeedbackType.ToggleOn),
    ToggleOff(HapticFeedbackType.ToggleOff),
}

/**
 * Emite los eventos de [HapticEvent]. Los encajes seguidos (al arrastrar rápido por varias marcas)
 * se limitan a uno cada [SNAP_INTERVAL_MS] para que no se vuelvan un zumbido.
 */
class FotogramiaHaptics(
    private val feedback: HapticFeedback,
    private val clock: () -> Long = SystemClock::uptimeMillis,
) {
    private var lastSnapAt = Long.MIN_VALUE

    fun perform(event: HapticEvent) {
        if (event == HapticEvent.Snap) {
            val now = clock()
            if (lastSnapAt != Long.MIN_VALUE && now - lastSnapAt < SNAP_INTERVAL_MS) return
            lastSnapAt = now
        }
        feedback.performHapticFeedback(event.type)
    }

    companion object {
        const val SNAP_INTERVAL_MS = 60L
    }
}

@Composable
fun rememberHaptics(): FotogramiaHaptics {
    val feedback = LocalHapticFeedback.current
    return remember(feedback) { FotogramiaHaptics(feedback) }
}
