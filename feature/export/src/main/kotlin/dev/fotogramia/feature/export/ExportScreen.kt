package dev.fotogramia.feature.export

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fotogramia.core.designsystem.AspectOutline
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaIcons
import dev.fotogramia.core.designsystem.FotogramiaShapes
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.core.designsystem.HapticEvent
import dev.fotogramia.core.designsystem.ScreenTopBar
import dev.fotogramia.core.designsystem.TimeFormat
import dev.fotogramia.core.designsystem.rememberHaptics
import dev.fotogramia.engine.export.ExportQuality
import dev.fotogramia.engine.export.VideoCodec


@Composable
fun ExportRoute(onBack: () -> Unit, viewModel: ExportViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // El permiso de notificaciones es opcional: sin él la exportación funciona igual.
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { viewModel.start() }

    ExportScreen(
        state = state,
        otherExportRunning = viewModel.otherExportRunning,
        onBack = onBack,
        onSelectCodec = viewModel::selectCodec,
        onSelectResolution = viewModel::selectResolution,
        onSelectQuality = viewModel::selectQuality,
        onKeepHdr = viewModel::setKeepHdr,
        onAudioOnly = viewModel::setAudioOnly,
        onPreset = viewModel::selectPreset,
        onStart = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                viewModel.start()
            }
        },
        onCancel = viewModel::cancel,
        onRetryCompatible = viewModel::retryCompatible,
        onShare = { job ->
            val send = Intent(Intent.ACTION_SEND)
                .setType(job.mimeType)
                .putExtra(Intent.EXTRA_STREAM, job.uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(send, if (job.mimeType == MIME_AUDIO) "Compartir audio" else "Compartir video"))
        },
        onOpen = { job ->
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(job.uri, job.mimeType).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                context.startActivity(view)
            } catch (e: ActivityNotFoundException) {
                // Sin reproductor instalado: el video sigue en la galería.
            }
        },
        onDone = {
            viewModel.acknowledge()
            onBack()
        },
    )
}

/**
 * Export (ADR-0020, rediseño de la Fase 6 C): formatos rápidos primero, el resultado en una línea
 * y los ajustes técnicos plegados. Mientras exporta muestra un progreso ondulado; al terminar o
 * fallar ofrece siempre una salida.
 */
