package dev.fotogramia.feature.editor

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.Typeface
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaIcons
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.core.designsystem.HapticEvent
import dev.fotogramia.core.designsystem.rememberHaptics
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Background
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.CanvasLimits
import dev.fotogramia.engine.model.CanvasPreset
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipKey
import dev.fotogramia.engine.model.ClipMask
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.CropRect
import dev.fotogramia.engine.model.FrameRates
import dev.fotogramia.engine.model.MaskShape
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.TextAlignment
import dev.fotogramia.engine.model.TextAnimation
import dev.fotogramia.engine.model.TextAnimationType
import dev.fotogramia.engine.model.TextFont
import dev.fotogramia.engine.model.TextLoopType
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.TextTemplate
import dev.fotogramia.engine.model.TextTemplates
import dev.fotogramia.engine.rendering.SystemTypefaces
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Alto máximo del contenido de un panel: el visor debe seguir siendo usable mientras se ajusta. */
private val PANEL_MAX_HEIGHT = 168.dp

/** Paleta común de los selectores de color (ARGB). */
private val SWATCHES = listOf(
    0xFFFFFFFF, 0xFF000000, 0xFFF2A93B, 0xFFE5675C, 0xFFF4D35E, 0xFF5FC88F,
    0xFF4C7DD9, 0xFF6BD1F2, 0xFFC77DDB, 0xFFFF8FB1, 0xFF8D6E63, 0xFF9EA3AA,
).map { it.toInt() }

private val GRADIENTS = listOf(
    Background.Gradient(0xFF232526.toInt(), 0xFF414345.toInt(), 90f),
    Background.Gradient(0xFF0F2027.toInt(), 0xFF2C5364.toInt(), 90f),
    Background.Gradient(0xFFF2A93B.toInt(), 0xFFE5675C.toInt(), 45f),
    Background.Gradient(0xFF4C7DD9.toInt(), 0xFFC77DDB.toInt(), 0f),
)

/** Panel inferior con cabecera (cerrar a la izquierda, listo a la derecha) y contenido desplazable. */
@Composable
internal fun Panel(title: String, onClose: () -> Unit, maxHeight: Dp = PANEL_MAX_HEIGHT, content: @Composable () -> Unit) {
    val haptics = rememberHaptics()
    Column(Modifier.fillMaxWidth().background(FotogramiaColors.Surface).padding(bottom = FotogramiaSpacing.sm)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = FotogramiaSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(FotogramiaIcons.Close, contentDescription = "Cerrar") }
            Text(title, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            IconButton(onClick = { haptics.perform(HapticEvent.Confirm); onClose() }) {
                Icon(FotogramiaIcons.Check, contentDescription = "Listo", tint = FotogramiaColors.Accent)
            }
        }
        Column(Modifier.heightIn(max = maxHeight).verticalScroll(rememberScrollState())) { content() }
    }
}

/**
 * Ajuste con valor: etiqueta, deslizador ámbar y valor a la derecha, con el contrato de
 * [SliderContract]: el arrastre es relativo, un toque a un lado del pulgar da un paso fino y un
 * doble toque vuelve a [neutral]. La lectura se pone ámbar mientras se arrastra y pasar por el
 * neutro vibra. El cambio se confirma al soltar ([onCommit]) para que cada arrastre sea un solo
 * paso de deshacer.
 */
