package dev.fotogramia.feature.editor

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.BlendMode
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.EffectCatalog
import dev.fotogramia.engine.model.EffectCategory
import dev.fotogramia.engine.model.EffectInstance
import dev.fotogramia.engine.model.EffectParam
import dev.fotogramia.engine.model.EffectUnit
import java.util.Locale
import kotlin.math.roundToInt

/** Pestañas del panel: las categorías del catálogo y la fusión. */
private enum class EffectsTab(val label: String) { COLOR("Color"), STYLE("Estilo"), LUT("LUT"), BLEND("Fusión") }

/**
 * Efectos del clip seleccionado (ADR-0017): añadir del catálogo, importar una LUT `.cube`, editar
 * los parámetros del efecto elegido (con keyframes en el cabezal, como Transformar) y, en imágenes
 * de una pista de capas, el modo de fusión.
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
) {
    var tab by remember(clip.id) { mutableStateOf(if (clip.blendMode != BlendMode.NORMAL) EffectsTab.BLEND else EffectsTab.COLOR) }
    var selected by remember(clip.id) { mutableIntStateOf(clip.effects.lastIndex) }
    val effects = clip.effects
    val current = effects.getOrNull(selected)
    val t = clipTimeUs
    Panel("Efectos", onClose, maxHeight = 260.dp) {
        ChipRow {
            EffectsTab.entries.filter { it != EffectsTab.BLEND || blendable }.forEach { entry ->
                Chip(entry.label, tab == entry) { tab = entry }
            }
        }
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
            EffectsTab.BLEND -> Unit
        }
        if (effects.isNotEmpty()) {
            SectionLabel("Aplicados, en orden")
            ChipRow {
                effects.forEachIndexed { index, effect ->
                    val name = EffectCatalog.manifest(effect.effectId)?.name ?: effect.effectId
                    Chip(name, index == selected) { selected = index }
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
