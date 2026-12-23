package dev.fotogramia.feature.editor

import dev.fotogramia.engine.model.Project
import kotlinx.coroutines.flow.StateFlow

/*
 * Contrato entre el editor y quien prepara la vista previa (motores de proxy, caché y prerender).
 *
 * El editor solo pinta estado real y reenvía acciones: no calcula rendimiento, no inventa
 * progreso ni decide qué tramo está preparado. La app (módulo `app`) construye una implementación
 * de [PreviewPerformance] y la pasa a `EditorRoute(previewPerformance = ...)`. Con `null`, o con
 * una implementación que no declare ninguna capacidad, el editor no muestra ningún control ni
 * indicador de este contrato.
 *
 * Reglas para quien lo implemente:
 * - [PreviewPerformance.state] emite siempre el estado vigente del proyecto; lo que el editor
 *   muestra es exactamente lo emitido. Un dato desconocido se declara como `null`, no se estima.
 * - Solo se declara en [PreviewCapabilities] lo que el motor hace de verdad; cada capacidad
 *   declarada muestra su control, y cada control llama a la acción correspondiente.
 * - Los tramos de [PreviewPerformanceState.segments] describen el proyecto vigente: si una edición
 *   invalida lo preparado, el motor deja de informarlo como preparado (el editor no lo deduce).
 * - La caché y los proxies son derivados regenerables: ninguna acción toca los medios originales.
 */

/** Estrategia con la que el motor reparte fluidez y fidelidad en la vista previa. */
enum class PreviewMode {
    /** El motor elige según lo que mide en el dispositivo, sin pasar de la resolución elegida. */
    AUTO,

    /** Prioriza la fluidez: puede bajar la resolución o usar proxies. */
    PERFORMANCE,

    /** Prioriza la fidelidad: evita degradar la imagen aunque pierda fluidez. */
    QUALITY,
}

/**
 * Resolución máxima de la vista previa. [shortSidePx] es el lado corto del cuadro; `null` es la
 * resolución de los medios originales.
 */
enum class PreviewResolution(val shortSidePx: Int?) {
    ORIGINAL(null),
    P1080(1080),
    P720(720),
    P480(480),
}

/** Elecciones del usuario para un proyecto. Quien implementa decide si las persiste. */
data class PreviewSettings(
    val mode: PreviewMode = PreviewMode.AUTO,
    val resolution: PreviewResolution = PreviewResolution.ORIGINAL,
)

/**
 * Lo que el motor sabe hacer. Cada grupo de controles aparece solo si su capacidad está
 * declarada; un selector con menos de dos opciones no se muestra porque no ofrece elección.
 */
data class PreviewCapabilities(
    val modes: Set<PreviewMode> = emptySet(),
    val resolutions: Set<PreviewResolution> = emptySet(),
    /** Prerender del proyecto o de un tramo, con su progreso y su cancelación. */
    val prerender: Boolean = false,
    /** Borrado de la caché de la vista previa del proyecto. */
    val clearCache: Boolean = false,
    /** Informa tramos de la línea de tiempo en [PreviewPerformanceState.segments]. */
    val timelineStatus: Boolean = false,
) {
    val hasModes: Boolean get() = modes.size >= 2
    val hasResolutions: Boolean get() = resolutions.size >= 2

    /** Si hay algo que mostrar; si no, el editor oculta todo. */
    val available: Boolean get() = hasModes || hasResolutions || prerender || clearCache || timelineStatus

    /** Si hay algo que ajustar en el panel (los tramos de la línea de tiempo no lo necesitan). */
    val hasPanel: Boolean get() = hasModes || hasResolutions || prerender || clearCache

    companion object {
        val NONE = PreviewCapabilities()
    }
}

/** Qué se prepara con un prerender. Los instantes son de línea de tiempo, en microsegundos. */
sealed interface PrerenderScope {
    /** Todo el proyecto. */
    data object Whole : PrerenderScope

    /** Un tramo `[startUs, endUs)`; el editor ofrece el del clip seleccionado. */
    data class Range(val startUs: Long, val endUs: Long) : PrerenderScope {
        init {
            require(startUs >= 0 && endUs > startUs) { "Tramo inválido: $startUs a $endUs" }
        }
    }
}

sealed interface PrerenderState {
    data object Idle : PrerenderState

    /** [progress] va de 0 a 1; `null` si el motor aún no puede medirlo (barra indeterminada). */
    data class Running(val scope: PrerenderScope, val progress: Float?) : PrerenderState

    /** El último prerender terminó con error; se mantiene hasta que se pida otro. */
    data class Failed(val scope: PrerenderScope, val message: String) : PrerenderState
}