@Composable
internal fun ValueSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: (Float) -> String,
    neutral: Float? = null,
    onCommit: (Float) -> Unit,
) {
    var draft by remember { mutableFloatStateOf(value) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(value) { if (!dragging) draft = value }
    val haptics = rememberHaptics()
    val latestValue by rememberUpdatedState(value)
    val latestCommit by rememberUpdatedState(onCommit)
    val latestNeutral by rememberUpdatedState(neutral)
    val doubleTapMs = LocalViewConfiguration.current.doubleTapTimeoutMillis
    fun move(to: Float) {
        // Pasar por el valor neutro (sin efecto) se siente: es el punto al que más se vuelve.
        val n = latestNeutral
        if (n != null && crosses(draft, to, n)) haptics.perform(HapticEvent.Snap)
        draft = to
    }
    fun commit() {
        if (draft != latestValue) latestCommit(draft)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FotogramiaSpacing.lg)
            .semantics {
                if (neutral != null) {
                    customActions = listOf(CustomAccessibilityAction("Restablecer") { move(neutral); commit(); true })
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = FotogramiaColors.TextSecondary, modifier = Modifier.width(84.dp))
        Slider(
            value = draft.coerceIn(range.start, range.endInclusive),
            onValueChange = { move(it) },
            onValueChangeFinished = { commit() },
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = FotogramiaColors.Accent,
                activeTrackColor = FotogramiaColors.Accent,
                inactiveTrackColor = FotogramiaColors.SurfaceRaised,
            ),
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = FotogramiaSpacing.xs)
                .pointerInput(range) {
                    var lastTapAt: Long? = null
                    awaitEachGesture {
                        // Los gestos se resuelven aquí, antes que el deslizador, para que el toque no
                        // salte al punto tocado; el deslizador queda para dibujar y para TalkBack.
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        down.consume()
                        val slop = viewConfiguration.touchSlop
                        val width = size.width.toFloat()
                        val start = draft
                        var origin: Float? = null
                        var released = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            val dx = change.position.x - down.position.x
                            val dy = change.position.y - down.position.y
                            if (origin == null) {
                                // Un gesto vertical es del panel, que se desplaza.
                                if (abs(dy) > slop && abs(dy) > abs(dx)) return@awaitEachGesture
                                if (abs(dx) > slop) {
                                    origin = change.position.x
                                    dragging = true
                                }
                            }
                            origin?.let { move(SliderContract.drag(start, change.position.x - it, width, range)) }
                            change.consume()
                            if (!change.pressed) {
                                released = true
                                break
                            }
                        }
                        if (origin != null) {
                            dragging = false
                            commit()
                            return@awaitEachGesture
                        }
                        if (!released) return@awaitEachGesture
                        val now = SystemClock.uptimeMillis()
                        val n = latestNeutral
                        if (n != null && lastTapAt?.let { now - it < doubleTapMs } == true) {
                            move(n)
                            lastTapAt = null
                        } else {
                            move(SliderContract.step(draft, down.position.x > SliderContract.thumbX(draft, width, range), range))
                            lastTapAt = now
                        }
                        commit()
                    }
                },
        )
        Text(
            format(draft),
            style = MaterialTheme.typography.labelMedium,
            color = if (dragging) FotogramiaColors.Accent else Color.Unspecified,
            textAlign = TextAlign.End,
            modifier = Modifier.width(56.dp),
        )
    }
}

/** Si al pasar de [from] a [to] se llega o se cruza [neutral]. */
internal fun crosses(from: Float, to: Float, neutral: Float): Boolean =
    from != neutral && (to == neutral || (from < neutral) != (to < neutral))

@Composable
internal fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) FotogramiaColors.OnAccent else FotogramiaColors.TextPrimary,
        // Área táctil de 48 dp aunque el chip dibujado sea más bajo (Fase 5, bloque D).
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .semantics { this.selected = selected }
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) FotogramiaColors.Accent else FotogramiaColors.SurfaceRaised)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = FotogramiaSpacing.md, vertical = 6.dp),
    )
}

@Composable
internal fun ChipRow(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

/**
 * Categorías de un panel (Color, Estilo, LUT...): botones conmutables unidos que cambian de forma
 * al activarse, para que no se confundan con los chips de opciones que hay debajo (ADR-0023).
 */
@Composable
internal fun <T> CategoryGroup(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        options.forEachIndexed { index, option ->
            ToggleButton(
                checked = option == selected,
                onCheckedChange = { onSelect(option) },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                colors = ToggleButtonDefaults.colors(
                    containerColor = FotogramiaColors.SurfaceRaised,
                    contentColor = FotogramiaColors.TextPrimary,
                    checkedContainerColor = FotogramiaColors.TextPrimary,
                    checkedContentColor = FotogramiaColors.Surface,
                ),
                modifier = Modifier.semantics { role = Role.Tab },
            ) { Text(label(option), style = MaterialTheme.typography.labelLarge) }
        }
    }
}

@Composable
internal fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = FotogramiaColors.TextSecondary,
        modifier = Modifier.padding(start = FotogramiaSpacing.lg, top = FotogramiaSpacing.sm),
    )
}

@Composable
private fun IconChip(icon: ImageVector, label: String, selected: Boolean = false, onClick: () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = FotogramiaSpacing.sm, vertical = FotogramiaSpacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) FotogramiaColors.Accent else FotogramiaColors.TextPrimary)
        Text(label, style = MaterialTheme.typography.labelSmall, color = if (selected) FotogramiaColors.Accent else FotogramiaColors.TextPrimary)
    }
}

