package dev.fotogramia.engine.export.prerender

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.export.ExportQuality
import dev.fotogramia.engine.model.Background
import dev.fotogramia.engine.model.MasterBus
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType
import dev.fotogramia.engine.model.edit.MainTrack
import org.junit.Assert.assertThrows
import org.junit.Test

class PrerenderPlannerTest {

    private val project = PrerenderFixtures.adProject()
    private val clipUs = PrerenderFixtures.CLIP_US

    private fun keys(p: dev.fotogramia.engine.model.Project, profile: PrerenderProfile = PrerenderProfile()) =
        PrerenderPlanner.plan(p, null, profile).segments.map { it.key }

    @Test
    fun elCasoDeAnuncioSeParteEnCuatroSegmentosContiguosQueCubrenTodo() {
        val plan = PrerenderPlanner.plan(project)
        assertThat(plan.segments).hasSize(4)
        assertThat(plan.segments.first().range.startUs).isEqualTo(0)
        assertThat(plan.segments.last().range.endUs).isEqualTo(project.durationUs)
        plan.segments.zipWithNext().forEach { (a, b) -> assertThat(a.range.endUs).isEqualTo(b.range.startUs) }
        // Los cortes caen en uniones duras de la pista principal.
        assertThat(plan.segments.drop(1).map { it.range.startUs }).containsExactly(2 * clipUs, 4 * clipUs, 6 * clipUs).inOrder()
    }

    @Test
    fun unRestoCortoSeUneAlSegmentoAnterior() {
        val segments = PrerenderPlanner.segmentation(project, targetSegmentUs = 5_000_000)
        assertThat(segments.map { it.durationUs }.all { it >= 2_500_000 }).isTrue()
        assertThat(segments.last().endUs).isEqualTo(project.durationUs)
    }

    @Test
    fun conAtenuacionAutomaticaElProyectoEsUnSoloSegmento() {
        val plan = PrerenderPlanner.plan(PrerenderFixtures.adProject(withDucking = true))
        assertThat(plan.segments).hasSize(1)
        assertThat(plan.segments.single().range).isEqualTo(PrerenderRange(0, project.durationUs))
    }

    @Test
    fun lasTransicionesNoSonPuntosDeCorte() {
        val withTransitions = project.copy(
            tracks = project.tracks.map { track ->
                if (track.id != "main") track else track.copy(
                    clips = MainTrack.relayout(track.clips.map { it.copy(transitionIn = if (it.id == "c0") null else Transition(TransitionType.CROSSFADE, 300_000)) }),
                )
            },
        )
        assertThat(PrerenderPlanner.cutPoints(withTransitions)).isEmpty()
        assertThat(PrerenderPlanner.plan(withTransitions).segments).hasSize(1)
    }

    @Test
    fun elRangoPedidoSeAmplíaALosLimitesDeSegmento() {
        val plan = PrerenderPlanner.plan(project, PrerenderRange(5 * clipUs, 5 * clipUs + 1_000_000))
        assertThat(plan.selected.map { it.index }).containsExactly(2)
        assertThat(plan.coverage).isEqualTo(plan.selected.single().range)
        assertThat(plan.coverage.covers(plan.requested)).isTrue()
        // Todas las claves del proyecto siguen vigentes aunque se pida un rango.
        assertThat(plan.liveKeys).hasSize(4)
    }

    @Test
    fun unRangoQueCruzaDosSegmentosLosSeleccionaAmbos() {
        val plan = PrerenderPlanner.plan(project, PrerenderRange(3 * clipUs, 5 * clipUs))
        assertThat(plan.selected.map { it.index }).containsExactly(1, 2).inOrder()
    }

    @Test
    fun unRangoFueraDelProyectoSeRechaza() {
        assertThrows(NothingToPrerenderException::class.java) { PrerenderPlanner.plan(project, PrerenderRange(50_000_000, 60_000_000)) }
        assertThrows(NothingToPrerenderException::class.java) { PrerenderPlanner.plan(project.copy(tracks = emptyList())) }
    }

