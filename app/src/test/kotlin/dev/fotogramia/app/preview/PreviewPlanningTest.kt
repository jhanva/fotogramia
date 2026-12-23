package dev.fotogramia.app.preview

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.feature.editor.PreviewMode
import dev.fotogramia.feature.editor.PreviewResolution
import dev.fotogramia.feature.editor.PreviewSegment
import dev.fotogramia.feature.editor.PreviewSegmentStatus
import dev.fotogramia.feature.editor.PreviewSettings
import org.junit.Test

class PreviewPlanningTest {

    private fun settings(mode: PreviewMode, resolution: PreviewResolution) = PreviewSettings(mode, resolution)

    // --- política de modo y resolución ---

    @Test
    fun calidadNoDegradaYRespetaElTopeElegido() {
        assertThat(PreviewPlanner.plan(settings(PreviewMode.QUALITY, PreviewResolution.ORIGINAL), null).proxySide).isNull()
        assertThat(PreviewPlanner.plan(settings(PreviewMode.QUALITY, PreviewResolution.P720), null).proxySide).isEqualTo(720)
    }

    @Test
    fun rendimientoConResolucionOriginalUsaProxiesDe720() {
        assertThat(PreviewPlanner.plan(settings(PreviewMode.PERFORMANCE, PreviewResolution.ORIGINAL), null).proxySide).isEqualTo(720)
        assertThat(PreviewPlanner.plan(settings(PreviewMode.PERFORMANCE, PreviewResolution.P480), null).proxySide).isEqualTo(480)
        assertThat(PreviewPlanner.plan(settings(PreviewMode.PERFORMANCE, PreviewResolution.P1080), null).proxySide).isEqualTo(1080)
    }

    @Test
    fun automaticoParteDelTopeYBajaSoloConElEscalonMedido() {
        val auto = settings(PreviewMode.AUTO, PreviewResolution.P1080)
        assertThat(PreviewPlanner.plan(auto, null).proxySide).isEqualTo(1080)
        assertThat(PreviewPlanner.plan(auto, 720).proxySide).isEqualTo(720)
        assertThat(PreviewPlanner.plan(settings(PreviewMode.AUTO, PreviewResolution.ORIGINAL), null).proxySide).isNull()
    }

    @Test
    fun elPrerenderUsaElTopeNuncaElEscalonAutomaticoYEnCalidadTasaAlta() {
        val auto = PreviewPlanner.plan(settings(PreviewMode.AUTO, PreviewResolution.P1080), autoSide = 480)
        assertThat(auto.prerender).isEqualTo(PrerenderSpec(shortSide = 1080, high = false))
        val quality = PreviewPlanner.plan(settings(PreviewMode.QUALITY, PreviewResolution.ORIGINAL), null)
        assertThat(quality.prerender).isEqualTo(PrerenderSpec(shortSide = null, high = true))
        val performance = PreviewPlanner.plan(settings(PreviewMode.PERFORMANCE, PreviewResolution.ORIGINAL), null)
        assertThat(performance.prerender).isEqualTo(PrerenderSpec(shortSide = 720, high = false))
    }

    @Test
    fun elEscalonDeBajadaRespetaElTopeYTerminaEnElMasBajo() {
        assertThat(PreviewPlanner.stepDown(current = null, cap = null)).isEqualTo(1080)
        assertThat(PreviewPlanner.stepDown(current = 1080, cap = null)).isEqualTo(720)
        assertThat(PreviewPlanner.stepDown(current = 720, cap = null)).isEqualTo(480)
        assertThat(PreviewPlanner.stepDown(current = 480, cap = null)).isNull()
        // Con tope de 720 no se sube a 1080.
        assertThat(PreviewPlanner.stepDown(current = 720, cap = 720)).isEqualTo(480)
        assertThat(PreviewPlanner.stepDown(current = null, cap = 720)).isEqualTo(720)
    }

    @Test
    fun laResolucionActivaSoloSeNombraSiEsUnaDeLasOfrecidas() {
        assertThat(PreviewPlanner.resolutionOf(null)).isEqualTo(PreviewResolution.ORIGINAL)
        assertThat(PreviewPlanner.resolutionOf(720)).isEqualTo(PreviewResolution.P720)
        assertThat(PreviewPlanner.resolutionOf(540)).isNull()
    }

    // --- clips que se convierten ---

    private fun media(id: String, kind: MediaKind, w: Int, h: Int) =
        MediaRef(id, "content://m/$id", kind, durationUs = 10_000_000, width = w, height = h)

    private fun clip(id: String, mediaId: String, start: Long, reversed: Boolean = false) =
        Clip(id, mediaId, timelineStartUs = start, sourceStartUs = 0, sourceDurationUs = 2_000_000, reversed = reversed)

    @Test
    fun soloSeMarcanLosClipsDeVideoMasGrandesQueElProxy() {
        val project = Project(
            id = "p",
            name = "p",
            canvas = Canvas(1080, 1920),
            media = listOf(media("big", MediaKind.VIDEO, 3840, 2160), media("small", MediaKind.VIDEO, 640, 360), media("img", MediaKind.IMAGE, 4000, 3000)),
            tracks = listOf(
                Track(
                    "v",
                    TrackKind.VIDEO,
                    listOf(clip("a", "big", 0), clip("b", "small", 2_000_000), clip("c", "img", 4_000_000), clip("d", "big", 6_000_000, reversed = true)),
                ),
            ),
        )
        assertThat(PreviewPlanner.proxyClipRanges(project, 720)).containsExactly(TimeRange(0, 2_000_000))
        // Con 360 de lado, el medio de 640x360 ya no es más grande que el proxy.
        assertThat(PreviewPlanner.proxyClipRanges(project, 360)).containsExactly(TimeRange(0, 2_000_000))
    }

