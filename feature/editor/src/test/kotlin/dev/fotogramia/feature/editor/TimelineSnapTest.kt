package dev.fotogramia.feature.editor

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import org.junit.Test

class TimelineSnapTest {

    private val project = Project(
        id = "p", name = "p", canvas = Canvas(1080, 1920),
        tracks = listOf(
            Track("main", TrackKind.VIDEO, listOf(Clip("a", "m", 0, 0, 2_000_000), Clip("b", "m", 2_000_000, 0, 3_000_000))),
            Track("txt", TrackKind.TEXT, listOf(Clip("t", "", 1_000_000, 0, 500_000))),
        ),
    )

    @Test
    fun puntosVisiblesSinElClipQueSeMueve() {
        val targets = TimelineSnap.targets(project, "t", playheadUs = 2_500_000, visibleUs = 0L..4_000_000L)
        assertThat(targets).containsExactly(0L, 2_500_000L, 2_000_000L)
    }

    @Test
    fun soloEncajaDentroDelUmbral() {
        val targets = listOf(0L, 2_000_000L)
        assertThat(TimelineSnap.snap(2_080_000, targets, 100_000)).isEqualTo(2_000_000L)
        assertThat(TimelineSnap.snap(2_200_000, targets, 100_000)).isNull()
    }

    @Test
    fun alMoverEncajaElBordeMasCercano() {
        val targets = listOf(2_000_000L)
        // El final (1.95 s + 0.5 s = 2.45 s) queda lejos; el inicio, a 50 ms del punto.
        assertThat(TimelineSnap.snapRange(1_950_000, 500_000, targets, 100_000)).isEqualTo(2_000_000L to 2_000_000L)
        // El final (1.45 + 0.5 = 1.95 s) queda a 50 ms: el inicio se corrige a 1.5 s.
        assertThat(TimelineSnap.snapRange(1_450_000, 500_000, targets, 100_000)).isEqualTo(1_500_000L to 2_000_000L)
        assertThat(TimelineSnap.snapRange(1_000_000, 500_000, targets, 100_000)).isNull()
    }
}
