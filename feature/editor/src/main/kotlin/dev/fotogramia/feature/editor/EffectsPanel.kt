package dev.fotogramia.feature.editor

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.BlendMode
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.EffectCatalog
import dev.fotogramia.engine.model.EffectCategory
import dev.fotogramia.engine.model.EffectInstance
import dev.fotogramia.engine.model.EffectParam
import dev.fotogramia.engine.model.EffectUnit
import dev.fotogramia.engine.model.FilterCatalog
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.filter
import dev.fotogramia.engine.model.filterIntensity
import dev.fotogramia.engine.model.isFilter
import dev.fotogramia.engine.rendering.EffectStillRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/** Pestañas del panel: los filtros de un toque, las categorías del catálogo y la fusión. */
private enum class EffectsTab(val label: String) { FILTERS("Filtros"), COLOR("Color"), STYLE("Estilo"), LUT("LUT"), BLEND("Fusión") }

/** Acciones de la pestaña Filtros (ADR-0025). */
class FilterActions(
    val pick: (String?) -> Unit,
    val setIntensity: (AnimatedValue) -> Unit,
    val applyToAll: () -> Unit,
    val expand: () -> Unit,
    val compare: (Boolean) -> Unit,
)

/** Lo que la pestaña Filtros necesita para dibujar las miniaturas con el cuadro del clip. */
class FilterPreviewSource(
    val media: MediaRef?,
    val thumbnails: ThumbnailCache,
    val renderer: EffectStillRenderer,
)

/**
 * Efectos del clip seleccionado (ADR-0017): filtros de un toque (ADR-0025), añadir del catálogo,
 * importar una LUT `.cube`, editar los parámetros del efecto elegido (con keyframes en el cabezal,
 * como Transformar) y, en imágenes de una pista de capas, el modo de fusión.
 */
@Composable
fun EffectsPanel(
    clip: Clip,
    blendable: Boolean,
    clipTimeUs: Long,
    onEffects: (List<EffectInstance>) -> Unit,
    onBlend: (BlendMode) -> Unit,
    onImportLut: () -> Unit,
    onSeekClip: (Long) -> Unit,
    onClose: () -> Unit,
    filters: FilterActions,
    previews: FilterPreviewSource,
) {
    var tab by remember(clip.id) { mutableStateOf(if (clip.blendMode != BlendMode.NORMAL) EffectsTab.BLEND else EffectsTab.FILTERS) }
    var selected by remember(clip.id) { mutableIntStateOf(clip.effects.lastIndex) }
    val effects = clip.effects
    val current = effects.getOrNull(selected)
    val t = clipTimeUs
    Panel("Efectos", onClose, maxHeight = 260.dp) {
        CategoryGroup(EffectsTab.entries.filter { it != EffectsTab.BLEND || blendable }, tab, { it.label }) { tab = it }
        if (tab == EffectsTab.BLEND) {
            ChipRow {
                BlendMode.entries.forEach { mode -> Chip(mode.label, clip.blendMode == mode) { onBlend(mode) } }
            }
            Hint(if (effects.isNotEmpty()) "Quita los efectos para fusionar la imagen." else "La imagen fusionada se dibuja encima de todas las capas de video.")
            return@Panel
        }
        if (clip.blendMode != BlendMode.NORMAL) {
            Hint("Una imagen con fusión no admite efectos. Pon la fusión en Normal para usarlos.")
            return@Panel
        }
        if (tab == EffectsTab.FILTERS) {
            FiltersTab(clip, t, previews, filters, onSeekClip)
            return@Panel
        }
        when (tab) {
            EffectsTab.COLOR, EffectsTab.STYLE -> {
                val category = if (tab == EffectsTab.COLOR) EffectCategory.COLOR else EffectCategory.STYLE
                ChipRow {
                    EffectCatalog.all.filter { it.category == category }.forEach { manifest ->
                        val index = effects.indexOfFirst { it.effectId == manifest.id }
                        Chip(manifest.name, index >= 0 && index == selected) {
                            if (index >= 0) {
                                selected = index
                            } else {
                                onEffects(effects + manifest.instance())
                                selected = effects.size
                            }
                        }
                    }
                }
            }
            EffectsTab.LUT -> {
                val lutIndex = effects.indexOfFirst { it.effectId == EffectCatalog.LUT }
                ChipRow {
                    Chip(if (lutIndex >= 0) "Cambiar .cube" else "Importar .cube", false, onImportLut)
                    if (lutIndex >= 0) Chip("Editar LUT", selected == lutIndex) { selected = lutIndex }
                }
                if (lutIndex < 0) Hint("Tablas 3D en formato .cube de hasta 65 puntos por lado.")
            }
            EffectsTab.BLEND, EffectsTab.FILTERS -> Unit
        }
        if (effects.isNotEmpty()) {
            SectionLabel("Aplicados, en orden")
            ChipRow {
                effects.forEachIndexed { index, effect ->
                    if (effect.isFilter) {
                        // El filtro se edita en su pestaña.
                        Chip("Filtro ${FilterCatalog.preset(effect.resource)?.name ?: ""}".trim(), false) { tab = EffectsTab.FILTERS }
                    } else {
                        val name = EffectCatalog.manifest(effect.effectId)?.name ?: effect.effectId
                        Chip(name, index == selected) { selected = index }
                    }
                }
            }
        }
        if (current != null) EffectEditor(current, t, clip.timelineDurationUs, onSeekClip,
            onChange = { changed -> onEffects(effects.toMutableList().also { it[selected] = changed }) },
            onRemove = {
                onEffects(effects.filterIndexed { i, _ -> i != selected })
                selected = (selected - 1).coerceAtLeast(if (effects.size > 1) 0 else -1)
            },
        )
    }
}

