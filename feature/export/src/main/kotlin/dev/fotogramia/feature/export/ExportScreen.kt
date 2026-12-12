package dev.fotogramia.feature.export

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaIcons
import dev.fotogramia.core.designsystem.FotogramiaShapes
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.core.designsystem.HapticEvent
import dev.fotogramia.core.designsystem.rememberHaptics
import dev.fotogramia.core.designsystem.TimeFormat
import dev.fotogramia.engine.export.ExportQuality
import dev.fotogramia.engine.export.VideoCodec
import java.util.Locale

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
    onShare: (ExportJobState.Succeeded) -> Unit,
    onOpen: (ExportJobState.Succeeded) -> Unit,
    onDone: () -> Unit,
) {
    JobHaptics(state.job)
    Column(
        Modifier.fillMaxSize().background(FotogramiaColors.Background).statusBarsPadding().navigationBarsPadding(),
    ) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(FotogramiaIcons.Back, contentDescription = "Volver al editor") }
            Text("Exportar", style = MaterialTheme.typography.titleMedium)
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(FotogramiaSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.lg),
        ) {
            state.loadError?.let { Text(it, color = FotogramiaColors.Negative) }
            val summary = state.summary ?: return@Column
            Column(
                Modifier.fillMaxWidth().background(FotogramiaColors.Surface, RoundedCornerShape(FotogramiaShapes.cornerMedium)).padding(FotogramiaSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.xs),
            ) {
                Text(summary.name, style = MaterialTheme.typography.titleMedium)
                val (outWidth, outHeight) = state.outputSize ?: (summary.width to summary.height)
                Text(
                    if (state.audioOnly) "${TimeFormat.duration(summary.durationUs)} · solo sonido" else "${TimeFormat.duration(summary.durationUs)} · ${outWidth}×${outHeight} · ${String.format(Locale.ROOT, "%.0f", summary.frameRate)} fps${if (state.keepHdr) " · HDR" else ""}",
                    color = FotogramiaColors.TextSecondary,
                )
                Text("${if (state.audioOnly) "M4A con audio AAC" else if (summary.hasAudio) "MP4 con audio AAC" else "MP4 sin audio"} · tamaño estimado hasta ${ExportPlanning.formatBytes(state.estimatedBytes)}", color = FotogramiaColors.TextSecondary)
            }

            when (val job = state.job) {
                ExportJobState.Idle -> {
                    ExportOptions(state, onSelectCodec, onSelectResolution, onSelectQuality, onKeepHdr, onAudioOnly, onPreset)
                    if (otherExportRunning) {
                        Text("Ya hay otra exportación en curso. Espera a que termine.", color = FotogramiaColors.TextSecondary)
                    }
                    Button(
                        onClick = onStart,
                        enabled = !otherExportRunning && summary.durationUs > 0,
                        colors = ButtonDefaults.buttonColors(containerColor = FotogramiaColors.Accent, contentColor = FotogramiaColors.OnAccent),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (state.audioOnly) "Exportar audio" else "Exportar video") }
                }
                is ExportJobState.Running -> {
                    Text("Exportando… ${job.progress} %", style = MaterialTheme.typography.titleSmall)
                    LinearProgressIndicator(
                        progress = { job.progress / 100f },
                        color = FotogramiaColors.Accent,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Puedes salir de esta pantalla: la exportación continúa en segundo plano.",
                        color = FotogramiaColors.TextSecondary,
                    )
                    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancelar") }
                }
                is ExportJobState.Succeeded -> {
                    Text(if (job.mimeType == MIME_AUDIO) "Audio guardado en Música/fotogramia" else "Video guardado en Películas/fotogramia", style = MaterialTheme.typography.titleSmall, color = FotogramiaColors.Positive)
                    Text("${job.displayName} · ${ExportPlanning.formatBytes(job.sizeBytes)}", color = FotogramiaColors.TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
                        Button(
                            onClick = { onShare(job) },
                            colors = ButtonDefaults.buttonColors(containerColor = FotogramiaColors.Accent, contentColor = FotogramiaColors.OnAccent),
                        ) { Text("Compartir") }
                        OutlinedButton(onClick = { onOpen(job) }) { Text("Abrir") }
                        OutlinedButton(onClick = onDone) { Text("Listo") }
                    }
                }
                is ExportJobState.Failed -> {
                    Text(job.message, color = FotogramiaColors.Negative)
                    Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text("Reintentar") }
                }
                is ExportJobState.Cancelled -> {
                    Text("Exportación cancelada", color = FotogramiaColors.TextSecondary)
                    Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text("Exportar de nuevo") }
                }
            }
            Spacer(Modifier.height(FotogramiaSpacing.sm))
        }
    }
}

