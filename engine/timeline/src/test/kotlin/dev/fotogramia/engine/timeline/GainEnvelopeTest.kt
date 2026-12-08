package dev.fotogramia.engine.timeline

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.GainEnvelope
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType
import org.junit.Test

class GainEnvelopeTest {

    private val envelope = GainEnvelope(volume = 0.5f, durationUs = 10_000_000, fadeInUs = 2_000_000, fadeOutUs = 4_000_000)

    @Test
    fun `rampas lineales de entrada y salida sobre el volumen`() {
        assertThat(envelope.gainAt(0)).isEqualTo(0f)
        assertThat(envelope.gainAt(1_000_000)).isWithin(1e-4f).of(0.25f)
        assertThat(envelope.gainAt(5_000_000)).isEqualTo(0.5f)
        assertThat(envelope.gainAt(8_000_000)).isWithin(1e-4f).of(0.25f)
        assertThat(envelope.gainAt(10_000_000)).isEqualTo(0f)
    }

    @Test
    fun `sin cambios es unidad`() {
        assertThat(GainEnvelope(1f, 1_000_000, 0, 0).isUnity).isTrue()
        assertThat(envelope.isUnity).isFalse()
    }

    @Test
    fun `los carriles son transparentes en sus huecos`() {
        val a = Clip("a", "m", 0, 0, 3_000_000)
        val b = Clip("b", "m", 2_000_000, 0, 3_000_000, transitionIn = Transition(TransitionType.CROSSFADE, 1_000_000))
        val layout = LaneLayout.of(listOf(a, b), 6_000_000)
        assertThat(layout.laneAlphaAt(Lane.BOTTOM, 1_000_000)).isEqualTo(0f)
        assertThat(layout.laneAlphaAt(Lane.BOTTOM, 2_500_000)).isEqualTo(1f)
        assertThat(layout.laneAlphaAt(Lane.TOP, 5_500_000)).isEqualTo(0f)
        val overlay = LaneLayout.of(listOf(Clip("o", "m", 1_000_000, 0, 1_000_000)), 6_000_000)
        assertThat(overlay.laneAlphaAt(Lane.TOP, 500_000)).isEqualTo(0f)
        assertThat(overlay.laneAlphaAt(Lane.TOP, 1_500_000)).isEqualTo(1f)
    }
}
