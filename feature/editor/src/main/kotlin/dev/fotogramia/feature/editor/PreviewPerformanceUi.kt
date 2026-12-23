package dev.fotogramia.feature.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.engine.model.Project
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow

/*
 * Interfaz del contrato de PreviewPerformance.kt: panel de ajustes, indicadores sobre la línea de
 * tiempo con su leyenda, y el aviso de progreso del prerender. Todo se pinta con el estado que
 * emite la capacidad; sin capacidad no se compone nada de esto.
 */

private val EMPTY_STATE = MutableStateFlow(PreviewPerformanceState())

/**
 * Estado y acciones del proyecto abierto, o `null` si la app no inyectó la capacidad o no declara
 * nada que mostrar. Recompone solo cuando el motor emite un estado nuevo.
 */
@Composable
internal fun rememberPreviewPerformanceUi(capability: PreviewPerformance?, project: Project?): PreviewPerformanceUi? {
    val projectId = project?.id
    val flow = remember(capability, projectId) {
        if (capability != null && projectId != null) capability.state(projectId) else EMPTY_STATE
    }
    val state by flow.collectAsStateWithLifecycle()
    val latestProject: State<Project?> = rememberUpdatedState(project)
    val actions = remember(capability, projectId) {
        if (capability != null && projectId != null) {
            PreviewPerformanceActions.bind(capability, projectId) { latestProject.value }
        } else {
            null
        }
    }
    if (actions == null || !state.capabilities.available) return null
    return PreviewPerformanceUi(state, actions)
}

// --- Panel de ajustes ---

/** Modo, resolución, prerender y caché; cada grupo aparece solo si el motor declara esa capacidad. */
@Composable
fun PreviewPerformancePanel(
    state: PreviewPerformanceState,
    actions: PreviewPerformanceActions,
    selectedRange: PrerenderScope.Range?,
    onClose: () -> Unit,
) {
    val caps = state.capabilities
    Panel("Vista previa", onClose, maxHeight = PERFORMANCE_PANEL_MAX_HEIGHT) {
        if (caps.hasModes) {
            SectionLabel("Modo")
            ChipRow {
                PreviewMode.entries.filter { it in caps.modes }.forEach { mode ->
                    Chip(mode.label, state.settings.mode == mode) { actions.setMode(mode) }
                }
            }
            PanelNote(state.settings.mode.hint)
        }
        if (caps.hasResolutions) {
            SectionLabel("Resolución máxima")
            ChipRow {
                PreviewResolution.entries.filter { it in caps.resolutions }.forEach { resolution ->
                    Chip(resolution.label, state.settings.resolution == resolution) { actions.setResolution(resolution) }
                }
            }
            state.activeResolution?.let { PanelNote("Ahora la vista previa usa ${it.label}.") }
        }
        if (caps.prerender) {
            SectionLabel("Prerender")
            when (val prerender = state.prerender) {
                is PrerenderState.Running -> PrerenderProgress(prerender, actions.cancelPrerender)
                else -> {
                    ChipRow {
                        PanelAction("Preparar proyecto") { actions.prerender(PrerenderScope.Whole) }
                        selectedRange?.let { range -> PanelAction("Preparar tramo del clip") { actions.prerender(range) } }
                    }
                    if (selectedRange == null) PanelNote("Selecciona un clip para preparar solo su tramo.")
                    if (prerender is PrerenderState.Failed) {
                        Text(
                            "No se pudo preparar ${prerender.scope.label()}: ${prerender.message}",
                            style = MaterialTheme.typography.labelMedium,
                            color = FotogramiaColors.Negative,
                            modifier = Modifier
                                .padding(horizontal = FotogramiaSpacing.lg)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            }
        }
        if (caps.clearCache) {
            SectionLabel("Caché")
            val canClear = !state.clearingCache && !state.prerendering && (state.cacheBytes ?: 1L) > 0L
            Row(
                Modifier.fillMaxWidth().padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm),
            ) {
                Text(cacheReading(state), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                PanelAction("Borrar caché", enabled = canClear, onClick = actions.clearCache)
            }
            PanelNote(
                if (state.prerendering) "Cancela el prerender para poder borrar la caché."
                else "Solo se borran los archivos preparados; tus medios originales no se tocan.",
            )
        }
    }
}

private val PERFORMANCE_PANEL_MAX_HEIGHT = 240.dp

/** "Caché: 12.4 MB", "Borrando caché...", "Caché vacía" o "Caché: tamaño desconocido". */
internal fun cacheReading(state: PreviewPerformanceState): String = when {
    state.clearingCache -> "Borrando caché..."
    state.cacheBytes == null -> "Caché: tamaño desconocido"
    state.cacheBytes <= 0L -> "Caché vacía"
    else -> "Caché: ${formatBytes(state.cacheBytes)}"
}

@Composable
private fun PanelNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = FotogramiaColors.TextSecondary,
        modifier = Modifier.padding(horizontal = FotogramiaSpacing.lg),
    )
}

/** Acción puntual del panel (no una opción elegible): rol de botón y área táctil de 48 dp. */
@Composable
private fun PanelAction(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = if (enabled) FotogramiaColors.TextPrimary else FotogramiaColors.TextSecondary.copy(alpha = 0.6f),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .then(if (enabled) Modifier else Modifier.semantics { disabled() })
            .clip(RoundedCornerShape(16.dp))
            .background(FotogramiaColors.SurfaceRaised)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = FotogramiaSpacing.md, vertical = 6.dp),
    )
}

