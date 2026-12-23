package dev.fotogramia.engine.export.prerender

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.export.ExportEngine
import dev.fotogramia.engine.export.ExportFailedException
import dev.fotogramia.engine.export.ExportOutcome
import dev.fotogramia.engine.export.ExportSettings
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectValidator
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Unión de los segmentos en un archivo continuo, con exportador y unidor falsos. */
class PrerenderJoinTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var root: File
    private val project = PrerenderFixtures.adProject()
    private val clipUs = PrerenderFixtures.CLIP_US

    private class FakeJoiner(var failure: Throwable? = null) : SegmentJoiner {
        val calls = mutableListOf<Pair<List<JoinPart>, File?>>()

        override fun join(parts: List<JoinPart>, audio: File?, output: File, checkpoint: () -> Unit): Long {
            calls += parts to audio
            output.writeBytes(ByteArray(3_000) { 2 })
            checkpoint()
            failure?.let { throw it }
            return parts.sumOf { it.durationUs }
        }
    }

    private class AudioFails(private val inner: ExportEngine) : ExportEngine {
        override suspend fun export(project: Project, output: File, settings: ExportSettings, onProgress: (Int) -> Unit): ExportOutcome {
            if (settings.audioOnly) {
                output.writeBytes(ByteArray(10))
                throw ExportFailedException("sin codificador de audio")
            }
            return inner.export(project, output, settings, onProgress)
        }
    }

    private val joiner = FakeJoiner()
    private val exporter = FakeExporter()

    @Before
    fun setUp() {
        root = File(folder.root, "prerender")
    }

    private fun engine(export: ExportEngine = exporter, limits: PrerenderLimits = PrerenderLimits()) =
        PrerenderEngine(export, PrerenderCache(root, limits), joiner = joiner)

    private fun partials() = root.listFiles().orEmpty().filter { it.name.endsWith(".part.mp4") }

    private val audioExports get() = exporter.settings.count { it.audioOnly }

    @Test
    fun unePrerenderEnUnSoloClipConLaCoberturaCompleta() = runBlocking {
        val percents = mutableListOf<Int>()
        val outcome = engine().prerender(project) { percents += it.percent }

        assertThat(outcome.renderedSegments).isEqualTo(4)
        assertThat(outcome.join!!.joined).isTrue()
        assertThat(outcome.join!!.audioRendered).isTrue()
        val preview = outcome.preview
        assertThat(ProjectValidator.validate(preview.project)).isEmpty()
        assertThat(preview.project.tracks.single().clips).hasSize(1)
        assertThat(preview.project.media.single().hasAudio).isTrue()
        assertThat(preview.coverage).isEqualTo(PrerenderRange(0, project.durationUs))
        assertThat(preview.durationUs).isEqualTo(project.durationUs)
        // Sin deriva: cada instante del original es el mismo instante del archivo.
        for (t in listOf(0L, 2 * clipUs, 4 * clipUs + 1, project.durationUs - 1)) {
            assertThat(preview.toPreviewUs(t)).isEqualTo(t)
            assertThat(preview.toOriginalUs(t)).isEqualTo(t)
        }
        val (parts, audio) = joiner.calls.single()
        assertThat(parts.map { it.durationUs }).containsExactly(2 * clipUs, 2 * clipUs, 2 * clipUs, project.durationUs - 6 * clipUs).inOrder()
        assertThat(audio).isNotNull()
        // El sonido continuo es un export de solo audio de todo lo cubierto.
        assertThat(audioExports).isEqualTo(1)
        assertThat(exporter.calls.last().durationUs).isEqualTo(project.durationUs)
        assertThat(percents.last()).isEqualTo(100)
        assertThat(percents.dropLast(1).max()).isAtMost(99)
        assertThat(partials()).isEmpty()
        preview.close()
    }

    @Test
    fun elPreviewListoYaVieneUnidoYNoRepiteTrabajo() = runBlocking {
        val engine = engine()
        engine.prerender(project).preview.close()

        val ready = engine.preview(project)!!
        assertThat(ready.project.tracks.single().clips).hasSize(1)
        ready.close()
        val again = engine.prerender(project)
        assertThat(again.renderedSegments).isEqualTo(0)
        assertThat(joiner.calls).hasSize(1)
        assertThat(audioExports).isEqualTo(1)
        again.preview.close()
    }

    @Test
    fun editarElUltimoRotuloRehaceUnSegmentoYLaUnionPeroNoElAudio() = runBlocking {
        val engine = engine()
        engine.prerender(project).preview.close()

        val edited = PrerenderFixtures.editText(project, "t2", "Llama ya")
        // La unión anterior ya no sirve: hasta rehacerla no hay preview.
        assertThat(engine.preview(edited)).isNull()
        val outcome = engine.prerender(edited)

        assertThat(outcome.renderedSegments).isEqualTo(1)
        assertThat(outcome.reusedSegments).isEqualTo(3)
        assertThat(outcome.join!!.audioRendered).isFalse()
        assertThat(audioExports).isEqualTo(1)
        assertThat(joiner.calls).hasSize(2)
        outcome.preview.close()
    }

    @Test
    fun cambiarElSonidoRehaceElAudioContinuo() = runBlocking {
        val engine = engine()
        engine.prerender(project).preview.close()

        val quieter = project.copy(master = project.master.copy(gainDb = -6f))
        val outcome = engine.prerender(quieter)

        assertThat(outcome.join!!.audioRendered).isTrue()
        assertThat(audioExports).isEqualTo(2)
        outcome.preview.close()
    }

    @Test
    fun siLaUnionFallaSeUsanLosSegmentosSinDejarParciales() = runBlocking {
        joiner.failure = SegmentJoinException("formatos distintos")
        val engine = engine()
        val outcome = engine.prerender(project)

        assertThat(outcome.join!!.failure).isEqualTo("formatos distintos")
        assertThat(outcome.preview.project.tracks.single().clips).hasSize(4)
        assertThat(partials()).isEmpty()
        outcome.preview.close()
        val ready = engine.preview(project)!!
        assertThat(ready.project.tracks.single().clips).hasSize(4)
        ready.close()
    }

    @Test
    fun siFallaElAudioContinuoSeUsanLosSegmentos() = runBlocking {
        val outcome = engine(AudioFails(exporter)).prerender(project)

        assertThat(outcome.join!!.joined).isFalse()
        assertThat(outcome.preview.project.tracks.single().clips).hasSize(4)
        assertThat(joiner.calls).isEmpty()
        assertThat(partials()).isEmpty()
        outcome.preview.close()
    }

    @Test
    fun cancelarDuranteLaUnionNoDejaParcialesYConservaLosSegmentos() = runBlocking {
        joiner.failure = CancellationException("cancelado")
        val engine = engine()
        assertThrows(CancellationException::class.java) { runBlocking { engine.prerender(project) } }

        assertThat(partials()).isEmpty()
        assertThat(engine.status(project).isComplete).isTrue()
        joiner.failure = null
        val resumed = engine.prerender(project)
        assertThat(resumed.renderedSegments).isEqualTo(0)
        assertThat(resumed.join!!.audioRendered).isFalse()
        assertThat(resumed.join!!.joined).isTrue()
        resumed.preview.close()
    }

    @Test
    fun sinSitioParaLaUnionSeUsanLosSegmentos() = runBlocking {
        // Los cuatro segmentos caben en el tope de archivos; con el sonido y la unión, no.
        val outcome = engine(limits = PrerenderLimits(maxEntries = 5)).prerender(project)

        assertThat(outcome.join!!.joined).isFalse()
        assertThat(joiner.calls).isEmpty()
        assertThat(outcome.preview.project.tracks.single().clips).hasSize(4)
        outcome.preview.close()
    }

    @Test
    fun unSoloSegmentoNoSeVuelveAUnir() = runBlocking {
        val outcome = engine().prerender(PrerenderFixtures.adProject(withDucking = true))

        assertThat(outcome.join).isNull()
        assertThat(joiner.calls).isEmpty()
        outcome.preview.close()
    }

    @Test
    fun unRangoSeUneConSuPropiaCobertura() = runBlocking {
        val outcome = engine().prerender(project, PrerenderRange(3 * clipUs, 5 * clipUs))
        val preview = outcome.preview

        assertThat(outcome.join!!.joined).isTrue()
        assertThat(preview.coverage).isEqualTo(PrerenderRange(2 * clipUs, 6 * clipUs))
        assertThat(preview.toPreviewUs(3 * clipUs)).isEqualTo(clipUs)
        assertThat(preview.toPreviewUs(clipUs)).isNull()
        assertThat(exporter.calls.last().durationUs).isEqualTo(4 * clipUs)
        preview.close()
    }
}