/** Estado de un tramo de la línea de tiempo. */
enum class PreviewSegmentStatus {
    /** Ya preparado: se reproduce desde lo prerenderizado o desde un proxy completo. */
    READY,

    /** Se compone en vivo y el dispositivo lo sostiene a la frecuencia del proyecto. */
    REALTIME,

    /** Se compone en vivo y el dispositivo no lo sostiene: se medirá caída de cuadros. */
    INSUFFICIENT,

    /** El motor lo está preparando ahora. */
    PROCESSING,
}

/**
 * Tramo `[startUs, endUs)` de la línea de tiempo con su estado. Los tramos de una lista no se
 * solapan; el tiempo sin tramo es tiempo sin dato y el editor no lo dibuja ni lo clasifica.
 */
data class PreviewSegment(val startUs: Long, val endUs: Long, val status: PreviewSegmentStatus)

data class PreviewPerformanceState(
    val capabilities: PreviewCapabilities = PreviewCapabilities.NONE,
    val settings: PreviewSettings = PreviewSettings(),
    /** Resolución que usa el motor ahora (en AUTO puede ser menor que la elegida); `null` si no se sabe. */
    val activeResolution: PreviewResolution? = null,
    val prerender: PrerenderState = PrerenderState.Idle,
    /** Bytes que ocupa la caché del proyecto; `null` si no se sabe. */
    val cacheBytes: Long? = null,
    /** Hay un borrado de caché en curso. */
    val clearingCache: Boolean = false,
    val segments: List<PreviewSegment> = emptyList(),
) {
    val prerendering: Boolean get() = prerender is PrerenderState.Running
}

/**
 * Capacidad de rendimiento de la vista previa que la app inyecta en el editor. Todas las llamadas
 * se hacen desde el hilo principal y deben volver enseguida: el trabajo largo corre en el motor y
 * se observa por [state]. Las acciones sobre un proyecto distinto del vigente no tienen efecto.
 */
interface PreviewPerformance {
    /** Estado vigente del proyecto [projectId]; el mismo flujo mientras el editor lo observe. */
    fun state(projectId: String): StateFlow<PreviewPerformanceState>

    fun setMode(projectId: String, mode: PreviewMode)

    fun setResolution(projectId: String, resolution: PreviewResolution)

    /**
     * Empieza a preparar [scope] a partir de [project], la instantánea con las ediciones del
     * momento (el motor no necesita esperar al guardado). Si ya hay un prerender en marcha el
     * editor no llama: pide cancelarlo antes.
     */
    fun prerender(project: Project, scope: PrerenderScope)

    /** Cancela el prerender en curso y conserva lo que ya terminó. */
    fun cancelPrerender(projectId: String)

    /** Borra la caché de la vista previa del proyecto; no toca los medios originales. */
    fun clearCache(projectId: String)
}

/** Acciones que la interfaz del editor invoca, ya ligadas al proyecto abierto. */
class PreviewPerformanceActions(
    val setMode: (PreviewMode) -> Unit,
    val setResolution: (PreviewResolution) -> Unit,
    val prerender: (PrerenderScope) -> Unit,
    val cancelPrerender: () -> Unit,
    val clearCache: () -> Unit,
) {
    companion object {
        /**
         * Liga [capability] al proyecto [projectId]. [project] se lee en cada prerender para
         * entregar la instantánea más reciente, no la que había al abrir el editor.
         */
        fun bind(capability: PreviewPerformance, projectId: String, project: () -> Project?): PreviewPerformanceActions =
            PreviewPerformanceActions(
                setMode = { capability.setMode(projectId, it) },
                setResolution = { capability.setResolution(projectId, it) },
                prerender = { scope -> project()?.takeIf { it.id == projectId }?.let { capability.prerender(it, scope) } },
                cancelPrerender = { capability.cancelPrerender(projectId) },
                clearCache = { capability.clearCache(projectId) },
            )
    }
}

/** Lo que el editor recibe ya resuelto: el estado del proyecto abierto y las acciones sobre él. */
class PreviewPerformanceUi(val state: PreviewPerformanceState, val actions: PreviewPerformanceActions) {
    /** Hay controles que abrir: el botón del visor solo existe con esto. */
    val hasPanel: Boolean get() = state.capabilities.hasPanel

    /** Tramos que la línea de tiempo dibuja, ya depurados; `null` si no hay ninguno real que mostrar. */
    fun statusMap(durationUs: Long): PreviewStatusMap? =
        if (state.capabilities.timelineStatus) PreviewStatusMap.of(state.segments, durationUs) else null
}
