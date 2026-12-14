package dev.fotogramia.core.designsystem

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HapticsTest {

    private val emitted = mutableListOf<HapticFeedbackType>()
    private val feedback = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            emitted += hapticFeedbackType
        }
    }
    private var now = 1_000L
    private val haptics = FotogramiaHaptics(feedback) { now }

    @Test
    fun cadaEventoUsaSuConstanteDeAccion() {
        HapticEvent.entries.forEach { haptics.perform(it); now += 1_000 }
        assertThat(emitted).containsExactly(
            HapticFeedbackType.SegmentTick,
            HapticFeedbackType.GestureThresholdActivate,
            HapticFeedbackType.Confirm,
            HapticFeedbackType.Reject,
            HapticFeedbackType.ToggleOn,
            HapticFeedbackType.ToggleOff,
        ).inOrder()
    }

    @Test
    fun losEncajesSeguidosSeLimitan() {
        haptics.perform(HapticEvent.Snap)
        now += FotogramiaHaptics.SNAP_INTERVAL_MS - 1
        haptics.perform(HapticEvent.Snap)
        now += 1
        haptics.perform(HapticEvent.Snap)
        assertThat(emitted).hasSize(2)
    }

    @Test
    fun losDemasEventosNoSeLimitan() {
        repeat(3) { haptics.perform(HapticEvent.Confirm) }
        assertThat(emitted).hasSize(3)
    }
}
