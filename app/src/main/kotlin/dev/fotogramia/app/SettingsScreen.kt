package dev.fotogramia.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaIcons
import dev.fotogramia.core.designsystem.FotogramiaShapes
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.core.designsystem.ScreenTopBar

/**
 * Ajustes (ADR-0023, Fase 6 B): reúne lo técnico que antes se enlazaba desde el inicio. Pocos
 * grupos en primer nivel; el detalle está un toque más abajo.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, onOpenModels: () -> Unit, onOpenDevice: () -> Unit, onOpenLicenses: () -> Unit) {
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    Scaffold(
        containerColor = FotogramiaColors.Background,
        topBar = { ScreenTopBar("Ajustes", onBack) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(FotogramiaSpacing.lg, FotogramiaSpacing.xs, FotogramiaSpacing.lg, FotogramiaSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.lg),
        ) {
            item {
                Group("Edición") {
                    Entry(FotogramiaIcons.Sparkle, "Modelos de IA", "Subtítulos, recorte de persona, caras y mejora de fotos", onOpenModels)
                    Entry(FotogramiaIcons.Video, "Capacidades del dispositivo", "Qué resoluciones y códecs puede exportar este teléfono", onOpenDevice)
                }
            }
            item {
                Group("Información") {
                    Entry(FotogramiaIcons.Document, "Licencias de terceros", "Componentes, modelos y fuente que incluye la app", onOpenLicenses)
                    Entry(FotogramiaIcons.Info, "Versión $version", "Sin conexión, sin cuenta y sin anuncios. Todo se procesa en el teléfono.", onClick = null)
                }
            }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = FotogramiaColors.TextSecondary,
            modifier = Modifier.padding(start = FotogramiaSpacing.xs).semantics { heading() },
        )
        Column(
            Modifier.clip(RoundedCornerShape(FotogramiaShapes.cornerLarge)),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) { content() }
    }
}

@Composable
private fun Entry(icon: ImageVector, title: String, subtitle: String, onClick: (() -> Unit)?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(FotogramiaColors.SurfaceRaised)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 64.dp)
            .padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.lg),
    ) {
        Icon(icon, contentDescription = null, tint = FotogramiaColors.TextPrimary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = FotogramiaColors.TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = FotogramiaColors.TextSecondary)
        }
        if (onClick != null) Icon(FotogramiaIcons.ChevronRight, contentDescription = null, tint = FotogramiaColors.TextSecondary)
    }
}
