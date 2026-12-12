package dev.fotogramia.feature.editor

import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaIcons
import dev.fotogramia.core.designsystem.FotogramiaShapes
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.core.designsystem.HapticEvent
import dev.fotogramia.core.designsystem.rememberHaptics
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionCategory
import dev.fotogramia.engine.model.TransitionType
import dev.fotogramia.engine.rendering.TransitionMath
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val MIN_PANEL_DURATION_US = 100_000L

/**
 * Panel inferior de transiciones del clip seleccionado: elegir categoría y tipo con vista previa
 * animada, ajustar la duración y confirmar, o aplicar la elección a todas las uniones.
 */
@Composable
fun TransitionPanel(
    current: Transition?,
    maxDurationUs: Long?,
    onCancel: () -> Unit,
    onConfirm: (TransitionType?, Long) -> Unit,
    onApplyToAll: (TransitionType?, Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    var type by remember(current) { mutableStateOf(current?.type) }
    val upper = maxDurationUs ?: EditorViewModel.DEFAULT_TRANSITION_US
    var durationUs by remember(current, upper) {
        mutableLongStateOf((current?.durationUs ?: EditorViewModel.DEFAULT_TRANSITION_US).coerceIn(MIN_PANEL_DURATION_US, upper.coerceAtLeast(MIN_PANEL_DURATION_US)))
    }
    Column(modifier.fillMaxWidth().background(FotogramiaColors.Surface).padding(bottom = FotogramiaSpacing.sm)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = FotogramiaSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCancel) { Icon(FotogramiaIcons.Close, contentDescription = "Cancelar") }
            Text("Transición", style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            IconButton(onClick = { haptics.perform(HapticEvent.Confirm); onConfirm(type, durationUs) }, enabled = maxDurationUs != null || type == null) {
                Icon(FotogramiaIcons.Check, contentDescription = "Aplicar", tint = FotogramiaColors.Accent)
            }
        }
        var category by remember(current) { mutableStateOf(current?.type?.let(TransitionCategory::of) ?: TransitionCategory.BASIC) }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = FotogramiaSpacing.lg),
            horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.xs),
        ) {
            TransitionCategory.entries.forEach { entry ->
                CategoryTab(categoryName(entry), entry == category) { category = entry }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.md),
        ) {
            TransitionOption(null, "Ninguna", type == null) { type = null }
            category.types.forEach { option ->
                TransitionOption(option, transitionName(option), type == option) { type = option }
            }
        }
        if (maxDurationUs == null) {
            Text(
                "Este clip no admite transición de entrada: es el primero o es demasiado corto.",
                style = MaterialTheme.typography.bodySmall,
                color = FotogramiaColors.TextSecondary,
                modifier = Modifier.padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.sm),
            )
        } else if (type != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = FotogramiaSpacing.lg),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Duración", style = MaterialTheme.typography.labelMedium, color = FotogramiaColors.TextSecondary)
                Slider(
                    value = durationUs.toFloat(),
                    onValueChange = { durationUs = (it / 50_000f).roundToLong() * 50_000 },
                    valueRange = MIN_PANEL_DURATION_US.toFloat()..maxDurationUs.coerceAtLeast(MIN_PANEL_DURATION_US + 1).toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = FotogramiaColors.Accent,
                        activeTrackColor = FotogramiaColors.Accent,
                        inactiveTrackColor = FotogramiaColors.SurfaceRaised,
                        activeTickColor = Color.Transparent,
                        inactiveTickColor = Color.Transparent,
                    ),
                    modifier = Modifier.weight(1f).padding(horizontal = FotogramiaSpacing.sm),
                )
                Text(
                    String.format(Locale.ROOT, "%.2f s", durationUs / 1_000_000.0),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.width(52.dp),
                    textAlign = TextAlign.End,
                )
            }
        }
        TextButton(onClick = { haptics.perform(HapticEvent.Confirm); onApplyToAll(type, durationUs) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(if (type == null) "Quitar en todos" else "Aplicar a todos")
        }
    }
}

@Composable
private fun TransitionOption(type: TransitionType?, label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TransitionPreview(
            type,
            Modifier
                .size(width = 72.dp, height = 56.dp)
                .clip(RoundedCornerShape(FotogramiaShapes.cornerSmall))
                .border(
                    if (selected) 2.dp else 1.dp,
                    if (selected) FotogramiaColors.Accent else FotogramiaColors.Outline,
                    RoundedCornerShape(FotogramiaShapes.cornerSmall),
                ),
        )
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) FotogramiaColors.Accent else FotogramiaColors.TextPrimary,
            modifier = Modifier.padding(top = FotogramiaSpacing.xs),
        )
    }
}