/** Parámetros del efecto elegido con su barra de keyframes. */
@Composable
private fun EffectEditor(
    effect: EffectInstance,
    t: Long,
    clipDurationUs: Long,
    onSeekClip: (Long) -> Unit,
    onChange: (EffectInstance) -> Unit,
    onRemove: () -> Unit,
) {
    val manifest = EffectCatalog.manifest(effect.effectId) ?: return
    val animatable = manifest.params.filter { it.animatable }
    if (animatable.isNotEmpty()) {
        val values = animatable.map { effect.params[it.id] ?: AnimatedValue.of(it.default) }
        val onKey = values.any { it.keyframeAt(t) != null }
        KeyframeBar(
            allTimes = values.flatMap { v -> v.keyframes.map { it.timeUs } }.distinct().sorted(),
            onKey = onKey,
            clipTimeUs = t,
            clipDurationUs = clipDurationUs,
            onToggle = {
                val toggled = animatable.associate { param ->
                    val value = effect.params[param.id] ?: AnimatedValue.of(param.default)
                    param.id to if (onKey) value.withoutKeyframeAt(t) else value.withKeyframeAt(t)
                }
                onChange(effect.copy(params = effect.params + toggled))
            },
            onSeek = onSeekClip,
        )
    }
    for (param in manifest.params) {
        val value = effect.params[param.id] ?: AnimatedValue.of(param.default)
        ValueSlider(param.label, value.valueAt(t), param.min..param.max, { format(param, it) }, neutral = param.default) { picked ->
            val next = if (param.animatable) value.withValueAt(t, picked) else AnimatedValue.of(picked)
            onChange(effect.copy(params = effect.params + (param.id to next)))
        }
    }
    // Las siglas (LUT) se dejan en mayúsculas.
    val name = if (manifest.name.all { it.isUpperCase() }) manifest.name else manifest.name.lowercase(Locale.ROOT)
    ChipRow { Chip("Quitar $name", false, onRemove) }
}

/**
 * Pestaña Filtros: miniaturas del cuadro del clip en el cabezal con cada receta, y para el filtro
 * aplicado su intensidad con keyframes, comparar con el original, aplicarlo a todos, convertirlo
 * en efectos sueltos o quitarlo.
 */
@Composable
private fun FiltersTab(clip: Clip, t: Long, previews: FilterPreviewSource, actions: FilterActions, onSeekClip: (Long) -> Unit) {
    val filter = clip.filter
    FilterStrip(clip, t, previews, filter?.resource, actions.pick)
    if (filter == null) {
        Hint("Toca un filtro para aplicarlo al clip.")
        return
    }
    val intensity = filter.filterIntensity
    KeyframeBar(
        allTimes = intensity.keyframes.map { it.timeUs },
        onKey = intensity.keyframeAt(t) != null,
        clipTimeUs = t,
        clipDurationUs = clip.timelineDurationUs,
        onToggle = {
            actions.setIntensity(if (intensity.keyframeAt(t) != null) intensity.withoutKeyframeAt(t) else intensity.withKeyframeAt(t))
        },
        onSeek = onSeekClip,
    )
    ValueSlider("Intensidad", intensity.valueAt(t), 0f..1f, { "${(it * 100).roundToInt()} %" }, neutral = 1f) {
        actions.setIntensity(intensity.withValueAt(t, it))
    }
    ChipRow {
        CompareChip(actions.compare)
        Chip("Aplicar a todos", false, actions.applyToAll)
        Chip("Ajustar", false, actions.expand)
        Chip("Quitar filtro", false) { actions.pick(null) }
    }
}

