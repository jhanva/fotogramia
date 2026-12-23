package dev.fotogramia.app.preview

import android.content.Context
import android.os.SystemClock
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.playback.PreviewEngine
import dev.fotogramia.feature.editor.PrerenderScope
import dev.fotogramia.feature.editor.PreviewMode
import dev.fotogramia.feature.editor.PreviewPerformance
import dev.fotogramia.feature.editor.PreviewPerformanceState
import dev.fotogramia.feature.editor.PreviewResolution
import dev.fotogramia.feature.editor.PreviewSettings
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Registro de las sesiones de vista previa abiertas, sin dependencias de Android. Todo se indexa por
 * identificador de proyecto: una acción sobre un proyecto sin sesión no hace nada, el estado de un
 * proyecto nunca es el de otro y, al liberarse una sesión, su estado vuelve a "sin capacidades" y se
 * olvida. Una sesión vieja que se libera tarde no toca a la nueva del mismo proyecto. Se usa siempre
 * desde el hilo principal.
 *
 * Las elecciones de modo y resolución se recuerdan mientras viva el proceso (como máximo
 * [REMEMBERED_PROJECTS] proyectos); no se guardan en disco ni en el documento del proyecto.
 */
internal class PreviewRegistry : PreviewPerformance {

    private val flows = HashMap<String, MutableStateFlow<PreviewPerformanceState>>()
    private val sessions = HashMap<String, ManagedPreviewEngine>()
    private val remembered = object : LinkedHashMap<String, PreviewSettings>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PreviewSettings>?): Boolean = size > REMEMBERED_PROJECTS
    }

    /** Identificadores con sesión abierta. */
    val openProjects: Set<String> get() = sessions.keys.toSet()

    /** Crea la sesión de [projectId] con [build]. Si ya había una del mismo proyecto, se libera antes. */
    fun open(projectId: String, build: (Slots) -> ManagedPreviewEngine): ManagedPreviewEngine {
        sessions[projectId]?.release()
        var created: ManagedPreviewEngine? = null
        val session = build(
            Slots(
                sink = flowFor(projectId),
                initialSettings = remembered[projectId] ?: PreviewSettings(),
                onSettingsChanged = { remembered[projectId] = it },
                onReleased = {
                    // Solo si sigue siendo la sesión vigente: una nueva del mismo proyecto conserva su estado.
                    if (sessions[projectId] === created) {
                        sessions.remove(projectId)
                        flows.remove(projectId)?.value = PreviewPerformanceState()
                    }
                },
            ),
        )
        created = session
        sessions[projectId] = session
        return session
    }

    /** Lo que el registro entrega a una sesión nueva. */
    class Slots(
        val sink: MutableStateFlow<PreviewPerformanceState>,
        val initialSettings: PreviewSettings,
        val onSettingsChanged: (PreviewSettings) -> Unit,
        val onReleased: () -> Unit,
    )

    private fun flowFor(projectId: String): MutableStateFlow<PreviewPerformanceState> =
        flows.getOrPut(projectId) { MutableStateFlow(PreviewPerformanceState()) }

    override fun state(projectId: String): StateFlow<PreviewPerformanceState> = flowFor(projectId)

    override fun setMode(projectId: String, mode: PreviewMode) {
        sessions[projectId]?.setMode(mode)
    }

    override fun setResolution(projectId: String, resolution: PreviewResolution) {
        sessions[projectId]?.setResolution(resolution)
    }

    override fun prerender(project: Project, scope: PrerenderScope) {
        sessions[project.id]?.prerender(project, scope)
    }

    override fun cancelPrerender(projectId: String) {
        sessions[projectId]?.cancelPrerender()
    }

    override fun clearCache(projectId: String) {
        sessions[projectId]?.clearCache()
    }

    companion object {
        const val REMEMBERED_PROJECTS = 16
    }
}

/**
 * La capacidad de rendimiento de la vista previa que la app inyecta en el editor
 * (`EditorRoute(previewPerformance = ...)`) y la fábrica de las sesiones sobre el reproductor real.
 * Es un singleton: el estado de cada editor vive en su sesión, no aquí.
 */
@Singleton
class PreviewPerformanceHub @Inject constructor(
    @ApplicationContext private val context: Context,
) : PreviewPerformance {

    private val registry = PreviewRegistry()

    /** Carpetas de los proyectos abiertos; lo lee el recorte en segundo plano. */
    @Volatile
    private var openFolders: Set<String> = emptySet()

    /** Versión de la app: cambiarla invalida los segmentos prerenderizados con una versión anterior. */
    private val salt: String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }.getOrDefault("")

    /**
     * Abre la sesión de vista previa del proyecto [projectId] sobre [inner] y devuelve el motor que el
     * editor debe usar en su lugar. Liberarlo libera [inner] y todo lo derivado.
     */
    fun open(projectId: String, inner: PreviewEngine): PreviewEngine {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val session = registry.open(projectId) { slots ->
            createSession(projectId, inner, AndroidPreviewEnvironment(context, projectId, salt), slots, scope, Dispatchers.IO)
        }
        // Los derivados de los proyectos cerrados se conservan mientras quepan en el presupuesto de disco.
        openFolders = registry.openProjects.mapTo(HashSet()) { PrerenderFolders.nameOf(it) }
        scope.launch(Dispatchers.IO) {
            runCatching { PrerenderFolders.trimClosed(PrerenderFolders.rootOf(context), { it in openFolders }) }
                .onFailure { Log.w(TAG, "No se pudo recortar la caché de prerender", it) }
        }
        return session
    }

    override fun state(projectId: String): StateFlow<PreviewPerformanceState> = registry.state(projectId)

    override fun setMode(projectId: String, mode: PreviewMode) = registry.setMode(projectId, mode)

    override fun setResolution(projectId: String, resolution: PreviewResolution) = registry.setResolution(projectId, resolution)

    override fun prerender(project: Project, scope: PrerenderScope) = registry.prerender(project, scope)

    override fun cancelPrerender(projectId: String) = registry.cancelPrerender(projectId)

    override fun clearCache(projectId: String) = registry.clearCache(projectId)

    private companion object {
        const val TAG = "FotogramiaPreviewPerf"
    }
}

internal fun createSession(
    projectId: String,
    inner: PreviewEngine,
    env: PreviewEnvironment,
    slots: PreviewRegistry.Slots,
    scope: CoroutineScope,
    io: CoroutineDispatcher,
    clock: () -> Long = SystemClock::elapsedRealtime,
    log: (String, Throwable?) -> Unit = { message, error -> Log.w("FotogramiaPreviewPerf", message, error) },
): ManagedPreviewEngine = ManagedPreviewEngine(
    projectId = projectId,
    inner = inner,
    env = env,
    sink = slots.sink,
    initialSettings = slots.initialSettings,
    onSettingsChanged = slots.onSettingsChanged,
    sessionScope = scope,
    io = io,
    clock = clock,
    log = log,
    onReleased = slots.onReleased,
)
