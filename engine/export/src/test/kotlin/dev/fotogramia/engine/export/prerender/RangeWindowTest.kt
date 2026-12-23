package dev.fotogramia.engine.export.prerender

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType
import dev.fotogramia.engine.model.edit.MainTrack
import org.junit.Assert.assertThrows
import org.junit.Test

class RangeWindowTest {

    private val project = PrerenderFixtures.adProject()
    private val clipUs = PrerenderFixtures.CLIP_US

    @Test
    fun laVentanaDeUnRangoEmpiezaEnCeroYEsValida() {
        val window = RangeWindow.of(project, 2 * clipUs, 4 * clipUs)
        assertThat(ProjectValidator.validate(window)).isEmpty()
        assertThat(window.mainTrack!!.clips.map { it.id }).containsExactly("c2", "c3").inOrder()
        assertThat(window.mainTrack!!.clips.first().timelineStartUs).isEqualTo(0)
        assertThat(window.durationUs).isAtLeast(2 * clipUs)
    }

    @Test
    fun laVelocidadYLaFuenteDeLosClipsNoCambian() {
        val window = RangeWindow.of(project, 2 * clipUs, 4 * clipUs)
        val original = project.mainTrack!!.clips[2]
        val copy = window.mainTrack!!.clips.first()
        assertThat(copy.speed).isEqualTo(2.5)
        assertThat(copy.sourceStartUs).isEqualTo(original.sourceStartUs)
        assertThat(copy.timelineDurationUs).isEqualTo(clipUs)
    }

    @Test
    fun unTextoQueCruzaElLimiteSeDivideYSusTrozosSumanLoMismo() {
        // El texto "Solo hoy" va de 4,0 a 6,0 s y el corte cae en 4,28 s.
        val cut = 2 * clipUs
        val before = RangeWindow.of(project, 0, cut)
        val after = RangeWindow.of(project, cut, project.durationUs)
        val first = before.tracks.first { it.id == "text" }.clips.single { it.id == "t1" }
        val second = after.tracks.first { it.id == "text" }.clips.single { it.id == "t1~$cut" }
        assertThat(first.timelineStartUs).isEqualTo(4_000_000)
        assertThat(first.timelineDurationUs + second.timelineDurationUs).isEqualTo(2_000_000)
        assertThat(second.timelineStartUs).isEqualTo(0)
        // La entrada del texto queda en la primera parte y la salida en la segunda.
        assertThat(second.text!!.animationIn).isNull()
        assertThat(first.text!!.animationOut).isNull()
    }

    @Test
    fun cadaClipCaeEnUnaSolaVentanaDeUnaParticionContigua() {
        val bounds = listOf(0L, 2 * clipUs, 5 * clipUs, project.durationUs)
        val windows = bounds.zipWithNext { a, b -> RangeWindow.of(project, a, b) }
        for (id in listOf("a0", "a1", "t0", "t1", "t2")) {
            val total = windows.sumOf { w -> w.tracks.flatMap { it.clips }.filter { it.id == id || it.id.startsWith("$id~") }.sumOf { it.timelineDurationUs } }
            val original = project.tracks.flatMap { it.clips }.first { it.id == id }.timelineDurationUs
            assertThat(total).isEqualTo(original)
        }
        assertThat(windows.sumOf { it.mainTrack!!.clips.size }).isEqualTo(PrerenderFixtures.CLIP_COUNT)
    }

    @Test
    fun unTrozoMasCortoQueUnCuadroNoSeDivideYVaAlLadoDelPuntoMedio() {
        val cut = 2 * clipUs
        // Un texto que apenas rebasa el corte: 10 ms de 1 s.
        val sliver = PrerenderFixtures.text("s", cut - 990_000, 1_000_000, "x")
        val withSliver = project.copy(tracks = project.tracks + Track("text2", TrackKind.TEXT, listOf(sliver)))
        val before = RangeWindow.of(withSliver, 0, cut)
        val after = RangeWindow.of(withSliver, cut, withSliver.durationUs)
        assertThat(before.tracks.first { it.id == "text2" }.clips.map { it.id }).containsExactly("s")
        assertThat(after.tracks.flatMap { it.clips }.map { it.id }.filter { it.startsWith("s") }).isEmpty()
    }

    @Test
    fun noSePuedeCortarDentroDeUnaTransicion() {
        val withTransition = project.copy(
            tracks = project.tracks.map { track ->
                if (track.id != "main") track else {
                    val clips = track.clips.mapIndexed { i, c -> if (i == 3) c.copy(transitionIn = Transition(TransitionType.CROSSFADE, 400_000)) else c }
                    track.copy(clips = MainTrack.relayout(clips))
                }
            },
        )
        val overlapStart = withTransition.mainTrack!!.clips[3].timelineStartUs
        assertThat(RangeWindow.isCuttable(withTransition, overlapStart + 100_000)).isFalse()
        assertThat(RangeWindow.isCuttable(withTransition, overlapStart - 1)).isTrue()
        assertThrows(IllegalArgumentException::class.java) { RangeWindow.of(withTransition, 0, overlapStart + 100_000) }
        // Una ventana que contiene la transición completa la conserva.
        val window = RangeWindow.of(withTransition, 2 * clipUs, 5 * clipUs)
        assertThat(ProjectValidator.validate(window)).isEmpty()
        assertThat(window.mainTrack!!.clips.count { it.transitionIn != null }).isEqualTo(1)
    }

    @Test
    fun lasAnclasSeQuitan() {
        val anchored = project.copy(
            tracks = project.tracks.map { if (it.id == "voice") it.copy(clips = it.clips.map { c -> c.copy(anchor = dev.fotogramia.engine.model.ClipAnchor("c1")) }) else it },
        )
        val window = RangeWindow.of(anchored, 0, 2 * clipUs)
        assertThat(window.tracks.flatMap { it.clips }.all { it.anchor == null }).isTrue()
    }

    @Test
    fun unRangoSinClipsPrincipalesSeRechaza() {
        assertThrows(IllegalArgumentException::class.java) { RangeWindow.of(project, 20_000_000, 21_000_000) }
        assertThrows(IllegalArgumentException::class.java) { RangeWindow.of(project, 5, 5) }
    }

    @Test
    fun laVentanaNoCambiaElProyectoOriginal() {
        val before = project
        RangeWindow.of(project, clipUs, 3 * clipUs)
        assertThat(project).isEqualTo(before)
    }
}