@Composable
fun ExportScreen(
    state: ExportUiState,
    otherExportRunning: Boolean,
    onBack: () -> Unit,
    onSelectCodec: (VideoCodec) -> Unit,
    onSelectResolution: (Int) -> Unit,
    onSelectQuality: (ExportQuality) -> Unit,
    onKeepHdr: (Boolean) -> Unit,
    onAudioOnly: (Boolean) -> Unit,
    onPreset: (ExportPreset) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onRetryCompatible: () -> Unit,
    onShare: (ExportJobState.Succeeded) -> Unit,
    onOpen: (ExportJobState.Succeeded) -> Unit,
    onDone: () -> Unit,
    advancedInitiallyOpen: Boolean = false,
) {
    JobHaptics(state.job)
    Scaffold(
        containerColor = FotogramiaColors.Background,
        topBar = { ScreenTopBar("Exportar", onBack) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(start = FotogramiaSpacing.lg, end = FotogramiaSpacing.lg, bottom = FotogramiaSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.lg),
        ) {
            state.loadError?.let { Text(it, color = FotogramiaColors.Negative) }
            val summary = state.summary ?: return@Column
            SummaryCard(state, summary)
            when (val job = state.job) {
                ExportJobState.Idle -> {
                    ExportOptions(state, advancedInitiallyOpen, onSelectCodec, onSelectResolution, onSelectQuality, onKeepHdr, onAudioOnly, onPreset)
                    if (otherExportRunning) {
                        Text("Ya hay otra exportación en curso. Espera a que termine.", color = FotogramiaColors.TextSecondary)
                    }
                    PrimaryButton(if (state.audioOnly) "Exportar audio" else "Exportar video", enabled = !otherExportRunning && summary.durationUs > 0, onClick = onStart)
                    Text(
                        "Sin marca de agua. Todo se procesa en tu teléfono.",
                        style = MaterialTheme.typography.bodySmall,
                        color = FotogramiaColors.TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is ExportJobState.Running -> Progress(job, onCancel)
                is ExportJobState.Succeeded -> Outcome(
                    icon = FotogramiaIcons.Check,
                    tint = FotogramiaColors.Positive,
                    title = if (job.mimeType == MIME_AUDIO) "Audio guardado" else "Video guardado",
                    detail = "${if (job.mimeType == MIME_AUDIO) "Música/fotogramia" else "Películas/fotogramia"} · ${job.displayName} · ${ExportPlanning.formatBytes(job.sizeBytes)}",
                ) {
                    PrimaryButton("Compartir", onClick = { onShare(job) })
                    Row(horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
                        OutlinedButton(onClick = { onOpen(job) }, modifier = Modifier.weight(1f)) { Text("Abrir") }
                        OutlinedButton(onClick = onDone, modifier = Modifier.weight(1f)) { Text("Listo") }
                    }
                }
                is ExportJobState.Failed -> {
                    val fallback = state.safeFallback
                    Outcome(
                        icon = FotogramiaIcons.Warning,
                        tint = FotogramiaColors.Negative,
                        title = "No se pudo exportar",
                        detail = job.message,
                        hint = failureHint(job.message, fallback),
                    ) {
                        if (fallback != null) {
                            PrimaryButton("Reintentar con ${ExportPlanning.resolutionLabel(fallback)} y H.264", onClick = onRetryCompatible)
                            OutlinedButton(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text("Reintentar igual") }
                        } else {
                            PrimaryButton("Reintentar", onClick = onStart)
                        }
                        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Volver al editor") }
                    }
                }
                is ExportJobState.Cancelled -> Outcome(
                    icon = FotogramiaIcons.Close,
                    tint = FotogramiaColors.TextSecondary,
                    title = "Exportación cancelada",
                    detail = "No se guardó ningún archivo.",
                ) {
                    PrimaryButton("Exportar de nuevo", onClick = onStart)
                }
            }
        }
    }
}

/** Qué hacer tras un fallo, en lenguaje llano y con las opciones que ya existen. */
internal fun failureHint(message: String, fallback: Int?): String? = when {
    "enlaza" in message -> "Abre el proyecto en el editor y vuelve a enlazar los medios que faltan."
    "Espacio" in message && fallback != null -> "Libera espacio o exporta a ${ExportPlanning.resolutionLabel(fallback)}, que ocupa menos."
    "Espacio" in message -> "Libera espacio en el teléfono y vuelve a intentarlo."
    fallback != null -> "Prueba con ${ExportPlanning.resolutionLabel(fallback)} y H.264, que este teléfono codifica sin problemas."
    else -> null
}

@Composable
private fun SummaryCard(state: ExportUiState, summary: ExportSummary) {
    Row(
        Modifier.fillMaxWidth().background(FotogramiaColors.SurfaceRaised, RoundedCornerShape(FotogramiaShapes.cornerLarge)).padding(FotogramiaSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.lg),
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            if (state.audioOnly) {
                Icon(FotogramiaIcons.Music, contentDescription = null, tint = FotogramiaColors.TextSecondary)
            } else {
                AspectOutline(summary.width.toFloat() / summary.height.coerceAtLeast(1), 44.dp, FotogramiaColors.TextSecondary)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(summary.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            val (outWidth, outHeight) = state.outputSize ?: (summary.width to summary.height)
            Text(
                if (state.audioOnly) TimeFormat.duration(summary.durationUs) else "${TimeFormat.duration(summary.durationUs)} · ${outWidth}×${outHeight}",
                style = MaterialTheme.typography.bodyMedium,
                color = FotogramiaColors.TextSecondary,
            )
            Text(
                "${if (state.audioOnly) "M4A" else if (summary.hasAudio) "MP4 con sonido" else "MP4 sin sonido"} · ${ExportPlanning.formatBytes(state.estimatedBytes).let { if (it.startsWith("menos")) it else "hasta $it" }}",
                style = MaterialTheme.typography.bodyMedium,
                color = FotogramiaColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun ExportOptions(
    state: ExportUiState,
    advancedInitiallyOpen: Boolean,
    onSelectCodec: (VideoCodec) -> Unit,
    onSelectResolution: (Int) -> Unit,
    onSelectQuality: (ExportQuality) -> Unit,
    onKeepHdr: (Boolean) -> Unit,
    onAudioOnly: (Boolean) -> Unit,
    onPreset: (ExportPreset) -> Unit,
) {
    val summary = state.summary ?: return
    Column(verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.lg)) {
        if (summary.hasAudio) {
            Segmented(listOf("Video", "Solo audio"), selected = if (state.audioOnly) 1 else 0) { onAudioOnly(it == 1) }
        }
        if (state.audioOnly) {
            Text("AAC estéreo en un archivo M4A, con la mezcla y el bus maestro del proyecto.", color = FotogramiaColors.TextSecondary)
            return@Column
        }
        Column(verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
            SectionTitle("Formatos rápidos")
            ExportPlanning.PRESETS.chunked(2).forEach { row ->
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
                    row.forEach { preset -> PresetCard(preset, preset == state.preset, Modifier.weight(1f).fillMaxHeight()) { onPreset(preset) } }
                }
            }
            state.preset?.let { ExportPlanning.presetMismatch(it, summary.width, summary.height) }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = FotogramiaColors.Accent)
            }
        }
        Text(
            state.settingsLine,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.fillMaxWidth()
                .border(1.dp, FotogramiaColors.Outline, RoundedCornerShape(FotogramiaShapes.cornerMedium))
                .padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.md),
        )
        Advanced(state, advancedInitiallyOpen, onSelectCodec, onSelectResolution, onSelectQuality, onKeepHdr)
    }
}

/** Resolución, códec, calidad y HDR (ADR-0020), plegados. Solo se ofrece lo que el dispositivo codifica. */
@Composable
private fun Advanced(
    state: ExportUiState,
    initiallyOpen: Boolean,
    onSelectCodec: (VideoCodec) -> Unit,
    onSelectResolution: (Int) -> Unit,
    onSelectQuality: (ExportQuality) -> Unit,
    onKeepHdr: (Boolean) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(initiallyOpen) }
    val turn by animateFloatAsState(if (open) 90f else 0f, MaterialTheme.motionScheme.fastEffectsSpec(), label = "chevron")
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(FotogramiaShapes.cornerMedium))
                .clickable(role = Role.Button, onClickLabel = if (open) "Plegar" else "Desplegar") { open = !open }
                .semantics { stateDescription = if (open) "Desplegado" else "Plegado" }
                .padding(horizontal = FotogramiaSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Ajustes avanzados", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Icon(FotogramiaIcons.ChevronRight, contentDescription = null, tint = FotogramiaColors.TextSecondary, modifier = Modifier.rotate(turn))
        }
        AnimatedVisibility(
            visible = open,
            enter = expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) + fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
            exit = shrinkVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) + fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
        ) {
            Column(Modifier.padding(top = FotogramiaSpacing.sm), verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.lg)) {
                if (state.resolutions.size > 1) {
                    Setting("Resolución") {
                        Segmented(state.resolutions.map(ExportPlanning::resolutionLabel), state.resolutions.indexOf(state.shortSide)) {
                            onSelectResolution(state.resolutions[it])
                        }
                    }
                }
                if (state.codecs.size > 1) {
                    Setting("Códec", if (state.codec == VideoCodec.H264) "H.264 se reproduce en todas partes." else "HEVC ocupa menos con la misma calidad.") {
                        Segmented(
                            state.codecs.map { if (it == VideoCodec.H264) "H.264" else "HEVC" },
                            state.codecs.indexOf(state.codec),
                            enabled = { !state.keepHdr || state.codecs[it] == VideoCodec.HEVC },
                        ) { onSelectCodec(state.codecs[it]) }
                    }
                }
                Setting("Calidad") {
                    Segmented(ExportQuality.entries.map { it.label }, ExportQuality.entries.indexOf(state.quality)) {
                        onSelectQuality(ExportQuality.entries[it])
                    }
                }
                state.hdr?.let { hdr ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Conservar HDR", style = MaterialTheme.typography.titleSmall)
                            Text(
                                hdr.blocker?.let { "$it: se exportará en SDR." }
                                    ?: if (state.keepHdr) "HEVC de 10 bits con el color HDR de los videos." else "Los videos HDR se convierten a SDR.",
                                style = MaterialTheme.typography.bodySmall,
                                color = FotogramiaColors.TextSecondary,
                            )
                        }
                        Switch(
                            checked = state.keepHdr,
                            onCheckedChange = onKeepHdr,
                            enabled = hdr.blocker == null,
                            colors = SwitchDefaults.colors(checkedTrackColor = FotogramiaColors.Accent, checkedThumbColor = FotogramiaColors.OnAccent),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Setting(title: String, caption: String? = null, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = FotogramiaColors.TextSecondary)
        content()
        caption?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = FotogramiaColors.TextSecondary) }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}

