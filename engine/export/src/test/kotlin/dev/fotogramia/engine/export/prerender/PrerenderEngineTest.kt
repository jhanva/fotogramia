package dev.fotogramia.engine.export.prerender

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectValidator
import dev.fotogramia.engine.model.TrackKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PrerenderEngineTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var root: File
    private val project = PrerenderFixtures.adProject()
    private val clipUs = PrerenderFixtures.CLIP_US

    @Before
    fun setUp() {
        root = File(folder.root, "prerender")
    }

    private fun engine(exporter: FakeExporter, limits: PrerenderLimits = PrerenderLimits()) =
        PrerenderEngine(exporter, PrerenderCache(root, limits))

    private fun cacheFiles() = root.listFiles().orEmpty().map { it.name }

    @Test
    fun prerenderizaElCasoDeAnuncioEnCuatroSegmentos() = runBlocking {
        val exporter = FakeExporter()
        val outcome = engine(exporter).prerender(project)

        assertThat(outcome.renderedSegments).isEqualTo(4)
        assertThat(outcome.reusedSegments).isEqualTo(0)
        assertThat(exporter.calls).hasSize(4)
        // Cada ventana se exportó con el documento original recortado, en SDR y a 720 de lado corto.
        assertThat(exporter.settings.map { it.shortSide }.toSet()).containsExactly(720)
        assertThat(exporter.settings.none { it.keepHdr || it.audioOnly }).isTrue()
        assertThat(exporter.calls.map { it.durationUs }).containsExactly(2 * clipUs, 2 * clipUs, 2 * clipUs, project.durationUs - 6 * clipUs).inOrder()
        assertThat(outcome.preview.coverage).isEqualTo(PrerenderRange(0, project.durationUs))
        outcome.preview.close()
    }

    @Test
    fun elProyectoDerivadoNoDuplicaEfectosNiTextosNiAudio() = runBlocking {
        val preview = engine(FakeExporter()).prerender(project).preview
        val derived = preview.project

        assertThat(ProjectValidator.validate(derived)).isEmpty()
        assertThat(derived.tracks).hasSize(1)
        val track = derived.tracks.single()
        assertThat(track.kind).isEqualTo(TrackKind.VIDEO)
        assertThat(track.clips).hasSize(4)
        // Un clip plano por segmento: sin velocidad, efectos, transformación, texto ni transición.
        assertThat(track.clips.all { it.isNormalSpeed && it.effects.isEmpty() && it.transform.isIdentity && it.text == null && it.transitionIn == null && !it.reversed }).isTrue()
        assertThat(track.clips.all { it.sourceStartUs == 0L }).isTrue()
        assertThat(derived.media.all { it.kind == MediaKind.VIDEO && it.uri.startsWith("file://") }).isTrue()
        // El mezclador maestro es neutro: la mezcla ya salió del bus maestro del original.
        assertThat(derived.master.limiter).isFalse()
        assertThat(derived.master.gainDb).isEqualTo(0f)
        assertThat(derived.canvas.width).isEqualTo(project.canvas.width)
        assertThat(derived.durationUs).isEqualTo(project.durationUs)
        preview.close()
    }

    @Test
    fun elPreviewConvierteEntreLasDosLineasDeTiempo() = runBlocking {
        val preview = engine(FakeExporter()).prerender(project, PrerenderRange(3 * clipUs, 5 * clipUs)).preview
        // El rango pedido se amplía a los segmentos 1 y 2: 2 a 6 clips de duración.
        assertThat(preview.coverage).isEqualTo(PrerenderRange(2 * clipUs, 6 * clipUs))
        assertThat(preview.durationUs).isEqualTo(4 * clipUs)
        assertThat(preview.toPreviewUs(2 * clipUs)).isEqualTo(0)
        assertThat(preview.toPreviewUs(3 * clipUs)).isEqualTo(clipUs)
        assertThat(preview.toPreviewUs(6 * clipUs)).isNull()
        assertThat(preview.toPreviewUs(clipUs)).isNull()
        assertThat(preview.toOriginalUs(clipUs)).isEqualTo(3 * clipUs)
        assertThat(preview.toOriginalUs(-5)).isEqualTo(2 * clipUs)
        assertThat(preview.toOriginalUs(10 * clipUs)).isEqualTo(6 * clipUs)
        preview.close()
    }

    @Test
    fun siUnArchivoSaleMasCortoElMapeoSigueLaDuracionRealDeCadaSegmento() = runBlocking {
        val shorter = FakeExporter(durationOf = { it.durationUs - 30_000 })
        val preview = engine(shorter).prerender(project).preview
        val clips = preview.project.tracks.single().clips
        assertThat(clips.map { it.sourceDurationUs }).containsExactly(2 * clipUs - 30_000, 2 * clipUs - 30_000, 2 * clipUs - 30_000, project.durationUs - 6 * clipUs - 30_000).inOrder()
        assertThat(ProjectValidator.validate(preview.project)).isEmpty()
        // Las posiciones de cada segmento del original siguen mapeando a su inicio.
        assertThat(preview.toPreviewUs(2 * clipUs)).isEqualTo(clips[1].timelineStartUs)
        assertThat(preview.toOriginalUs(clips[2].timelineStartUs)).isEqualTo(4 * clipUs)
        preview.close()
    }

    @Test
    fun unaSegundaLlamadaReutilizaTodoSinRenderizar() = runBlocking {
        val exporter = FakeExporter()
        val engine = engine(exporter)
        engine.prerender(project).preview.close()
        val second = engine.prerender(project)
        assertThat(second.renderedSegments).isEqualTo(0)
        assertThat(second.reusedSegments).isEqualTo(4)
        assertThat(exporter.calls).hasSize(4)
        second.preview.close()
    }

    @Test
    fun editarUnTextoSoloRerenderizaSuSegmento() = runBlocking {
        val exporter = FakeExporter()
        val engine = engine(exporter)
        engine.prerender(project).preview.close()
        val edited = PrerenderFixtures.editText(project, "t2", "Compra hoy")
        val status = engine.status(edited)
        assertThat(status.segments.map { it.state }).containsExactly(SegmentState.READY, SegmentState.READY, SegmentState.READY, SegmentState.MISSING).inOrder()
        assertThat(status.readyIntervals).containsExactly(PrerenderRange(0, 6 * clipUs))
        assertThat(engine.preview(edited)).isNull()

        val outcome = engine.prerender(edited)
        assertThat(outcome.renderedSegments).isEqualTo(1)
        assertThat(outcome.reusedSegments).isEqualTo(3)
        assertThat(exporter.calls).hasSize(5)
        outcome.preview.close()
        // Deshacer la edición vuelve a un estado ya renderizado: nada que hacer.
        assertThat(engine.status(project).isComplete).isTrue()
    }

    @Test
    fun elProgresoEsMonotonoYTerminaEnCien() = runBlocking {
        val reports = mutableListOf<PrerenderProgress>()
        engine(FakeExporter()).prerender(project) { reports += it }.preview.close()
        assertThat(reports.first().percent).isEqualTo(0)
        assertThat(reports.last().percent).isEqualTo(100)
        assertThat(reports.last().segmentsDone).isEqualTo(4)
        assertThat(reports.map { it.percent }).isInOrder()
        assertThat(reports.all { it.segmentsToRender == 4 }).isTrue()
    }

    @Test
    fun elProgresoSoloCuentaLosSegmentosQueFaltan() = runBlocking {
        val engine = engine(FakeExporter())
        engine.prerender(project).preview.close()
        val reports = mutableListOf<PrerenderProgress>()
        engine.prerender(PrerenderFixtures.editText(project, "t2", "Compra hoy")) { reports += it }.preview.close()
        assertThat(reports.all { it.segmentsToRender == 1 }).isTrue()
        assertThat(reports.last().percent).isEqualTo(100)
    }

    @Test
    fun cancelarDescartaElSegmentoEnCursoYConservaLosTerminados() = runBlocking {
        val exporter = FakeExporter().apply {
            hangOnCall = 3
            started = CompletableDeferred()
        }
        val engine = engine(exporter)
        val job = async(start = CoroutineStart.UNDISPATCHED) { engine.prerender(project) }
        // El tercer render escribe su archivo de preparación y se queda esperando.
        while (exporter.calls.size < 3) kotlinx.coroutines.yield()
        kotlinx.coroutines.delay(50)
        assertThat(cacheFiles().any { it.endsWith(".part.mp4") }).isTrue()
        job.cancelAndJoin()

        assertThat(cacheFiles().none { it.endsWith(".part.mp4") }).isTrue()
        val status = engine.status(project)
        assertThat(status.segments.map { it.state }).containsExactly(SegmentState.READY, SegmentState.READY, SegmentState.MISSING, SegmentState.MISSING).inOrder()
        // Reanudar solo renderiza lo que faltaba.
        val resumed = engine.prerender(project)
        assertThat(resumed.renderedSegments).isEqualTo(2)
        resumed.preview.close()
    }

    @Test
    fun unFalloConservaLosSegmentosAnterioresYNoDejaParciales() = runBlocking {
        val exporter = FakeExporter(failOnCall = 3)
        val engine = engine(exporter)
        val error = runCatching { engine.prerender(project) }.exceptionOrNull()
        assertThat(error).isInstanceOf(PrerenderFailedException::class.java)
        assertThat((error as PrerenderFailedException).segmentIndex).isEqualTo(2)
        assertThat(cacheFiles().none { it.endsWith(".part.mp4") }).isTrue()
        assertThat(engine.status(project).readyIntervals).containsExactly(PrerenderRange(0, 4 * clipUs))
        // El respaldo: no hay preview derivado del rango completo, así que la app reproduce el original.
        assertThat(engine.preview(project)).isNull()
        assertThat(engine.preview(project, PrerenderRange(0, clipUs))).isNotNull()
    }

    @Test
    fun unaDuracionIncoherenteSeRechazaYNoSePublica() = runBlocking {
        val exporter = FakeExporter(durationOf = { it.durationUs / 2 })
        val engine = engine(exporter)
        val error = runCatching { engine.prerender(project) }.exceptionOrNull()
        assertThat(error).isInstanceOf(PrerenderFailedException::class.java)
        assertThat(engine.cache.usage()).isEqualTo(0L to 0)
        assertThat(cacheFiles()).isEmpty()
    }

    @Test
    fun siNoCabeEnLaCacheFallaAntesDeCodificar() = runBlocking {
        val exporter = FakeExporter()
        val engine = engine(exporter, PrerenderLimits(maxBytes = 10_000, maxEntries = 10))
        assertThrows(PrerenderTooLargeException::class.java) { runBlocking { engine.prerender(project) } }
        assertThat(exporter.calls).isEmpty()
    }

    @Test
    fun laCacheSeMantieneDentroDeSusLimitesEntreProyectos() = runBlocking {
        val exporter = FakeExporter(bytes = 1_000_000)
        val engine = engine(exporter, PrerenderLimits(maxBytes = 6_000_000, maxEntries = 6))
        val a = engine.prerender(project)
        a.preview.close()
        // Otro proyecto completo: sus cuatro segmentos desplazan a los del primero (obsoletos) sin superar el tope.
        val other = project.copy(master = dev.fotogramia.engine.model.MasterBus(gainDb = 3f))
        val b = engine.prerender(other)
        b.preview.close()
        val (bytes, entries) = engine.cache.usage()
        assertThat(bytes).isAtMost(6_000_000)
        assertThat(entries).isAtMost(6)
        assertThat(engine.status(other).isComplete).isTrue()
        assertThat(engine.status(project).isComplete).isFalse()
    }

    @Test
    fun unPreviewAbiertoProtegeSusArchivosDelRecorte() = runBlocking {
        val exporter = FakeExporter(bytes = 1_000_000)
        val engine = engine(exporter, PrerenderLimits(maxBytes = 6_000_000, maxEntries = 6))
        val first = engine.prerender(project)
        val files = first.preview.segments.map { it.file }
        // Otro prerender completo llena la caché mientras el primer preview sigue en uso.
        val other = project.copy(master = dev.fotogramia.engine.model.MasterBus(gainDb = 3f))
        engine.prerender(other)
        assertThat(files.all { it.exists() }).isTrue()
        first.preview.close()
        engine.cache.trim()
        assertThat(files.count { it.exists() }).isEqualTo(2)
    }

    @Test
    fun elEstadoNoRenderizaNiAlteraElUso() {
        val exporter = FakeExporter()
        val engine = engine(exporter)
        val status = engine.status(project)
        assertThat(status.segments).hasSize(4)
        assertThat(status.segments.all { it.state == SegmentState.MISSING }).isTrue()
        assertThat(status.readyIntervals).isEmpty()
        assertThat(status.isComplete).isFalse()
        assertThat(exporter.calls).isEmpty()
        assertThat(cacheFiles()).isEmpty()
    }

    @Test
    fun losIntervalosListosSeUnenSiSonContiguos() = runBlocking {
        val engine = engine(FakeExporter())
        engine.prerender(project, PrerenderRange(0, clipUs)).preview.close()
        engine.prerender(project, PrerenderRange(4 * clipUs, 5 * clipUs)).preview.close()
        engine.prerender(project, PrerenderRange(2 * clipUs, 3 * clipUs)).preview.close()
        val status = engine.status(project)
        assertThat(status.readyIntervals).containsExactly(PrerenderRange(0, 6 * clipUs))
        assertThat(status.readyIntervalAt(5 * clipUs)).isEqualTo(PrerenderRange(0, 6 * clipUs))
        assertThat(status.readyIntervalAt(6 * clipUs + 1)).isNull()
    }

    @Test
    fun conAtenuacionAutomaticaTodoElProyectoSeRenderizaEnUnSegmento() = runBlocking {
        val exporter = FakeExporter()
        val outcome = engine(exporter).prerender(PrerenderFixtures.adProject(withDucking = true), PrerenderRange(0, clipUs))
        assertThat(outcome.renderedSegments).isEqualTo(1)
        assertThat(outcome.preview.coverage.durationUs).isEqualTo(project.durationUs)
        outcome.preview.close()
    }

    @Test
    fun dosPrerenderSimultaneosSeSerializan() = runBlocking {
        val exporter = FakeExporter(delayMs = 20)
        val engine = engine(exporter)
        val one = launch { engine.prerender(project).preview.close() }
        val two = launch { engine.prerender(PrerenderFixtures.editText(project, "t2", "Otra")).preview.close() }
        one.join()
        two.join()
        // 4 del primero y solo el último del segundo (los otros tres ya estaban en caché).
        assertThat(exporter.calls).hasSize(5)
    }

    @Test
    fun unProyectoSinPrincipalNoSePrerenderiza() {
        val engine = engine(FakeExporter())
        assertThrows(NothingToPrerenderException::class.java) { runBlocking { engine.prerender(Project(id = "x", name = "x", canvas = PrerenderFixtures.canvas)) } }
    }
}
