package dev.fotogramia.engine.timeline

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType
import org.junit.Test

class LaneLayoutTest {

    private val a = Clip("a", "m", timelineStartUs = 0, sourceStartUs = 0, sourceDurationUs = 3_000_000)
    private val b = Clip(
        "b", "m", timelineStartUs = 2_000_000, sourceStartUs = 0, sourceDurationUs = 3_000_000,
        transitionIn = Transition(TransitionType.CROSSFADE, 1_000_000),
    )
    private val c = Clip(
        "c", "m", timelineStartUs = 5_000_000, sourceStartUs = 0, sourceDurationUs = 2_000_000,
    )
    private val layout = LaneLayout.of(listOf(c, a, b), totalDurationUs = 7_000_000)

    @Test
    fun `el cuerpo de cada clip va arriba y la cola del saliente abajo`() {
        assertThat(layout.top).containsExactly(
            LaneSegment.Part(a, 0, 2_000_000),
            LaneSegment.Part(b, 2_000_000, 5_000_000),
            LaneSegment.Part(c, 5_000_000, 7_000_000),
        ).inOrder()
        assertThat(layout.bottom).containsExactly(
            LaneSegment.Gap(0, 2_000_000),
            LaneSegment.Part(a, 2_000_000, 3_000_000),
            LaneSegment.Gap(3_000_000, 4_000_000),
        ).inOrder()
        assertThat(layout.needsSecondLane).isTrue()
        val tail = layout.bottom[1] as LaneSegment.Part
        assertThat(tail.isTail).isTrue()
        assertThat(tail.offsetInClipUs).isEqualTo(2_000_000)
    }

    @Test
    fun `sin transiciones todo queda en un carril`() {
        val plain = LaneLayout.of(listOf(a.copy(sourceDurationUs = 2_000_000), b.copy(transitionIn = null)), totalDurationUs = 5_000_000)
        assertThat(plain.needsSecondLane).isFalse()
        assertThat(plain.top.map { it.durationUs }).containsExactly(2_000_000L, 3_000_000L).inOrder()
    }

    @Test
    fun `ambos carriles cubren la duracion total`() {
        assertThat(layout.top.sumOf { it.durationUs }).isEqualTo(7_000_000)
        assertThat(layout.bottom.sumOf { it.durationUs }).isEqualTo(7_000_000)
    }

    @Test
    fun `la opacidad del carril superior sigue el fundido`() {
        assertThat(layout.topAlphaAt(1_000_000)).isEqualTo(1f)
        assertThat(layout.topAlphaAt(2_500_000)).isWithin(1e-6f).of(0.5f)
        assertThat(layout.topAlphaAt(4_000_000)).isEqualTo(1f)
        assertThat(layout.laneAlphaAt(Lane.BOTTOM, 2_500_000)).isEqualTo(1f)
        assertThat(layout.laneAlphaAt(Lane.BOTTOM, 3_500_000)).isEqualTo(0f)
    }

    @Test
    fun `fundido con el clip entrante en el carril superior`() {
        val d = c.copy(timelineStartUs = 4_000_000, transitionIn = Transition(TransitionType.CROSSFADE, 1_000_000))
        val layout = LaneLayout.of(listOf(a, b, d), totalDurationUs = 6_000_000)
        assertThat(layout.topAlphaAt(4_250_000)).isWithin(1e-6f).of(0.25f)
    }

    @Test
    fun `transiciones encadenadas dejan las colas sin solaparse`() {
        val d = c.copy(timelineStartUs = 4_000_000, sourceDurationUs = 3_000_000, transitionIn = Transition(TransitionType.PUSH_LEFT, 1_000_000))
        val chained = LaneLayout.of(listOf(a, b, d), totalDurationUs = 7_000_000)
        assertThat(chained.bottom.filterIsInstance<LaneSegment.Part>().map { it.clip.id to it.startUs })
            .containsExactly("a" to 2_000_000L, "b" to 4_000_000L).inOrder()
        assertThat(chained.top.filterIsInstance<LaneSegment.Part>().map { it.durationUs })
            .containsExactly(2_000_000L, 2_000_000L, 3_000_000L).inOrder()
    }

    @Test
    fun `la cortinilla no cambia la opacidad`() {
        val wipe = b.copy(transitionIn = Transition(TransitionType.WIPE_LEFT, 1_000_000))
        val layout = LaneLayout.of(listOf(a, wipe), totalDurationUs = 5_000_000)
        assertThat(layout.topAlphaAt(2_500_000)).isEqualTo(1f)
    }
}