@Composable
private fun Segmented(labels: List<String>, selected: Int, enabled: (Int) -> Boolean = { true }, onSelect: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        labels.forEachIndexed { index, label ->
            SegmentedButton(
                selected = index == selected,
                onClick = { onSelect(index) },
                enabled = enabled(index),
                shape = SegmentedButtonDefaults.itemShape(index, labels.size),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = FotogramiaColors.AccentContainer,
                    activeContentColor = FotogramiaColors.TextPrimary,
                    inactiveContainerColor = FotogramiaColors.Background,
                    inactiveContentColor = FotogramiaColors.TextSecondary,
                ),
                icon = {},
                label = { Text(label, maxLines = 1) },
            )
        }
    }
}

/** Formato rápido: su proporción dibujada, el nombre y lo que lleva. */
@Composable
private fun PresetCard(preset: ExportPreset, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(FotogramiaShapes.cornerLarge)
    Column(
        modifier
            .clip(shape)
            .background(FotogramiaColors.SurfaceRaised)
            .border(2.dp, if (selected) FotogramiaColors.Accent else FotogramiaColors.SurfaceRaised, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(FotogramiaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm),
    ) {
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            val color = if (selected) FotogramiaColors.Accent else FotogramiaColors.TextSecondary
            if (preset.aspectWidth == 0) {
                Icon(FotogramiaIcons.Video, contentDescription = null, tint = color)
            } else {
                AspectOutline(preset.aspectWidth.toFloat() / preset.aspectHeight, 28.dp, color)
            }
        }
        Text(preset.label, style = MaterialTheme.typography.titleSmall, maxLines = 2)
        Text(preset.description, style = MaterialTheme.typography.bodySmall, color = FotogramiaColors.TextSecondary)
    }
}