/** Fila de colores; [none] añade una opción "sin color" al principio (valor 0). */
@Composable
internal fun SwatchRow(selected: Int, none: Boolean = false, onPick: (Int) -> Unit) {
    ChipRow {
        if (none) Swatch(0, selected == 0, onPick)
        SWATCHES.forEach { Swatch(it, it == selected, onPick) }
    }
}

@Composable
private fun Swatch(color: Int, selected: Boolean, onPick: (Int) -> Unit) {
    val description = if (color == 0) "Sin color" else String.format(Locale.ROOT, "Color #%06X", color and 0xFFFFFF)
    Box(
        Modifier
            .size(30.dp)
            .semantics {
                this.selected = selected
                contentDescription = description
            }
            .clip(CircleShape)
            .background(if (color == 0) FotogramiaColors.SurfaceRaised else Color(color))
            .border(if (selected) 3.dp else 1.dp, if (selected) FotogramiaColors.Accent else FotogramiaColors.Outline, CircleShape)
            .clickable(role = Role.RadioButton) { onPick(color) },
        contentAlignment = Alignment.Center,
    ) {
        if (color == 0) Icon(FotogramiaIcons.Close, contentDescription = null, modifier = Modifier.size(14.dp), tint = FotogramiaColors.TextSecondary)
    }
}

internal fun seconds(us: Float) = String.format(Locale.ROOT, "%.1f s", us / 1_000_000f)
private fun percent(value: Float) = "${(value * 100).roundToInt()} %"

// --- Transformar ---

/**
 * Posición, escala, rotación, opacidad, volteos y recorte del clip seleccionado. También ofrece
 * pantalla dividida con el clip de otra pista de video bajo el cabezal.
 *
 * Los deslizadores muestran el valor en el cabezal ([clipTimeUs], tiempo de clip). Si la
 * propiedad está animada, cambiarlo crea o actualiza el keyframe del cabezal (ADR-0016).
 */
@Composable
fun TransformPanel(
    transform: ClipTransform,
    media: MediaRef?,
    canvas: Canvas,
    canSplitScreen: Boolean,
    clipTimeUs: Long,
    clipDurationUs: Long,
    onCommit: (ClipTransform) -> Unit,
    onSeekClip: (Long) -> Unit,
    onSplitScreen: () -> Unit,
    onClose: () -> Unit,
) {
    val t = clipTimeUs
    Panel("Transformar", onClose, maxHeight = 260.dp) {
        KeyframeBar(transform, t, clipDurationUs, onCommit, onSeekClip)
        ValueSlider("Escala", transform.scale.valueAt(t), 0.1f..3f, ::percent, neutral = 1f) { onCommit(transform.copy(scale = transform.scale.withValueAt(t, it))) }
        ValueSlider("Posición X", transform.offsetX.valueAt(t), -0.75f..0.75f, ::percent, neutral = 0f) {
            onCommit(transform.copy(offsetX = transform.offsetX.withValueAt(t, it)))
        }
        ValueSlider("Posición Y", transform.offsetY.valueAt(t), -0.75f..0.75f, ::percent, neutral = 0f) {
            onCommit(transform.copy(offsetY = transform.offsetY.withValueAt(t, it)))
        }
        ValueSlider("Rotación", transform.rotationDegrees.valueAt(t), -180f..180f, { "${it.roundToInt()}°" }, neutral = 0f) {
            onCommit(transform.copy(rotationDegrees = transform.rotationDegrees.withValueAt(t, it)))
        }
        ValueSlider("Opacidad", transform.opacity.valueAt(t), 0f..1f, ::percent) {
            onCommit(transform.copy(opacity = transform.opacity.withValueAt(t, it)))
        }
        // La curva se elige en el keyframe del cabezal si hay otro después.
        val segmentCurve = curveAt(transform, t)
        if (segmentCurve != null) CurvePicker(segmentCurve) { onCommit(transform.withInterpolationAt(t, it)) }
        ChipRow {
            IconChip(FotogramiaIcons.Transform, "Voltear H", transform.flipHorizontal) { onCommit(transform.copy(flipHorizontal = !transform.flipHorizontal)) }
            IconChip(FotogramiaIcons.Transform, "Voltear V", transform.flipVertical) { onCommit(transform.copy(flipVertical = !transform.flipVertical)) }
            if (canSplitScreen) IconChip(FotogramiaIcons.SplitScreen, "Dividida", onClick = onSplitScreen)
            IconChip(FotogramiaIcons.Undo, "Restablecer") { onCommit(ClipTransform.IDENTITY) }
        }
        if (media != null) {
            SectionLabel("Recorte")
            ChipRow {
                Chip("Original", transform.crop.isFull) { onCommit(transform.copy(crop = CropRect.FULL)) }
                Chip("Lienzo", false) { onCommit(transform.copy(crop = SplitScreen.centerCrop(media, canvas.width.toFloat() / canvas.height))) }
                listOf("1:1" to 1f, "9:16" to 9f / 16f, "16:9" to 16f / 9f, "4:5" to 0.8f).forEach { (label, aspect) ->
                    Chip(label, false) { onCommit(transform.copy(crop = SplitScreen.centerCrop(media, aspect))) }
                }
            }
        }
    }
}