/** Pestaña de categoría: texto con subrayado ámbar cuando está elegida. */
@Composable
private fun CategoryTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .minimumInteractiveComponentSize()
            .semantics { this.selected = selected }
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = FotogramiaSpacing.sm, vertical = FotogramiaSpacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) FotogramiaColors.TextPrimary else FotogramiaColors.TextSecondary,
        )
        Box(
            Modifier
                .padding(top = 2.dp)
                .size(width = 20.dp, height = 2.dp)
                .background(if (selected) FotogramiaColors.Accent else Color.Transparent, RoundedCornerShape(1.dp)),
        )
    }
}

fun categoryName(category: TransitionCategory): String = when (category) {
    TransitionCategory.BASIC -> "Básicas"
    TransitionCategory.WIPE -> "Cortinillas"
    TransitionCategory.MOTION -> "Movimiento"
    TransitionCategory.EFFECT -> "Efectos"
}

fun transitionName(type: TransitionType): String = when (type) {
    TransitionType.CROSSFADE -> "Fundido"
    TransitionType.DIP_BLACK -> "A negro"
    TransitionType.DIP_WHITE -> "A blanco"
    TransitionType.WIPE_LEFT -> "Izquierda"
    TransitionType.WIPE_RIGHT -> "Derecha"
    TransitionType.WIPE_UP -> "Arriba"
    TransitionType.WIPE_DOWN -> "Abajo"
    TransitionType.IRIS -> "Iris"
    TransitionType.CLOCK -> "Reloj"
    TransitionType.BLINDS -> "Persianas"
    TransitionType.PUSH_LEFT -> "Empujar izq."
    TransitionType.PUSH_RIGHT -> "Empujar der."
    TransitionType.PUSH_UP -> "Empujar arr."
    TransitionType.PUSH_DOWN -> "Empujar abajo"
    TransitionType.SLIDE_LEFT -> "Deslizar izq."
    TransitionType.SLIDE_RIGHT -> "Deslizar der."
    TransitionType.SLIDE_UP -> "Deslizar arr."
    TransitionType.SLIDE_DOWN -> "Deslizar abajo"
    TransitionType.ZOOM_IN -> "Acercar"
    TransitionType.ZOOM_OUT -> "Alejar"
    TransitionType.PIXELATE -> "Pixelado"
}

private const val PREVIEW_FRAMES = 24
private const val PREVIEW_WIDTH = 48
private const val PREVIEW_HEIGHT = 36

/**
 * Cuadros de la vista previa calculados con [TransitionMath], la misma referencia que valida el
 * export: un clip ámbar con un cuadrante claro pasa a uno violeta.
 */
private fun previewFrames(type: TransitionType?): List<ImageBitmap> {
    val from = FotogramiaColors.TrackVideo.toArgb()
    val to = FotogramiaColors.TrackText.toArgb()
    fun pattern(base: Int): (Float, Float) -> Int = { x, y ->
        if (x < 0.5f && y < 0.5f) TransitionMath.mix(base, 0xFFFFFFFF.toInt(), 0.45f) else base
    }
    val outgoing = pattern(from)
    val incoming = pattern(to)
    val aspect = PREVIEW_WIDTH.toFloat() / PREVIEW_HEIGHT
    return (0 until PREVIEW_FRAMES).map { frame ->
        val p = frame / (PREVIEW_FRAMES - 1f)
        val pixels = IntArray(PREVIEW_WIDTH * PREVIEW_HEIGHT)
        for (j in 0 until PREVIEW_HEIGHT) {
            for (i in 0 until PREVIEW_WIDTH) {
                val x = (i + 0.5f) / PREVIEW_WIDTH
                val y = (j + 0.5f) / PREVIEW_HEIGHT
                pixels[j * PREVIEW_WIDTH + i] = when (type) {
                    null -> if (p < 0.5f) outgoing(x, y) else incoming(x, y)
                    else -> TransitionMath.composite(type, p, x, y, aspect, outgoing, incoming)
                }
            }
        }
        Bitmap.createBitmap(pixels, PREVIEW_WIDTH, PREVIEW_HEIGHT, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

/** Vista previa en bucle con pausas al principio y al final. */
@Composable
private fun TransitionPreview(type: TransitionType?, modifier: Modifier) {
    val frames = remember(type) { previewFrames(type) }
    val loop by rememberInfiniteTransition(label = "transicion").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "progreso",
    )
    Canvas(modifier.background(Color.Black)) {
        val t = ((loop - 0.2f) / 0.6f).coerceIn(0f, 1f)
        val frame = frames[(t * (frames.size - 1)).roundToInt()]
        drawImage(frame, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)
    }
}
