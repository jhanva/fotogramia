package dev.fotogramia.feature.projects

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaIcons
import dev.fotogramia.core.designsystem.FotogramiaShapes
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.core.designsystem.TimeFormat
import dev.fotogramia.core.storage.ProjectSummary
import dev.fotogramia.engine.model.CanvasPreset
import java.text.DateFormat
import java.util.Date

@Composable
fun ProjectsRoute(onOpenProject: (String) -> Unit, onOpenDiagnostics: () -> Unit, viewModel: ProjectsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ProjectsEvent.Open -> onOpenProject(event.projectId)
            }
        }
    }
    ProjectsScreen(
        state = state,
        onOpen = onOpenProject,
        onOpenDiagnostics = onOpenDiagnostics,
        onCreate = viewModel::create,
        onRename = viewModel::rename,
        onDuplicate = viewModel::duplicate,
        onDelete = viewModel::delete,
        onMessageShown = viewModel::consumeMessage,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsScreen(
    state: ProjectsUiState,
    onOpen: (String) -> Unit,
    onOpenDiagnostics: () -> Unit,
    onCreate: (String, CanvasPreset) -> Unit,
    onRename: (String, String) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onMessageShown: () -> Unit,
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<ProjectSummary?>(null) }
    var deleting by remember { mutableStateOf<ProjectSummary?>(null) }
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
                title = { Text("Proyectos") },
                actions = { TextButton(onClick = onOpenDiagnostics) { Text("Dispositivo") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = FotogramiaColors.Background),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { creating = true },
                containerColor = FotogramiaColors.Accent,
                contentColor = FotogramiaColors.OnAccent,
                icon = { Icon(FotogramiaIcons.Add, contentDescription = null) },
                text = { Text("Nuevo proyecto") },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when {
            state.loading -> Unit
            state.projects.isEmpty() -> EmptyState(Modifier.padding(padding))
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(FotogramiaSpacing.lg, FotogramiaSpacing.sm, FotogramiaSpacing.lg, 96.dp),
                verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm),
            ) {
                items(state.projects, key = { it.id }) { project ->
                    ProjectRow(
                        project = project,
                        onOpen = { onOpen(project.id) },
                        onRename = { renaming = project },
                        onDuplicate = { onDuplicate(project.id) },
                        onDelete = { deleting = project },
                    )
                }
            }
        }
    }

    if (creating) {
        NewProjectDialog(
            suggestedName = state.suggestedName,
            onDismiss = { creating = false },
            onConfirm = { name, preset ->
                creating = false
                onCreate(name, preset)
            },
        )
    }
    renaming?.let { project ->
        RenameDialog(
            current = project.name,
            onDismiss = { renaming = null },
            onConfirm = { name ->
                renaming = null
                onRename(project.id, name)
            },
        )
    }
    deleting?.let { project ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Eliminar proyecto") },
            text = { Text("Se eliminará \"${project.name}\". Los videos y fotos originales no se borran.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    onDelete(project.id)
                }) { Text("Eliminar", color = FotogramiaColors.Negative) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun EmptyState(modifier: Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(FotogramiaSpacing.xl),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Aún no hay proyectos", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.size(FotogramiaSpacing.sm))
        Text(
            "Crea uno nuevo y añade videos o fotos de tu galería. Todo se procesa en el teléfono, sin conexión.",
            style = MaterialTheme.typography.bodyMedium,
            color = FotogramiaColors.TextSecondary,
        )
    }
}

@Composable
private fun ProjectRow(
    project: ProjectSummary,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(FotogramiaColors.Surface, RoundedCornerShape(FotogramiaShapes.cornerMedium))
            .clickable(onClick = onOpen)
            .padding(FotogramiaSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
            val ratio = project.canvasWidth.toFloat() / project.canvasHeight
            Box(
                Modifier
                    .then(if (ratio >= 1f) Modifier.width(56.dp) else Modifier.size(width = 56.dp * ratio, height = 56.dp))
                    .aspectRatio(ratio)
                    .border(1.5.dp, FotogramiaColors.Accent, RoundedCornerShape(FotogramiaShapes.cornerSmall)),
            )
        }
        Spacer(Modifier.width(FotogramiaSpacing.md))
        Column(Modifier.weight(1f)) {
            Text(project.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val clips = if (project.clipCount == 1) "1 clip" else "${project.clipCount} clips"
            Text(
                "${TimeFormat.duration(project.durationUs)} · $clips · ${project.canvasWidth}×${project.canvasHeight}",
                style = MaterialTheme.typography.bodySmall,
                color = FotogramiaColors.TextSecondary,
            )
            Text(
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(project.modifiedAtMs)),
                style = MaterialTheme.typography.bodySmall,
                color = FotogramiaColors.TextSecondary,
            )
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(FotogramiaIcons.More, contentDescription = "Opciones de ${project.name}") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Renombrar") }, onClick = { menu = false; onRename() })
                DropdownMenuItem(text = { Text("Duplicar") }, onClick = { menu = false; onDuplicate() })
                DropdownMenuItem(text = { Text("Eliminar") }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

@Composable
private fun NewProjectDialog(suggestedName: String, onDismiss: () -> Unit, onConfirm: (String, CanvasPreset) -> Unit) {
    var name by rememberSaveable { mutableStateOf(suggestedName) }
    var preset by rememberSaveable { mutableStateOf(CanvasPreset.VERTICAL) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nuevo proyecto") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.md)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nombre") }, singleLine = true)
                Text("Formato", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
                    CanvasPreset.entries.forEach { option ->
                        FilterChip(selected = option == preset, onClick = { preset = option }, label = { Text(option.label) })
                    }
                }
                Text("${preset.width}×${preset.height} · 30 fps", style = MaterialTheme.typography.bodySmall, color = FotogramiaColors.TextSecondary)
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(name, preset) }) { Text("Crear") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Renombrar") },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
