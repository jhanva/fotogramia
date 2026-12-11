package dev.fotogramia.feature.projects

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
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
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.core.storage.ProjectSummary
import dev.fotogramia.core.storage.TemplateSummary
import dev.fotogramia.engine.model.CanvasPreset
import dev.fotogramia.engine.model.Cover
import java.util.Locale
import java.text.DateFormat
import java.util.Date

@Composable
fun ProjectsRoute(
    thumbnails: ThumbnailCache,
    onOpenProject: (String) -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenModels: () -> Unit,
    viewModel: ProjectsViewModel = hiltViewModel(),
) {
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
        thumbnails = thumbnails,
        onOpen = onOpenProject,
        onOpenDiagnostics = onOpenDiagnostics,
        onOpenModels = onOpenModels,
        onCreate = viewModel::create,
        onRename = viewModel::rename,
        onDuplicate = viewModel::duplicate,
        onDelete = viewModel::delete,
        onUseTemplate = viewModel::createFromTemplate,
        onDeleteTemplate = viewModel::deleteTemplate,
        onMessageShown = viewModel::consumeMessage,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsScreen(
    state: ProjectsUiState,
    thumbnails: ThumbnailCache,
    onOpen: (String) -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenModels: () -> Unit,
    onCreate: (String, CanvasPreset) -> Unit,
    onRename: (String, String) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onUseTemplate: (String) -> Unit,
    onDeleteTemplate: (String) -> Unit,
    onMessageShown: () -> Unit,
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<ProjectSummary?>(null) }
    var deleting by remember { mutableStateOf<ProjectSummary?>(null) }
    var deletingTemplate by remember { mutableStateOf<TemplateSummary?>(null) }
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
                actions = {
                    TextButton(onClick = onOpenModels) { Text("Modelos") }
                    TextButton(onClick = onOpenDiagnostics) { Text("Dispositivo") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = FotogramiaColors.Background),
            )
        },
        bottomBar = {
            Button(
                onClick = { creating = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(FotogramiaSpacing.lg)
                    .height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = FotogramiaColors.Accent, contentColor = FotogramiaColors.OnAccent),
            ) {
                Icon(FotogramiaIcons.Add, contentDescription = null)
                Spacer(Modifier.width(FotogramiaSpacing.sm))
                Text("Nuevo proyecto", style = MaterialTheme.typography.titleSmall)
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (!state.loading) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(FotogramiaSpacing.lg, FotogramiaSpacing.sm, FotogramiaSpacing.lg, FotogramiaSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm),
            ) {
                item(key = "inicio") {
                    StartSection(onPick = { preset -> onCreate(state.suggestedName, preset) })
                }
                if (state.templates.isNotEmpty()) {
                    item(key = "plantillas") {
                        TemplateSection(state.templates, onUse = onUseTemplate, onDelete = { deletingTemplate = it })
                    }
                }
                if (state.projects.isEmpty()) {
                    item(key = "vacio") { EmptyState() }
                } else {
                    item(key = "recientes") {
                        Text(
                            "Recientes",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = FotogramiaSpacing.md, bottom = FotogramiaSpacing.xs),
                        )
                    }
                }
                items(state.projects, key = { it.id }) { project ->
                    ProjectRow(
                        project = project,
                        thumbnails = thumbnails,
                        onOpen = { if (project.damaged) deleting = project else onOpen(project.id) },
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
            text = {
                Text(
                    if (project.damaged) {
                        "Este proyecto está dañado y no se puede abrir. Eliminarlo borra su carpeta; los videos y fotos originales no se borran."
                    } else {
                        "Se eliminará \"${project.name}\". Los videos y fotos originales no se borran."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    onDelete(project.id)
                }) { Text("Eliminar", color = FotogramiaColors.Negative) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
    deletingTemplate?.let { template ->
        AlertDialog(
            onDismissRequest = { deletingTemplate = null },
            title = { Text("Eliminar plantilla") },
            text = { Text("Se eliminará la plantilla \"${template.name}\". Los proyectos creados con ella no cambian.") },
            confirmButton = {
                TextButton(onClick = {
                    deletingTemplate = null
                    onDeleteTemplate(template.id)
                }) { Text("Eliminar", color = FotogramiaColors.Negative) }
            },
            dismissButton = { TextButton(onClick = { deletingTemplate = null }) { Text("Cancelar") } },
        )
    }
}

/** Plantillas guardadas (ADR-0019): tocar una crea un proyecto nuevo con su estructura y lo abre. */
@Composable
private fun TemplateSection(templates: List<TemplateSummary>, onUse: (String) -> Unit, onDelete: (TemplateSummary) -> Unit) {
    Column(Modifier.padding(top = FotogramiaSpacing.md), verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
        Text("Plantillas", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
            templates.forEach { template ->
                Row(
                    Modifier
                        .background(FotogramiaColors.Surface, RoundedCornerShape(FotogramiaShapes.cornerMedium))
                        .clickable { onUse(template.id) }
                        .padding(start = FotogramiaSpacing.md, top = FotogramiaSpacing.xs, bottom = FotogramiaSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(template.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val texts = if (template.textClipCount == 1) "1 texto" else "${template.textClipCount} textos"
                        Text(
                            "${template.canvasWidth}×${template.canvasHeight} · $texts",
                            style = MaterialTheme.typography.bodySmall,
                            color = FotogramiaColors.TextSecondary,
                        )
                    }
                    IconButton(onClick = { onDelete(template) }) {
                        Icon(FotogramiaIcons.Delete, contentDescription = "Eliminar plantilla ${template.name}", tint = FotogramiaColors.TextSecondary)
                    }
                }
            }
        }
    }
}

/** Accesos directos por formato: crean el proyecto con el nombre propuesto y lo abren. */
@Composable
private fun StartSection(onPick: (CanvasPreset) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
        Text("Empezar un proyecto", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
            CanvasPreset.entries.filter { it.featured }.forEach { preset ->
                FormatCard(preset, Modifier.weight(1f)) { onPick(preset) }
            }
        }
    }
}

@Composable
private fun FormatCard(preset: CanvasPreset, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(FotogramiaShapes.cornerMedium))
            .background(FotogramiaColors.Surface)
            .clickable(onClick = onClick)
            .padding(vertical = FotogramiaSpacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            AspectOutline(preset.width.toFloat() / preset.height, 28.dp)
        }
        Spacer(Modifier.height(FotogramiaSpacing.sm))
        Text(preset.label, style = MaterialTheme.typography.titleSmall)
        Text(presetName(preset), style = MaterialTheme.typography.bodySmall, color = FotogramiaColors.TextSecondary)
    }
}

private fun presetName(preset: CanvasPreset): String = when (preset) {
    CanvasPreset.VERTICAL -> "Vertical"
    CanvasPreset.HORIZONTAL -> "Horizontal"
    CanvasPreset.SQUARE -> "Cuadrado"
    CanvasPreset.PORTRAIT -> "Retrato"
    CanvasPreset.CLASSIC -> "Clásico"
    CanvasPreset.CINEMA -> "Cine"
}

/** Rectángulo con la proporción del lienzo, inscrito en un cuadrado de lado [box]. */
@Composable
private fun AspectOutline(ratio: Float, box: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier
            .then(if (ratio >= 1f) Modifier.width(box) else Modifier.size(width = box * ratio, height = box))
            .aspectRatio(ratio)
            .border(1.5.dp, FotogramiaColors.Accent, RoundedCornerShape(FotogramiaShapes.cornerSmall)),
    )
}

@Composable
private fun EmptyState() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = FotogramiaSpacing.xl, horizontal = FotogramiaSpacing.sm),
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
    thumbnails: ThumbnailCache,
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
            .padding(FotogramiaSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverThumbnail(project, thumbnails)
        Spacer(Modifier.width(FotogramiaSpacing.md))
        Column(Modifier.weight(1f)) {
            Text(project.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (project.damaged) {
                Text("No se puede abrir. Toca para eliminarlo.", style = MaterialTheme.typography.bodySmall, color = FotogramiaColors.Negative)
                return@Column
            }
            Text(
                "${project.canvasWidth}×${project.canvasHeight} · ${formatFps(project.frameRate)} fps",
                style = MaterialTheme.typography.bodySmall,
                color = FotogramiaColors.TextSecondary,
            )
            val clips = if (project.clipCount == 1) "1 clip" else "${project.clipCount} clips"
            val modified = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(project.modifiedAtMs))
            Text(
                "${TimeFormat.duration(project.durationUs)} · $clips · $modified",
                style = MaterialTheme.typography.bodySmall,
                color = FotogramiaColors.TextSecondary,
            )
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(FotogramiaIcons.More, contentDescription = "Opciones de ${project.name}") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (!project.damaged) {
                    DropdownMenuItem(text = { Text("Renombrar") }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text("Duplicar") }, onClick = { menu = false; onDuplicate() })
                }
                DropdownMenuItem(text = { Text("Eliminar") }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

private val CoverWidth = 88.dp
private val CoverHeight = 64.dp

/** Primer cuadro del proyecto; si no tiene clips, la silueta del formato. */
@Composable
private fun CoverThumbnail(project: ProjectSummary, thumbnails: ThumbnailCache) {
    val heightPx = with(LocalDensity.current) { CoverHeight.roundToPx() }
    val cover: Cover? = project.cover
    val bitmap by produceState(cover?.let { thumbnails.peek(it.media, it.sourceTimeUs, heightPx) }, cover, heightPx) {
        if (cover != null && value == null) value = thumbnails.frame(cover.media, cover.sourceTimeUs, heightPx)
    }
    Box(
        Modifier
            .size(CoverWidth, CoverHeight)
            .clip(RoundedCornerShape(FotogramiaShapes.cornerSmall))
            .background(FotogramiaColors.SurfaceRaised),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (project.damaged || project.canvasWidth <= 0 || project.canvasHeight <= 0) {
            Icon(FotogramiaIcons.Warning, contentDescription = null, tint = FotogramiaColors.Negative)
        } else if (image != null) {
            Image(image.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            AspectOutline(project.canvasWidth.toFloat() / project.canvasHeight, 36.dp)
        }
    }
}

private fun formatFps(fps: Double): String =
    if (fps % 1.0 == 0.0) fps.toInt().toString() else String.format(Locale.ROOT, "%.2f", fps)

@OptIn(ExperimentalLayoutApi::class)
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
                // Seis formatos no caben en una fila del diálogo: sin pasar a la siguiente, el último se aplastaba.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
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