/** Mientras se mantiene pulsado, la vista previa muestra el clip sin el filtro. */
@Composable
private fun CompareChip(onCompare: (Boolean) -> Unit) {
    val latest by rememberUpdatedState(onCompare)
    // Si el panel se cierra con el dedo puesto, la vista previa vuelve a mostrar el filtro.
    DisposableEffect(Unit) { onDispose { latest(false) } }
    Text(
        "Mantener: original",
        style = MaterialTheme.typography.labelLarge,
        color = FotogramiaColors.TextPrimary,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .semantics { contentDescription = "Mantener pulsado para ver el original" }
            .clip(RoundedCornerShape(16.dp))
            .background(FotogramiaColors.SurfaceRaised)
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    latest(true)
                    tryAwaitRelease()
                    latest(false)
                })
            }
            .padding(horizontal = FotogramiaSpacing.md, vertical = 6.dp),
    )
}

/**
 * Fila de miniaturas: "Ninguno" y cada receta sobre el cuadro del clip en el cabezal. Las dibuja
 * [EffectStillRenderer] con los mismos shaders que el export, en segundo plano.
 */
@Composable
private fun FilterStrip(clip: Clip, t: Long, source: FilterPreviewSource, current: String?, onPick: (String?) -> Unit) {
    val media = source.media
    val sourceUs = source.thumbnails.quantize(clip.toSourceTime(clip.timelineStartUs + t))
    val images = remember(media?.uri, sourceUs) { mutableStateMapOf<String, ImageBitmap>() }
    LaunchedEffect(media?.uri, sourceUs) {
        if (media == null) return@LaunchedEffect
        val frame = source.thumbnails.frame(media, sourceUs, FILTER_THUMB_PX) ?: return@LaunchedEffect
        images[NO_FILTER] = frame.asImageBitmap()
        for (preset in FilterCatalog.all) {
            val rendered = withContext(Dispatchers.Default) {
                runCatching { source.renderer.render(frame, preset.expand(AnimatedValue.of(1f))) }.getOrNull()
            } ?: continue
            images[preset.id] = rendered.asImageBitmap()
        }
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm),
    ) {
        FilterTile("Ninguno", images[NO_FILTER], current == null) { onPick(null) }
        FilterCatalog.all.forEachIndexed { index, preset ->
            // Un poco más de aire entre grupos (Natural, Temperatura, Retro, Blanco y negro).
            if (index > 0 && FilterCatalog.all[index - 1].group != preset.group) Spacer(Modifier.width(FotogramiaSpacing.sm))
            FilterTile(preset.name, images[preset.id], current == preset.id) { onPick(preset.id) }
        }
    }
}

@Composable
private fun FilterTile(name: String, image: ImageBitmap?, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(FILTER_TILE)
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClickLabel = "Aplicar $name", onClick = onClick),
    ) {
        Box(
            Modifier
                .size(FILTER_TILE)
                .clip(shape)
                .background(FotogramiaColors.SurfaceRaised)
                .border(2.dp, if (selected) FotogramiaColors.Accent else Color.Transparent, shape),
        ) {
            if (image != null) Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        }
        Text(
            name,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) FotogramiaColors.TextPrimary else FotogramiaColors.TextSecondary,
            maxLines = 1,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

private const val NO_FILTER = ""
private const val FILTER_THUMB_PX = 128
private val FILTER_TILE = 60.dp

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = FotogramiaColors.TextSecondary,
        modifier = Modifier.padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.xs),
    )
}

private fun format(param: EffectParam, value: Float): String = when (param.unit) {
    EffectUnit.PERCENT -> "${(value * 100).roundToInt()} %"
    EffectUnit.STOPS -> String.format(Locale.ROOT, "%+.1f EV", value)
    EffectUnit.PIXELS -> "${value.roundToInt()} px"
    EffectUnit.LEVELS -> "${value.roundToInt()}"
}