// --- Audio del clip ---

/**
 * Volumen (hasta 200 %, animable con keyframes en el cabezal como Transformar, ADR-0018) y fundidos
 * de entrada y salida del clip seleccionado.
 */
@Composable
fun ClipAudioPanel(
    clip: Clip,
    clipTimeUs: Long,
    onCommit: (volume: AnimatedValue, fadeInUs: Long, fadeOutUs: Long) -> Unit,
    onSeekClip: (Long) -> Unit,
    onClose: () -> Unit,
) {
    val maxFade = minOf(clip.timelineDurationUs / 2, 10_000_000L).toFloat().coerceAtLeast(1f)
    val volume = clip.volume
    val t = clipTimeUs
    Panel("Audio del clip", onClose) {
        KeyframeBar(
            allTimes = volume.keyframes.map { it.timeUs },
            onKey = volume.keyframeAt(t) != null,
            clipTimeUs = t,
            clipDurationUs = clip.timelineDurationUs,
            onToggle = {
                val next = if (volume.keyframeAt(t) != null) volume.withoutKeyframeAt(t) else volume.withKeyframeAt(t)
                onCommit(next, clip.fadeInUs, clip.fadeOutUs)
            },
            onSeek = onSeekClip,
        )
        ValueSlider("Volumen", volume.valueAt(t), 0f..Clip.MAX_VOLUME, ::percent) {
            onCommit(volume.withValueAt(t, it), clip.fadeInUs, clip.fadeOutUs)
        }
        ValueSlider("Entrada", clip.fadeInUs.toFloat(), 0f..maxFade, ::seconds) {
            onCommit(volume, (it / 100_000f).roundToLong() * 100_000, clip.fadeOutUs)
        }
        ValueSlider("Salida", clip.fadeOutUs.toFloat(), 0f..maxFade, ::seconds) {
            onCommit(volume, clip.fadeInUs, (it / 100_000f).roundToLong() * 100_000)
        }
        ChipRow {
            val silent = volume.isZero
            Chip("Silenciar", silent) { onCommit(AnimatedValue.of(if (silent) 1f else 0f), clip.fadeInUs, clip.fadeOutUs) }
            Chip("Sin fundidos", clip.fadeInUs == 0L && clip.fadeOutUs == 0L) { onCommit(volume, 0, 0) }
        }
    }
}

/**
 * Panel del modo Curva (ADR-0026): mientras está abierto, la línea de tiempo muestra la curva de
 * volumen del clip para editarla con el dedo. Aquí quedan la barra de keyframes del cabezal (la vía
 * accesible), la lectura del volumen en el cabezal y Restablecer.
 */