@Composable
private fun PrerenderProgress(running: PrerenderState.Running, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = FotogramiaSpacing.lg)) {
        Text(running.label(), style = MaterialTheme.typography.labelLarge)
        val progress = running.progress
        val bar = Modifier.fillMaxWidth().padding(vertical = FotogramiaSpacing.xs)
        if (progress != null) {
            LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = bar, color = FotogramiaColors.Accent)
        } else {
            LinearProgressIndicator(modifier = bar, color = FotogramiaColors.Accent)
        }
        Row { PanelAction("Cancelar prerender", onClick = onCancel) }
    }
}

/** Aviso flotante sobre el visor mientras hay un prerender en marcha, con su progreso y cancelación. */
@Composable
fun PrerenderPill(running: PrerenderState.Running, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .background(FotogramiaColors.Surface.copy(alpha = 0.92f), RoundedCornerShape(24.dp))
            .padding(start = FotogramiaSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(180.dp)) {
            Text(running.label(), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val progress = running.progress
            val bar = Modifier.fillMaxWidth().padding(top = FotogramiaSpacing.xs)
            if (progress != null) {
                LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = bar, color = FotogramiaColors.Accent)
            } else {
                LinearProgressIndicator(modifier = bar, color = FotogramiaColors.Accent)
            }
        }
        PanelAction("Cancelar", onClick = onCancel)
    }
}

// --- Indicadores sobre la línea de tiempo y leyenda ---

val PreviewSegmentStatus.color: Color
    get() = when (this) {
        PreviewSegmentStatus.READY -> FotogramiaColors.Positive
        PreviewSegmentStatus.REALTIME -> Color(0xFF6BD1F2)
        PreviewSegmentStatus.INSUFFICIENT -> FotogramiaColors.Negative
        PreviewSegmentStatus.PROCESSING -> FotogramiaColors.Accent
    }

/** Alto de la franja de indicadores y distancia a la que queda de la parte alta de la línea de tiempo. */
internal val STATUS_BAND_HEIGHT = 5.dp
internal val STATUS_BAND_TOP = 24.dp

/**
 * Un tramo entre [left] y [right] (píxeles de lienzo). El color no es la única pista: cada estado
 * tiene su trazo (sólido, línea fina, rayado o punteado) para distinguirse sin ver el color.
 * [anchor] es donde empieza el tramo completo, para que el rayado no se corra al desplazar.
 */
internal fun DrawScope.drawStatusBar(status: PreviewSegmentStatus, left: Float, right: Float, anchor: Float, top: Float) {
    val band = STATUS_BAND_HEIGHT.toPx()
    val width = right - left
    if (width <= 0f) return
    val color = status.color
    when (status) {
        PreviewSegmentStatus.READY -> drawRect(color, Offset(left, top), Size(width, band))
        PreviewSegmentStatus.REALTIME -> drawRect(color, Offset(left, top + band * 0.3f), Size(width, band * 0.4f))
        PreviewSegmentStatus.INSUFFICIENT -> drawDashed(color, left, right, anchor, top, band, dash = 4.dp.toPx(), gap = 3.dp.toPx())
        PreviewSegmentStatus.PROCESSING -> drawDashed(color, left, right, anchor, top, band, dash = 2.dp.toPx(), gap = 2.dp.toPx())
    }
}

private fun DrawScope.drawDashed(color: Color, left: Float, right: Float, anchor: Float, top: Float, band: Float, dash: Float, gap: Float) {
    val period = dash + gap
    val phase = ((left - anchor) % period + period) % period
    drawLine(
        color,
        Offset(left, top + band / 2),
        Offset(right, top + band / 2),
        strokeWidth = band,
        cap = StrokeCap.Butt,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, gap), phase),
    )
}

/**
 * Franja bajo la regla con el estado de cada tramo informado, alineada con el eje de tiempo de la
 * línea de tiempo. Solo dibuja lo que informó el motor; fuera de los tramos queda la línea base
 * del proyecto, sin estado.
 */
internal fun DrawScope.drawPreviewStatus(g: TimelineGeometry, map: PreviewStatusMap) {
    val top = STATUS_BAND_TOP.toPx()
    val base = Color(0xFF34383E).copy(alpha = 0.7f)
    val projectLeft = g.xOf(0).coerceAtLeast(0f)
    val projectRight = g.xOf(map.durationUs).coerceAtMost(size.width)
    if (projectRight > projectLeft) {
        drawRect(base, Offset(projectLeft, top + STATUS_BAND_HEIGHT.toPx() / 2 - 0.5.dp.toPx()), Size(projectRight - projectLeft, 1.dp.toPx()))
    }
    val minWidth = 2.dp.toPx()
    for (segment in map.segments) {
        val x0 = g.xOf(segment.startUs)
        val x1 = maxOf(g.xOf(segment.endUs), x0 + minWidth)
        if (x1 < 0f || x0 > size.width) continue
        drawStatusBar(segment.status, maxOf(x0, 0f), minOf(x1, size.width), x0, top)
    }
}

/**
 * Leyenda de los estados presentes: muestra, nombre y tiempo de cada uno. Se lee como un solo
 * elemento con el resumen de [PreviewStatusMap.description]; no es interactiva.
 */
@Composable
fun PreviewStatusLegend(map: PreviewStatusMap, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.xs)
            .clearAndSetSemantics { contentDescription = map.description },
        horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        map.statuses.forEach { status ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                LegendSwatch(status)
                Spacer(Modifier.width(FotogramiaSpacing.xs))
                Text(
                    "${status.label} ${String.format(Locale.ROOT, "%.1f s", (map.totals[status] ?: 0L) / 1_000_000.0)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = FotogramiaColors.TextSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun LegendSwatch(status: PreviewSegmentStatus, width: Dp = 24.dp) {
    Canvas(Modifier.size(width, STATUS_BAND_HEIGHT)) {
        drawStatusBar(status, 0f, size.width, 0f, 0f)
    }
}
