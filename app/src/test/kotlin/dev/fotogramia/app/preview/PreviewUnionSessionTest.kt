package dev.fotogramia.app.preview

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.export.ExportEngine
import dev.fotogramia.engine.export.ExportOutcome
import dev.fotogramia.engine.export.ExportSettings
import dev.fotogramia.engine.export.prerender.JoinPart
import dev.fotogramia.engine.export.prerender.PrerenderCache
import dev.fotogramia.engine.export.prerender.PrerenderEngine
import dev.fotogramia.engine.export.prerender.SegmentJoiner
import dev.fotogramia.engine.model.Project
import dev.fotogramia.feature.editor.PrerenderScope
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * La sesión del editor con el motor de prerender y la unión reales (exportador y remux falsos): lo
 * que recibe el reproductor es un solo clip, y editar vuelve al original y reutiliza lo hecho.
 */
class PreviewUnionSessionTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val exports = mutableListOf<ExportSettings>()

    private val exporter = object : ExportEngine {
        override suspend fun export(project: Project, output: File, settings: ExportSettings, onProgress: (Int) -> Unit): ExportOutcome {
            exports += settings
            output.writeBytes(ByteArray(1_000) { 1 })
            return ExportOutcome(output, project.durationUs, 1_000, 720, 1280, null)
        }
    }

    private val joiner = SegmentJoiner { parts: List<JoinPart>, _, output, _ ->
        output.writeBytes(ByteArray(2_000) { 2 })
        parts.sumOf { it.durationUs }
    }

    @Test
    fun laSesionReproduceElArchivoUnidoYTrasEditarVuelveAlOriginal() = runBlocking {
        val engine = PrerenderEngine(exporter, PrerenderCache(folder.newFolder("cache")), joiner = joiner, joinDispatcher = Dispatchers.Unconfined)
        val backend = EnginePrerenderBackend(lazy { engine }, Dispatchers.Unconfined)
        val fake = FakeEnv()
        val env = object : PreviewEnvironment by fake {
            override fun prerenderBackend(spec: PrerenderSpec): PrerenderBackend = backend
        }
        val inner = FakeInner()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val registry = PreviewRegistry()
        val session = registry.open(PROJECT_ID) { slots ->
            createSession(PROJECT_ID, inner, env, slots, scope, Dispatchers.Unconfined, clock = { 0L }, log = { _, _ -> })
        }
        val original = project()
        session.setProject(original)
        inner.position(7_000_000)

        session.prerender(original, PrerenderScope.Whole)
        await { inner.projects.last() !== original }
        val derived = inner.projects.last()
        assertThat(derived.id).startsWith("prerender-")
        assertThat(derived.tracks.single().clips).hasSize(1)
        assertThat(derived.durationUs).isEqualTo(original.durationUs)
        // La posición no se desplaza al cambiar de fuente y el seek va al mismo instante.
        assertThat(inner.seeks.last()).isEqualTo(7_000_000L to false)
        session.seekTo(12_000_000)
        assertThat(inner.seeks.last()).isEqualTo(12_000_000L to false)
        val segmentExports = exports.count { !it.audioOnly }
        assertThat(exports.count { it.audioOnly }).isEqualTo(1)

        val edited = project(tag = "b")
        session.setProject(edited)
        assertThat(inner.projects.last()).isSameInstanceAs(edited)

        session.release()
        scope.cancel()
        assertThat(segmentExports).isAtLeast(2)
    }

    private suspend fun await(condition: () -> Boolean) = withTimeout(10_000) {
        while (!condition()) delay(10)
    }
}