@Composable
fun VolumeCurvePanel(
    clip: Clip,
    clipTimeUs: Long,
    onCommit: (volume: AnimatedValue, fadeInUs: Long, fadeOutUs: Long) -> Unit,
    onSeekClip: (Long) -> Unit,
    onClose: () -> Unit,
) {
    val volume = clip.volume
    val t = clipTimeUs
    Panel("Curva de volumen", onClose) {
        KeyframeBar(
            allTimes = volume.keyframes.map { it.timeUs },
            onKey = volume.keyframeAt(t) != null,
            clipTimeUs = t,
            clipDurationUs = clip.timelineDurationUs,
            onToggle = {
                val next = if (volume.keyframeAt(t) != null) VolumeCurve.removePoint(volume, t) else VolumeCurve.addPoint(volume, t)
                onCommit(next, clip.fadeInUs, clip.fadeOutUs)
            },
            onSeek = onSeekClip,
        )
        Text(
            "En el cabezal: ${VolumeCurve.label(volume.valueAt(t))}",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.xs),
        )
        Text(
            "Toca la línea para añadir un punto, arrástralo para moverlo y tócalo dos veces para quitarlo. Las asas blancas cambian los fundidos.",
            style = MaterialTheme.typography.labelMedium,
            color = FotogramiaColors.TextSecondary,
            modifier = Modifier.padding(horizontal = FotogramiaSpacing.lg),
        )
        ChipRow {
            val neutral = !volume.isAnimated && volume.constant == 1f && clip.fadeInUs == 0L && clip.fadeOutUs == 0L
            Chip("Restablecer", false) { if (!neutral) onCommit(AnimatedValue.of(1f), 0, 0) }
        }
    }
}

// --- Texto ---

private enum class TextTarget(val label: String) { FILL("Texto"), STROKE("Contorno"), BOX("Fondo") }

/**
 * Edición de un clip de texto: contenido (se aplica con Listo del teclado o al cerrar), fuente,
 * negrita y cursiva, tamaño, alineación, colores de texto, contorno y caja, y sombra;
 * plantillas de estilo y animaciones de entrada, salida y bucle (ADR-0019).
 */
@Composable
fun TextPanel(spec: TextSpec, onCommit: (TextSpec) -> Unit, onTemplate: (TextTemplate) -> Unit, onClose: () -> Unit) {
    var content by rememberSaveable(spec.content) { mutableStateOf(spec.content) }
    var target by rememberSaveable { mutableStateOf(TextTarget.FILL) }
    val commitContent = { if (content.isNotBlank() && content != spec.content) onCommit(spec.copy(content = content)) }
    Panel("Texto", onClose = { commitContent(); onClose() }) {
        OutlinedTextField(
            value = content,
            onValueChange = { content = it },
            singleLine = false,
            maxLines = 3,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { commitContent() }),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = FotogramiaColors.Accent, cursorColor = FotogramiaColors.Accent),
            modifier = Modifier.fillMaxWidth().padding(horizontal = FotogramiaSpacing.lg),
        )
        SectionLabel("Plantillas")
        ChipRow { TextTemplates.all.forEach { template -> Chip(template.name, false) { onTemplate(template) } } }
        ChipRow {
            TextFont.entries.forEach { font ->
                FontSample(font, spec.font == font) { onCommit(spec.copy(font = font)) }
            }
            Chip("B", spec.bold) { onCommit(spec.copy(bold = !spec.bold)) }
            Chip("I", spec.italic) { onCommit(spec.copy(italic = !spec.italic)) }
            Chip("Sombra", spec.shadow) { onCommit(spec.copy(shadow = !spec.shadow)) }
        }
        ValueSlider("Tamaño", spec.sizeFraction, 0.02f..0.2f, { "${(it * 100).roundToInt()}" }) { onCommit(spec.copy(sizeFraction = it)) }
        ChipRow {
            Chip("Izquierda", spec.align == TextAlignment.START) { onCommit(spec.copy(align = TextAlignment.START)) }
            Chip("Centro", spec.align == TextAlignment.CENTER) { onCommit(spec.copy(align = TextAlignment.CENTER)) }
            Chip("Derecha", spec.align == TextAlignment.END) { onCommit(spec.copy(align = TextAlignment.END)) }
        }
        ChipRow { TextTarget.entries.forEach { Chip(it.label, target == it) { target = it } } }
        when (target) {
            TextTarget.FILL -> SwatchRow(spec.color) { onCommit(spec.copy(color = it)) }
            TextTarget.STROKE -> {
                SwatchRow(if (spec.strokeWidth > 0f) spec.strokeColor else 0, none = true) {
                    onCommit(if (it == 0) spec.copy(strokeWidth = 0f) else spec.copy(strokeColor = it, strokeWidth = spec.strokeWidth.takeIf { w -> w > 0f } ?: 0.08f))
                }
                if (spec.strokeWidth > 0f) {
                    ValueSlider("Grosor", spec.strokeWidth, 0.02f..0.3f, ::percent) { onCommit(spec.copy(strokeWidth = it)) }
                }
            }
            TextTarget.BOX -> SwatchRow(spec.backgroundColor, none = true) { onCommit(spec.copy(backgroundColor = it)) }
        }
        AnimationRow("Entrada", spec.animationIn) { onCommit(spec.copy(animationIn = it)) }
        AnimationRow("Salida", spec.animationOut) { onCommit(spec.copy(animationOut = it)) }
        SectionLabel("Bucle")
        ChipRow {
            Chip("Ninguno", spec.loop == null) { onCommit(spec.copy(loop = null)) }
            TextLoopType.entries.forEach { loop -> Chip(loop.label, spec.loop == loop) { onCommit(spec.copy(loop = loop)) } }
        }
    }
}

