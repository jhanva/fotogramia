package dev.fotogramia.feature.projects

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fotogramia.core.designsystem.AspectOutline
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaIcons
import dev.fotogramia.core.designsystem.FotogramiaShapes
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.core.designsystem.TimeFormat
import dev.fotogramia.core.designsystem.UxMemory
import dev.fotogramia.core.designsystem.rememberUxMemory
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.core.storage.ProjectSummary
import dev.fotogramia.core.storage.TemplateSummary
import dev.fotogramia.engine.model.CanvasPreset
import dev.fotogramia.engine.model.Cover
import java.util.Locale

@Composable
fun ProjectsRoute(
    thumbnails: ThumbnailCache,
    onOpenProject: (String) -> Unit,
    onOpenSettings: () -> Unit,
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
        onOpenSettings = onOpenSettings,
        onCreate = viewModel::create,
        onRename = viewModel::rename,
        onDuplicate = viewModel::duplicate,
        onDelete = viewModel::delete,
        onUseTemplate = viewModel::createFromTemplate,
        onDeleteTemplate = viewModel::deleteTemplate,
        onMessageShown = viewModel::consumeMessage,
    )
    // "Qué cambió": una vez, solo si la app se actualizó (en una instalación nueva no hay nada que comparar).
    val context = LocalContext.current
    val ux = rememberUxMemory()
    var whatsNew by remember { mutableStateOf(ux.shouldShowWhatsNew(UxMemory.WHATS_NEW_VERSION, UxMemory.wasUpdated(context))) }
    if (whatsNew) {
        WhatsNewSheet(onDismiss = {
            ux.markWhatsNewSeen(UxMemory.WHATS_NEW_VERSION)
            whatsNew = false
        })
    }
}

/**
 * Inicio (ADR-0023, Fase 6 B). Una sola puerta de entrada: los formatos crean el proyecto y lo
 * abren; "Más formatos" permite elegir nombre y los formatos menos comunes. Las plantillas van en
 * una fila y los recientes, que son el contenido principal, en una cuadrícula con su portada. Lo
 * técnico (modelos, capacidades, licencias) vive en Ajustes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsScreen(
    state: ProjectsUiState,
    thumbnails: ThumbnailCache,
    onOpen: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onCreate: (String, CanvasPreset) -> Unit,
    onRename: (String, String) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onUseTemplate: (String) -> Unit,
    onDeleteTemplate: (String) -> Unit,
    onMessageShown: () -> Unit,
    nowMs: () -> Long = System::currentTimeMillis,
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
                title = { Text("Proyectos", style = MaterialTheme.typography.headlineSmall) },
                actions = {
                    IconButton(onClick = onOpenSettings) { Icon(FotogramiaIcons.Settings, contentDescription = "Ajustes") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = FotogramiaColors.Background),
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (!state.loading) {
            val now = remember(state) { nowMs() }
            // Con letra grande dos columnas cortan los nombres: los recientes pasan a una sola.
            val largeText = LocalDensity.current.fontScale > LARGE_TEXT_SCALE
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (largeText) 1 else 2),
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(FotogramiaSpacing.lg, FotogramiaSpacing.xs, FotogramiaSpacing.lg, FotogramiaSpacing.xl),
                horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.md),
                verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.md),
            ) {
                fullWidth("inicio") {
                    StartSection(largeText, onPick = { preset -> onCreate(state.suggestedName, preset) }, onMore = { creating = true })
                }
                if (state.templates.isNotEmpty()) {
                    fullWidth("plantillas") {
                        TemplateSection(state.templates, onUse = onUseTemplate, onDelete = { deletingTemplate = it })
                    }
                }
                if (state.projects.isEmpty()) {
                    fullWidth("vacio") { EmptyState() }
                } else {
                    fullWidth("recientes") { SectionTitle("Recientes", Modifier.padding(top = FotogramiaSpacing.sm)) }
                    items(state.projects, key = { it.id }) { project ->
                        ProjectCard(
                            project = project,
                            thumbnails = thumbnails,
                            nowMs = now,
                            wide = largeText,
                            onOpen = { if (project.damaged) deleting = project else onOpen(project.id) },
                            onRename = { renaming = project },
                            onDuplicate = { onDuplicate(project.id) },
                            onDelete = { deleting = project },
                        )
                    }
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

private const val LARGE_TEXT_SCALE = 1.3f

private fun LazyGridScope.fullWidth(key: String, content: @Composable () -> Unit) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = modifier)
}

/** Formatos destacados: cada tarjeta crea el proyecto con el nombre propuesto y lo abre. */
@Composable
private fun StartSection(largeText: Boolean, onPick: (CanvasPreset) -> Unit, onMore: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("Nuevo proyecto", Modifier.weight(1f))
            TextButton(onClick = onMore) { Text("Más formatos") }
        }
        // Cuatro por fila; con letra grande, dos filas de dos para que los nombres quepan.
        CanvasPreset.entries.filter { it.featured }.chunked(if (largeText) 2 else 4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
                row.forEach { preset -> FormatCard(preset, Modifier.weight(1f)) { onPick(preset) } }
            }
        }
    }
}