    // --- composición de tramos ---

    private fun r(a: Long, b: Long) = TimeRange(a, b)

    @Test
    fun preparadoGanaAProcesandoYProcesandoAInsuficiente() {
        val segments = StatusComposer.compose(
            durationUs = 10_000_000,
            ready = listOf(r(0, 4_000_000)),
            processing = listOf(r(2_000_000, 6_000_000)),
            insufficient = listOf(r(5_000_000, 8_000_000)),
        )
        assertThat(segments).containsExactly(
            PreviewSegment(0, 4_000_000, PreviewSegmentStatus.READY),
            PreviewSegment(4_000_000, 6_000_000, PreviewSegmentStatus.PROCESSING),
            PreviewSegment(6_000_000, 8_000_000, PreviewSegmentStatus.INSUFFICIENT),
        ).inOrder()
    }

    @Test
    fun elTiempoSinDatoNoGeneraTramoYSeRecortaALaDuracion() {
        val segments = StatusComposer.compose(
            durationUs = 5_000_000,
            ready = listOf(r(1_000_000, 2_000_000), r(2_000_000, 3_000_000), r(4_000_000, 9_000_000)),
            processing = emptyList(),
            insufficient = emptyList(),
        )
        assertThat(segments).containsExactly(
            PreviewSegment(1_000_000, 3_000_000, PreviewSegmentStatus.READY),
            PreviewSegment(4_000_000, 5_000_000, PreviewSegmentStatus.READY),
        ).inOrder()
        assertThat(StatusComposer.compose(0, listOf(r(0, 1)), emptyList(), emptyList())).isEmpty()
    }

    // --- medidor de carga ---

    /** Reproduce `seconds` de reloj a [ratio] del tiempo real, con una muestra cada 100 ms. */
    private fun LoadMeter.play(startUs: Long, wallStart: Long, seconds: Int, ratio: Double): Pair<Long, Long> {
        var wall = wallStart
        var pos = startUs
        repeat(seconds * 10) {
            wall += 100
            pos += (100_000 * ratio).toLong()
            onSample(wall, pos, playing = true, live = true)
        }
        return pos to wall
    }

    @Test
    fun unTramoQueAvanzaATiempoRealNoSeMarcaInsuficiente() {
        val meter = LoadMeter()
        meter.onSample(0, 0, playing = true, live = true)
        meter.play(0, 0, seconds = 5, ratio = 1.0)
        assertThat(meter.insufficient()).isEmpty()
        assertThat(meter.shouldStepDown(10_000)).isFalse()
    }

    @Test
    fun unTramoLentoSeMarcaInsuficienteYTrasTresTramosPideBajar() {
        val meter = LoadMeter()
        meter.onSample(0, 0, playing = true, live = true)
        meter.play(0, 0, seconds = 12, ratio = 0.5)
        assertThat(meter.insufficient()).isNotEmpty()
        assertThat(meter.shouldStepDown(12_000)).isTrue()
        meter.markStepped(12_000)
        assertThat(meter.insufficient()).isEmpty()
        // Enfriamiento: justo después de bajar no vuelve a pedirlo aunque siga lento.
        meter.onSample(12_100, 6_000_000, playing = true, live = true)
        meter.play(6_000_000, 12_100, seconds = 8, ratio = 0.4)
        assertThat(meter.shouldStepDown(13_000)).isFalse()
    }

    @Test
    fun elArranqueYLosSaltosNoCuentanComoCarga() {
        val meter = LoadMeter()
        meter.onSample(0, 0, playing = true, live = true)
        // 600 ms de arranque quieto (dentro del calentamiento) y un salto grande hacia delante.
        meter.onSample(300, 0, playing = true, live = true)
        meter.onSample(600, 0, playing = true, live = true)
        meter.onSample(700, 30_000_000, playing = true, live = true)
        assertThat(meter.insufficient()).isEmpty()
    }

    @Test
    fun sinReproducirONoEnVivoNoSeMideNada() {
        val meter = LoadMeter()
        meter.onSample(0, 0, playing = false, live = true)
        meter.play(0, 0, seconds = 1, ratio = 0.0)
        assertThat(meter.insufficient()).isEmpty()
        val derived = LoadMeter()
        derived.onSample(0, 0, playing = true, live = false)
        repeat(60) { derived.onSample(100L * (it + 1), 0, playing = true, live = false) }
        assertThat(derived.insufficient()).isEmpty()
    }

    @Test
    fun unaPasadaNuevaPorUnTramoSustituyeALaAnterior() {
        val meter = LoadMeter()
        meter.onSample(0, 0, playing = true, live = true)
        val (_, wall) = meter.play(0, 0, seconds = 3, ratio = 0.3)
        assertThat(meter.insufficient()).isNotEmpty()
        // Se vuelve a empezar desde cero (salto atrás) y esta vez va a tiempo real.
        meter.onSample(wall + 100, 0, playing = true, live = true)
        meter.play(0, wall + 100, seconds = 3, ratio = 1.0)
        assertThat(meter.insufficient()).isEmpty()
    }
}