/** Resolución, códec, calidad y HDR (ADR-0020). Solo se ofrece lo que el dispositivo codifica. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExportOptions(
    state: ExportUiState,
    onSelectCodec: (VideoCodec) -> Unit,
    onSelectResolution: (Int) -> Unit,
    onSelectQuality: (ExportQuality) -> Unit,
    onKeepHdr: (Boolean) -> Unit,
    onAudioOnly: (Boolean) -> Unit,
    onPreset: (ExportPreset) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.xs)) {
        val summary = state.summary
        if (summary?.hasAudio == true) {
            Text("Qué exportar", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
                FilterChip(selected = !state.audioOnly, onClick = { onAudioOnly(false) }, label = { Text("Video") })
                FilterChip(selected = state.audioOnly, onClick = { onAudioOnly(true) }, label = { Text("Solo audio") })
            }
        }
        if (state.audioOnly) {
            Text("AAC estéreo en un archivo M4A, con la mezcla y el bus maestro del proyecto.", style = MaterialTheme.typography.bodySmall, color = FotogramiaColors.TextSecondary)
            return@Column
        }
        Text("Formatos rápidos", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
            ExportPlanning.PRESETS.forEach { preset ->
                FilterChip(selected = preset == state.preset, onClick = { onPreset(preset) }, label = { Text(preset.label) })
            }
        }
        state.preset?.let { preset ->
            Text(preset.description, style = MaterialTheme.typography.bodySmall, color = FotogramiaColors.TextSecondary)
            summary?.let { ExportPlanning.presetMismatch(preset, it.width, it.height) }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = FotogramiaColors.Accent)
            }
        }
        if (state.resolutions.size > 1) {
            Text("Resolución", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
                state.resolutions.forEach { side ->
                    FilterChip(selected = side == state.shortSide, onClick = { onSelectResolution(side) }, label = { Text(ExportPlanning.resolutionLabel(side)) })
                }
            }
        }
        if (state.codecs.size > 1) {
            Text("Códec de video", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
                state.codecs.forEach { codec ->
                    FilterChip(
                        selected = codec == state.codec,
                        enabled = !state.keepHdr || codec == VideoCodec.HEVC,
                        onClick = { onSelectCodec(codec) },
                        label = { Text(if (codec == VideoCodec.H264) "H.264 (más compatible)" else "HEVC (más ligero)") },
                    )
                }
            }
        }
        Text("Calidad", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
            ExportQuality.entries.forEach { quality ->
                FilterChip(selected = quality == state.quality, onClick = { onSelectQuality(quality) }, label = { Text(quality.label) })
            }
        }
        state.hdr?.let { hdr ->
            Text("HDR", style = MaterialTheme.typography.labelLarge)
            FilterChip(
                selected = state.keepHdr,
                enabled = hdr.blocker == null,
                onClick = { onKeepHdr(!state.keepHdr) },
                label = { Text("Conservar HDR") },
            )
            Text(
                hdr.blocker?.let { "$it: se exportará en SDR." }
                    ?: if (state.keepHdr) "HEVC de 10 bits con el color HDR de los videos." else "Sin marcar, los videos HDR se convierten a SDR.",
                style = MaterialTheme.typography.bodySmall,
                color = FotogramiaColors.TextSecondary,
            )
        }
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