/** Tipo de animación de entrada o salida y su duración. */
@Composable
private fun AnimationRow(label: String, animation: TextAnimation?, onCommit: (TextAnimation?) -> Unit) {
    SectionLabel(label)
    ChipRow {
        Chip("Ninguna", animation == null) { onCommit(null) }
        TextAnimationType.entries.forEach { type ->
            Chip(type.label, animation?.type == type) { onCommit(TextAnimation(type, animation?.durationUs ?: TextAnimation.DEFAULT_DURATION_US)) }
        }
    }
    if (animation != null) {
        ValueSlider(
            "Duración",
            animation.durationUs / 1e6f,
            TextAnimation.MIN_DURATION_US / 1e6f..TextAnimation.MAX_DURATION_US / 1e6f,
            { String.format(Locale.ROOT, "%.1f s", it) },
        ) { onCommit(animation.copy(durationUs = (it * 10).roundToInt() * 100_000L)) }
    }
}

@Composable
private fun FontSample(font: TextFont, selected: Boolean, onClick: () -> Unit) {
    // La misma tipografía que dibuja el video, para que la muestra coincida con el resultado.
    val family = remember(font) { FontFamily(Typeface(SystemTypefaces.resolve(font, bold = false, italic = false))) }
    val name = when (font) {
        TextFont.SANS -> "Sans"
        TextFont.SERIF -> "Serif"
        TextFont.MONO -> "Mono"
        TextFont.CONDENSED -> "Estrecha"
    }
    Column(
        Modifier
            .semantics { this.selected = selected }
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) FotogramiaColors.Accent.copy(alpha = 0.18f) else FotogramiaColors.SurfaceRaised)
            .border(if (selected) 2.dp else 0.dp, if (selected) FotogramiaColors.Accent else Color.Transparent, RoundedCornerShape(8.dp))
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = FotogramiaSpacing.md, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Aa",
            style = TextStyle(
                fontFamily = family,
                fontSize = 18.sp,
                fontWeight = if (font == TextFont.CONDENSED) FontWeight.Light else FontWeight.Normal,
                fontStyle = FontStyle.Normal,
            ),
        )
        Text(name, style = MaterialTheme.typography.labelSmall, color = FotogramiaColors.TextSecondary)
    }
}

// --- Lienzo ---

