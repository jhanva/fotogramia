package dev.fotogramia.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaShapes
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.engine.ai.ModelIds
import dev.fotogramia.engine.ai.ModelState
import java.util.Locale

@Composable
fun ModelsRoute(onBack: () -> Unit, viewModel: ModelsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var importTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = importTarget
        importTarget = null
        if (uri != null && id != null) viewModel.import(id, uri)
    }
    ModelsScreen(
        state = state,
        onBack = onBack,
        onImport = { id ->
            importTarget = id
            picker.launch(arrayOf("application/octet-stream", "*/*"))
        },
        onDelete = viewModel::delete,
        onMessageShown = viewModel::consumeMessage,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsScreen(
    state: ModelsUiState,
    onBack: () -> Unit,
    onImport: (String) -> Unit,
    onDelete: (String) -> Unit,
    onMessageShown: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            onMessageShown()
        }
    }
    Scaffold(
        containerColor = FotogramiaColors.Background,
        topBar = {
            TopAppBar(
                title = { Text("Modelos de IA") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Atrás") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = FotogramiaColors.Background),
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(FotogramiaSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm),
        ) {
            item {
                Text(
                    "Todo se ejecuta en el teléfono, sin conexión. Cada modelo se comprueba por su " +
                        "SHA-256 antes de usarlo.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FotogramiaColors.TextSecondary,
                )
            }
            items(state.rows, key = { it.spec.id }) { row ->
                ModelCard(
                    row = row,
                    importing = state.importing == row.spec.id,
                    onImport = { onImport(row.spec.id) },
                    onDelete = { onDelete(row.spec.id) },
                )
            }
        }
    }
}

@Composable
private fun ModelCard(row: ModelRow, importing: Boolean, onImport: () -> Unit, onDelete: () -> Unit) {
    val spec = row.spec
    val (title, purpose) = describe(spec.id)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(FotogramiaColors.Surface, RoundedCornerShape(FotogramiaShapes.cornerMedium))
            .padding(FotogramiaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            val (label, color) = status(row, importing)
            Text(label, style = MaterialTheme.typography.labelMedium, color = color)
        }
        Text(purpose, style = MaterialTheme.typography.bodyMedium, color = FotogramiaColors.TextSecondary)
        Text(
            "${spec.version} · ${megabytes(spec.bytes)} · ${spec.license}",
            style = MaterialTheme.typography.bodySmall,
            color = FotogramiaColors.TextSecondary,
        )
        Text(
            "SHA-256 ${spec.sha256.take(16)}…",
            style = MaterialTheme.typography.bodySmall,
            color = FotogramiaColors.TextSecondary,
        )
        if (ModelsViewModel.isImportable(spec)) {
            Row(horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
                if (row.state == ModelState.Imported) {
                    OutlinedButton(onClick = onDelete, enabled = !importing) { Text("Quitar") }
                } else {
                    OutlinedButton(onClick = onImport, enabled = !importing) { Text("Importar ${spec.file}") }
                }
            }
        }
    }
}

private fun status(row: ModelRow, importing: Boolean): Pair<String, Color> = when {
    importing -> "Verificando…" to FotogramiaColors.TextSecondary
    row.verifying -> "Verificando…" to FotogramiaColors.TextSecondary
    else -> when (val state = row.state) {
        is ModelState.Bundled -> when (state.verified) {
            true -> "Incluido" to FotogramiaColors.Positive
            false -> "Alterado" to FotogramiaColors.Negative
            null -> "Sin verificar" to FotogramiaColors.TextSecondary
        }
        ModelState.Imported -> "Importado" to FotogramiaColors.Positive
        ModelState.Missing -> "No instalado" to FotogramiaColors.TextSecondary
    }
}

private fun describe(id: String): Pair<String, String> = when (id) {
    ModelIds.WHISPER_BASE -> "Subtítulos" to "Transcribe la voz del video a texto."
    ModelIds.WHISPER_SMALL -> "Subtítulos de mayor calidad" to
        "Opcional. Más preciso y más lento; se importa desde un archivo."
    ModelIds.SILERO_VAD -> "Detección de voz" to "Evita texto inventado en la música y los silencios."
    ModelIds.SELFIE_SEGMENTER -> "Fondo" to "Separa a la persona del fondo."
    ModelIds.SELFIE_SEGMENTER_LANDSCAPE -> "Fondo en video horizontal" to "Separa a la persona del fondo en tomas horizontales."
    ModelIds.BLAZE_FACE_FULL_RANGE -> "Reencuadre" to "Ubica las caras para encuadrar al cambiar de formato."
    ModelIds.REAL_ESRGAN_X4 -> "Superresolución" to "Multiplica por 4 la resolución de imágenes pequeñas."
    else -> id to ""
}

private fun megabytes(bytes: Long): String = String.format(Locale.forLanguageTag("es"), "%.1f MB", bytes / 1_000_000.0)