@Composable
private fun FormatCard(preset: CanvasPreset, modifier: Modifier, onClick: () -> Unit) {
    val name = presetName(preset)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(FotogramiaShapes.cornerLarge))
            .background(FotogramiaColors.SurfaceRaised)
            .clickable(onClickLabel = "Crear proyecto $name", role = Role.Button, onClick = onClick)
            .padding(vertical = FotogramiaSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // La silueta ocupa una caja fija: se lee la proporción sin leer el texto.
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            AspectOutline(preset.width.toFloat() / preset.height, 44.dp, FotogramiaColors.Accent)
        }
        Spacer(Modifier.height(FotogramiaSpacing.md))
        Text(preset.label, style = MaterialTheme.typography.titleSmall)
        Text(name, style = MaterialTheme.typography.bodySmall, color = FotogramiaColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

/** Plantillas guardadas (ADR-0019): tocar una crea un proyecto nuevo con su estructura y lo abre. */
@Composable
private fun TemplateSection(templates: List<TemplateSummary>, onUse: (String) -> Unit, onDelete: (TemplateSummary) -> Unit) {
    Column(Modifier.padding(top = FotogramiaSpacing.sm), verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
        SectionTitle("Plantillas")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
            templates.forEach { template ->
                Row(
                    Modifier
                        .width(220.dp)
                        .clip(RoundedCornerShape(FotogramiaShapes.cornerLarge))
                        .background(FotogramiaColors.SurfaceRaised)
                        .clickable(onClickLabel = "Usar plantilla", onClick = { onUse(template.id) })
                        .padding(start = FotogramiaSpacing.md, top = FotogramiaSpacing.sm, bottom = FotogramiaSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                        AspectOutline(template.canvasWidth.toFloat() / template.canvasHeight.coerceAtLeast(1), 28.dp, FotogramiaColors.TextSecondary)
                    }
                    Spacer(Modifier.width(FotogramiaSpacing.md))
                    Column(Modifier.weight(1f)) {
                        Text(template.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val texts = if (template.textClipCount == 1) "1 texto" else "${template.textClipCount} textos"
                        Text(
                            "${shortResolution(template.canvasWidth, template.canvasHeight)} · $texts",
                            style = MaterialTheme.typography.bodySmall,
                            color = FotogramiaColors.TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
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

/** Bienvenida cuando no hay proyectos: las cuatro proporciones y una frase. */
@Composable
private fun EmptyState() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = FotogramiaSpacing.xl * 2, start = FotogramiaSpacing.lg, end = FotogramiaSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.clearAndSetSemantics {},
            horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.md),
            verticalAlignment = Alignment.Bottom,
        ) {
            AspectOutline(9f / 16f, 56.dp, FotogramiaColors.Accent)
            AspectOutline(4f / 5f, 48.dp, FotogramiaColors.Outline)
            AspectOutline(1f, 40.dp, FotogramiaColors.Outline)
            AspectOutline(16f / 9f, 48.dp, FotogramiaColors.Outline)
        }
        Spacer(Modifier.height(FotogramiaSpacing.xl))
        Text("Aún no hay proyectos", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(FotogramiaSpacing.sm))
        Text(
            "Elige un formato para empezar. Todo se procesa en el teléfono, sin conexión.",
            style = MaterialTheme.typography.bodyMedium,
            color = FotogramiaColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ProjectCard(
    project: ProjectSummary,
    thumbnails: ThumbnailCache,
    nowMs: Long,
    wide: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Column(
        Modifier
            .clip(RoundedCornerShape(FotogramiaShapes.cornerLarge))
            .background(FotogramiaColors.Surface)
            .clickable(onClickLabel = if (project.damaged) "Eliminar" else "Abrir", onClick = onOpen),
    ) {
        Box {
            CoverThumbnail(project, thumbnails, if (wide) 16f / 9f else 1f)
            if (!project.damaged) {
                Text(
                    TimeFormat.duration(project.durationUs),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(FotogramiaSpacing.sm)
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(FotogramiaShapes.cornerExtraSmall))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Row(Modifier.padding(start = FotogramiaSpacing.md, top = FotogramiaSpacing.xs), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(top = FotogramiaSpacing.sm, bottom = FotogramiaSpacing.md)) {
                Text(project.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (project.damaged) {
                    Text("No se puede abrir. Toca para eliminarlo.", style = MaterialTheme.typography.bodySmall, color = FotogramiaColors.Negative)
                } else {
                    val clips = if (project.clipCount == 1) "1 clip" else "${project.clipCount} clips"
                    Text(
                        listOfNotNull(
                            shortResolution(project.canvasWidth, project.canvasHeight),
                            // 30 cuadros/s es lo habitual: solo se menciona la frecuencia si es otra.
                            formatFps(project.frameRate).takeIf { project.frameRate != 30.0 }?.let { "$it fps" },
                            clips,
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = FotogramiaColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        RelativeDate.format(project.modifiedAtMs, nowMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = FotogramiaColors.TextSecondary,
                        maxLines = 1,
                    )
                }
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
}

/**
 * Portada (cuadrada en la cuadrícula, ancha en una columna): el primer cuadro del proyecto; si no
 * tiene clips, la silueta del formato.
 */
@Composable
private fun CoverThumbnail(project: ProjectSummary, thumbnails: ThumbnailCache, ratio: Float) {
    val sizePx = with(LocalDensity.current) { CoverSize.roundToPx() }
    val cover: Cover? = project.cover
    val bitmap by produceState(cover?.let { thumbnails.peek(it.media, it.sourceTimeUs, sizePx) }, cover, sizePx) {
        if (cover != null && value == null) value = thumbnails.frame(cover.media, cover.sourceTimeUs, sizePx)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .background(FotogramiaColors.SurfaceRaised),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (project.damaged || project.canvasWidth <= 0 || project.canvasHeight <= 0) {
            Icon(FotogramiaIcons.Warning, contentDescription = null, tint = FotogramiaColors.Negative, modifier = Modifier.size(32.dp))
        } else if (image != null) {
            Image(image.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            AspectOutline(project.canvasWidth.toFloat() / project.canvasHeight, 48.dp, FotogramiaColors.Outline)
        }
    }
}

/** Alto de la miniatura pedida a la caché: el ancho de una columna en un teléfono típico. */
private val CoverSize = 180.dp

/** "1080p" para los lienzos habituales (lado corto); el tamaño completo para los demás. */
internal fun shortResolution(width: Int, height: Int): String {
    val short = minOf(width, height)
    return if (short in STANDARD_SHORT_SIDES) "${short}p" else "$width×$height"
}

private val STANDARD_SHORT_SIDES = setOf(480, 720, 1080, 1440, 2160)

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
                        FilterChip(selected = option == preset, onClick = { preset = option }, label = { Text("${option.label} ${presetName(option)}") })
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