    @Test
    fun lasClavesSonEstablesParaElMismoDocumento() {
        assertThat(keys(project)).isEqualTo(keys(project))
        assertThat(keys(project).toSet()).hasSize(4)
    }

    @Test
    fun editarUnTextoInvalidaSoloSuSegmento() {
        val edited = PrerenderFixtures.editText(project, "t2", "Compra hoy")
        val before = keys(project)
        val after = keys(edited)
        assertThat(after.take(3)).isEqualTo(before.take(3))
        assertThat(after[3]).isNotEqualTo(before[3])
    }

    @Test
    fun editarUnTextoQueCruzaUnLimiteInvalidaLosDosSegmentos() {
        val edited = PrerenderFixtures.editText(project, "t1", "Mañana")
        val before = keys(project)
        val after = keys(edited)
        assertThat(after[0]).isNotEqualTo(before[0])
        assertThat(after[1]).isNotEqualTo(before[1])
        assertThat(after[2]).isEqualTo(before[2])
        assertThat(after[3]).isEqualTo(before[3])
    }

    @Test
    fun lasDependenciasGlobalesInvalidanTodosLosSegmentos() {
        val before = keys(project)
        val louder = project.copy(master = MasterBus(gainDb = 3f))
        val red = project.copy(background = Background.Solid(0xFFFF0000.toInt()))
        val larger = project.copy(canvas = project.canvas.copy(width = 720, height = 1280))
        for (changed in listOf(louder, red, larger)) {
            assertThat(keys(changed).intersect(before.toSet())).isEmpty()
        }
        // También el perfil de codificación y su sal.
        assertThat(keys(project, PrerenderProfile(salt = "2")).intersect(before.toSet())).isEmpty()
        assertThat(keys(project, PrerenderProfile(quality = ExportQuality.HIGH)).intersect(before.toSet())).isEmpty()
    }

    @Test
    fun cambiarElMedioQueUsaUnSegmentoInvalidaSoloEseSegmento() {
        val other = PrerenderFixtures.video.copy(id = "v2", fingerprint = "f-v2", uri = "file:///otro.mp4")
        val changed = project.copy(
            media = project.media + other,
            tracks = project.tracks.map { track ->
                if (track.id != "main") track else track.copy(clips = track.clips.map { if (it.id == "c6") it.copy(mediaId = "v2") else it })
            },
        )
        val before = keys(project)
        val after = keys(changed)
        assertThat(after.take(3)).isEqualTo(before.take(3))
        assertThat(after[3]).isNotEqualTo(before[3])
    }

    @Test
    fun loQueNoCambiaLaComposicionNoInvalidaNada() {
        val before = keys(project)
        val renamed = project.copy(
            id = "otro",
            name = "Otro nombre",
            media = project.media + PrerenderFixtures.video.copy(id = "sin-uso", fingerprint = "x"),
            tracks = project.tracks.map { it.copy(locked = true, name = "pista") },
        )
        assertThat(keys(renamed)).isEqualTo(before)
    }

    @Test
    fun reordenarDentroDeUnSegmentoSoloInvalidaEseSegmento() {
        // Se invierte el orden de los dos primeros cortes, que forman el primer segmento: los demás no cambian.
        val shifted = project.copy(
            tracks = project.tracks.map { track ->
                if (track.id != "main") track else track.copy(clips = MainTrack.relayout(listOf(track.clips[1], track.clips[0]) + track.clips.drop(2)))
            },
        )
        val before = keys(project)
        val after = keys(shifted)
        assertThat(after.drop(1)).isEqualTo(before.drop(1))
        assertThat(after[0]).isNotEqualTo(before[0])
    }

    @Test
    fun laClaveSoloAceptaHexadecimalDe64() {
        assertThrows(IllegalArgumentException::class.java) { PrerenderKey("../../x") }
        assertThat(keys(project).all { it.value.length == 64 }).isTrue()
    }
}