/** Formato del lienzo y fondo donde los clips no lo cubren, y guardar el proyecto como plantilla. */
@Composable
fun CanvasPanel(
    canvas: Canvas,
    background: Background,
    onPreset: (CanvasPreset) -> Unit,
    onCustomSize: (Int, Int) -> Unit,
    onFrameRate: (Int?) -> Unit,
    frameRateNote: String,
    onBackground: (Background) -> Unit,
    projectName: String,
    onSaveTemplate: (String) -> Unit,
    onClose: () -> Unit,
) {
    Panel("Lienzo", onClose) {
        var custom by rememberSaveable { mutableStateOf(false) }
        var naming by rememberSaveable { mutableStateOf(false) }
        SectionLabel("Formato")
        ChipRow {
            CanvasPreset.entries.forEach { preset ->
                Chip(preset.label, canvas.width == preset.width && canvas.height == preset.height) { onPreset(preset) }
            }
            val isPreset = CanvasPreset.entries.any { canvas.width == it.width && canvas.height == it.height }
            Chip(if (isPreset) "Libre" else "Libre ${canvas.width}x${canvas.height}", !isPreset) { custom = true }
        }
        SectionLabel("Cuadros por segundo")
        ChipRow {
            Chip("Auto", canvas.frameRateAuto) { onFrameRate(null) }
            FrameRates.PRESETS.forEach { fps ->
                Chip("$fps", !canvas.frameRateAuto && canvas.frameRateNum == fps && canvas.frameRateDen == 1) { onFrameRate(fps) }
            }
        }
        Text(
            frameRateNote,
            style = MaterialTheme.typography.labelMedium,
            color = FotogramiaColors.TextSecondary,
            modifier = Modifier.padding(horizontal = FotogramiaSpacing.lg),
        )
        SectionLabel("Fondo")
        ChipRow {
            Chip("Color", background is Background.Solid) { if (background !is Background.Solid) onBackground(Background.DEFAULT) }
            Chip("Degradado", background is Background.Gradient) { if (background !is Background.Gradient) onBackground(GRADIENTS.first()) }
            Chip("Desenfoque", background is Background.Blur) { if (background !is Background.Blur) onBackground(Background.Blur()) }
        }
        when (background) {
            is Background.Solid -> SwatchRow(background.color) { onBackground(Background.Solid(it)) }
            is Background.Gradient -> ChipRow {
                GRADIENTS.forEach { gradient ->
                    Box(
                        Modifier
                            .size(width = 52.dp, height = 32.dp)
                            .semantics { selected = gradient == background }
                            .clip(RoundedCornerShape(6.dp))
                            .background(Brush.linearGradient(listOf(Color(gradient.startColor), Color(gradient.endColor))))
                            .border(if (gradient == background) 3.dp else 1.dp, if (gradient == background) FotogramiaColors.Accent else FotogramiaColors.Outline, RoundedCornerShape(6.dp))
                            .clickable(role = Role.RadioButton) { onBackground(gradient) },
                    )
                }
            }
            is Background.Blur -> ValueSlider("Desenfoque", background.sigma, 4f..60f, { "${it.roundToInt()}" }) { onBackground(Background.Blur(it)) }
        }
        SectionLabel("Plantilla")
        ChipRow { Chip("Guardar como plantilla", false) { naming = true } }
        if (custom) {
            CanvasSizeDialog(canvas, onDismiss = { custom = false }) { w, h -> onCustomSize(w, h); custom = false }
        }
        if (naming) {
            TemplateNameDialog(projectName, onDismiss = { naming = false }) { onSaveTemplate(it); naming = false }
        }
    }
}

/** Nombre de la plantilla nueva; solo guarda lienzo, fondo, mezcla y textos, sin medios. */
@Composable
private fun TemplateNameDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Guardar como plantilla") },
        text = {
            Column {
                Text("Se guardan el lienzo, el fondo, la mezcla y los textos. Tus fotos y videos no.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("Nombre") },
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = FotogramiaColors.Accent, cursorColor = FotogramiaColors.Accent),
                    modifier = Modifier.fillMaxWidth().padding(top = FotogramiaSpacing.sm),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name) }, enabled = name.isNotBlank()) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// --- Máscara y croma (ADR-0014) ---

/** Máscara geométrica del clip: forma, posición, tamaño, giro, suavizado e inversión. */
@Composable
fun MaskPanel(clip: Clip, onCommit: (ClipMask?, ClipKey?) -> Unit, onClose: () -> Unit) {
    val mask = clip.mask
    fun commit(next: ClipMask?) = onCommit(next, clip.key)
    Panel("Máscara", onClose) {
        ChipRow {
            Chip("Ninguna", mask == null) { commit(null) }
            Chip("Rectángulo", mask?.shape == MaskShape.RECTANGLE) { commit((mask ?: ClipMask()).copy(shape = MaskShape.RECTANGLE)) }
            Chip("Elipse", mask?.shape == MaskShape.ELLIPSE) { commit((mask ?: ClipMask()).copy(shape = MaskShape.ELLIPSE)) }
            Chip("Lineal", mask?.shape == MaskShape.LINEAR) { commit((mask ?: ClipMask()).copy(shape = MaskShape.LINEAR)) }
            if (mask != null) Chip("Invertir", mask.inverted) { commit(mask.copy(inverted = !mask.inverted)) }
        }
        if (mask != null) {
            ValueSlider("Posición X", mask.centerX, 0f..1f, ::percent) { commit(mask.copy(centerX = it)) }
            ValueSlider("Posición Y", mask.centerY, 0f..1f, ::percent) { commit(mask.copy(centerY = it)) }
            if (mask.shape != MaskShape.LINEAR) {
                ValueSlider("Ancho", mask.width, 0.05f..1.5f, ::percent) { commit(mask.copy(width = it)) }
                ValueSlider("Alto", mask.height, 0.05f..1.5f, ::percent) { commit(mask.copy(height = it)) }
            }
            ValueSlider("Rotación", mask.rotationDegrees, -180f..180f, { "${it.roundToInt()}°" }, neutral = 0f) { commit(mask.copy(rotationDegrees = it)) }
            ValueSlider("Suavizado", mask.feather, 0f..0.3f, ::percent) { commit(mask.copy(feather = it)) }
        }
    }
}