@Composable
private fun PrimaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = FotogramiaColors.Accent, contentColor = FotogramiaColors.OnAccent),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) { Text(text, style = MaterialTheme.typography.titleSmall) }
}

/** Progreso ondulado con el porcentaje grande en cifras tabulares. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Progress(job: ExportJobState.Running, onCancel: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.lg)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
            Text("${job.progress} %", style = MaterialTheme.typography.displaySmall)
            Text("Exportando", style = MaterialTheme.typography.titleSmall, color = FotogramiaColors.TextSecondary, modifier = Modifier.padding(bottom = 6.dp))
        }
        LinearWavyProgressIndicator(
            progress = { job.progress / 100f },
            color = FotogramiaColors.Accent,
            trackColor = FotogramiaColors.SurfaceHigh,
            modifier = Modifier.fillMaxWidth().height(WavyProgressIndicatorDefaults.LinearContainerHeight),
        )
        Text("Puedes salir de esta pantalla: la exportación sigue en segundo plano.", color = FotogramiaColors.TextSecondary)
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancelar") }
    }
}

/** Fin o fallo: un icono en círculo, el título, el detalle, qué hacer y las acciones. */
@Composable
private fun Outcome(
    icon: ImageVector,
    tint: androidx.compose.ui.graphics.Color,
    title: String,
    detail: String,
    hint: String? = null,
    actions: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.md)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.md)) {
            Box(Modifier.size(40.dp).background(tint.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = tint)
            }
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        }
        Text(detail, color = FotogramiaColors.TextSecondary)
        hint?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        Spacer(Modifier.height(FotogramiaSpacing.xs))
        actions()
    }
}

/**
 * Vibración al terminar una exportación vista en pantalla: confirmación si sale bien, rechazo si
 * falla. Al volver a una pantalla con el resultado ya mostrado no vibra de nuevo.
 */
@Composable
private fun JobHaptics(job: ExportJobState) {
    val haptics = rememberHaptics()
    var wasRunning by remember { mutableStateOf(false) }
    LaunchedEffect(job) {
        if (job is ExportJobState.Running) {
            wasRunning = true
        } else if (wasRunning) {
            wasRunning = false
            when (job) {
                is ExportJobState.Succeeded -> haptics.perform(HapticEvent.Confirm)
                is ExportJobState.Failed -> haptics.perform(HapticEvent.Reject)
                else -> Unit
            }
        }
    }
}
