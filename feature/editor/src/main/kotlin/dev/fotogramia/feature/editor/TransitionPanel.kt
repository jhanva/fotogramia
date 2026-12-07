package dev.fotogramia.feature.editor

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaIcons
import dev.fotogramia.core.designsystem.FotogramiaShapes
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType
import java.util.Locale
import kotlin.math.roundToLong

private const val MIN_PANEL_DURATION_US = 100_000L

/**
 * Panel inferior de transiciones del clip seleccionado: elegir tipo con vista previa animada,
 * ajustar la duración y confirmar, o aplicar la elección a todas las uniones.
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
    var type by remember(current) { mutableStateOf(current?.type) }
    val upper = maxDurationUs ?: EditorViewModel.DEFAULT_TRANSITION_US
    var durationUs by remember(current, upper) {
        mutableLongStateOf((current?.durationUs ?: EditorViewModel.DEFAULT_TRANSITION_US).coerceIn(MIN_PANEL_DURATION_US, upper.coerceAtLeast(MIN_PANEL_DURATION_US)))
    }
    Column(modifier.fillMaxWidth().background(FotogramiaColors.Surface).padding(bottom = FotogramiaSpacing.sm)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = FotogramiaSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCancel) { Icon(FotogramiaIcons.Close, contentDescription = "Cancelar") }
            Text("Transición", style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            IconButton(onClick = { onConfirm(type, durationUs) }, enabled = maxDurationUs != null || type == null) {
                Icon(FotogramiaIcons.Check, contentDescription = "Aplicar", tint = FotogramiaColors.Accent)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = FotogramiaSpacing.lg),
            horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.md),
        ) {
            TransitionOption(null, "Ninguna", type == null) { type = null }
            TransitionOption(TransitionType.CROSSFADE, "Fundido", type == TransitionType.CROSSFADE) { type = TransitionType.CROSSFADE }
            TransitionOption(TransitionType.WIPE_LEFT, "Cortinilla", type == TransitionType.WIPE_LEFT) { type = TransitionType.WIPE_LEFT }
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
        TextButton(onClick = { onApplyToAll(type, durationUs) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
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

/** Vista previa en bucle: un cuadro azul pasa a uno violeta con la transición elegida. */
@Composable
private fun TransitionPreview(type: TransitionType?, modifier: Modifier) {
    val loop by rememberInfiniteTransition(label = "transicion").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "progreso",
    )
    val from = FotogramiaColors.TrackVideo
    val to = FotogramiaColors.TrackText
    Canvas(modifier.background(Color.Black)) {
        val t = ((loop - 0.2f) / 0.6f).coerceIn(0f, 1f)
        drawRect(from)
        when (type) {
            null -> if (t >= 0.5f) drawRect(to)
            TransitionType.CROSSFADE -> drawRect(to, alpha = t)
            TransitionType.WIPE_LEFT -> drawRect(to, size = Size(size.width * t, size.height))
        }
    }
}