/** Clave de color del clip: croma (color elegido) o luma (claros u oscuros). */
@Composable
fun KeyPanel(clip: Clip, onCommit: (ClipMask?, ClipKey?) -> Unit, onClose: () -> Unit) {
    val key = clip.key
    fun commit(next: ClipKey?) = onCommit(clip.mask, next)
    Panel("Croma", onClose) {
        ChipRow {
            Chip("Ninguno", key == null) { commit(null) }
            Chip("Croma", key is ClipKey.Chroma) { if (key !is ClipKey.Chroma) commit(ClipKey.Chroma()) }
            Chip("Luma", key is ClipKey.Luma) { if (key !is ClipKey.Luma) commit(ClipKey.Luma()) }
        }
        when (key) {
            is ClipKey.Chroma -> {
                SectionLabel("Color clave")
                ChipRow { KEY_COLORS.forEach { Swatch(it, it == key.color) { color -> commit(key.copy(color = color)) } } }
                ValueSlider("Tono", hueOf(key.color), 0f..360f, { "${it.roundToInt()}°" }) { commit(key.copy(color = keyColorForHue(it))) }
                ValueSlider("Similitud", key.similarity, 0f..0.6f, ::percent) { commit(key.copy(similarity = it)) }
                ValueSlider("Suavidad", key.smoothness, 0f..0.3f, ::percent) { commit(key.copy(smoothness = it)) }
                ValueSlider("Derrame", key.spill, 0f..1f, ::percent) { commit(key.copy(spill = it)) }
            }
            is ClipKey.Luma -> {
                ChipRow { Chip("Conservar oscuros", key.keepDark) { commit(key.copy(keepDark = !key.keepDark)) } }
                ValueSlider("Umbral", key.threshold, 0f..1f, ::percent) { commit(key.copy(threshold = it)) }
                ValueSlider("Suavidad", key.smoothness, 0f..0.3f, ::percent) { commit(key.copy(smoothness = it)) }
            }
            null -> Unit
        }
    }
}

/** Fondos de croma habituales: verde y azul de estudio, más magenta y un verde lima. */
private val KEY_COLORS = listOf(ClipKey.GREEN, ClipKey.BLUE, 0xFFFF00FF.toInt(), 0xFF7CFC00.toInt())

private fun hueOf(color: Int): Float {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(color, hsv)
    return hsv[0]
}

/** Color clave saturado con el tono dado; la clave trabaja en CbCr, así que el brillo no importa. */
private fun keyColorForHue(hue: Float): Int = android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 0.8f))

/** Ancho y alto libres del lienzo, en píxeles pares entre 240 y 4096. */
@Composable
private fun CanvasSizeDialog(canvas: Canvas, onDismiss: () -> Unit, onSave: (Int, Int) -> Unit) {
    var width by rememberSaveable { mutableStateOf(canvas.width.toString()) }
    var height by rememberSaveable { mutableStateOf(canvas.height.toString()) }
    val parsed = CanvasLimits.parse(width, height)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tamaño libre") },
        text = {
            Column {
                Text(
                    "Lados entre ${CanvasLimits.MIN_SIDE} y ${CanvasLimits.MAX_SIDE} píxeles; los impares se redondean a par.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                listOf("Ancho" to width, "Alto" to height).forEachIndexed { index, (label, value) ->
                    OutlinedTextField(
                        value = value,
                        onValueChange = { text -> if (text.length <= 4 && text.all(Char::isDigit)) { if (index == 0) width = text else height = text } },
                        singleLine = true,
                        label = { Text(label) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = FotogramiaColors.Accent, cursorColor = FotogramiaColors.Accent),
                        modifier = Modifier.fillMaxWidth().padding(top = FotogramiaSpacing.sm),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { parsed?.let { (w, h) -> onSave(w, h) } }, enabled = parsed != null) { Text("Aplicar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
