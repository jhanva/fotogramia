package dev.fotogramia.feature.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaIcons
import dev.fotogramia.core.designsystem.FotogramiaSpacing

/** Novedades del rediseño (ADR-0023): qué se movió y qué se siente distinto, sin funciones nuevas. */
private val CHANGES = listOf(
    Triple(FotogramiaIcons.Settings, "Ajustes aparte", "Modelos, equipo y licencias pasan a Ajustes, arriba a la derecha en Inicio."),
    Triple(FotogramiaIcons.Export, "Exportar más claro", "Formatos primero; resolución, códec y calidad en Ajustes avanzados."),
    Triple(FotogramiaIcons.Layers, "Más espacio para editar", "Arrastra el divisor para ver todas las pistas. Los paneles ya no achican la vista previa."),
    Triple(FotogramiaIcons.Split, "Línea de tiempo precisa", "Los bordes encajan con una vibración y al recortar ves la duración."),
    Triple(FotogramiaIcons.Effects, "Ajustes finos", "Toca a un lado de un deslizador para un paso fino; doble toque para restablecer."),
)

/** Hoja "Qué cambió", una vez tras actualizar a esta versión. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsNewSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FotogramiaColors.Surface,
    ) {
        WhatsNewContent(onDismiss)
    }
}

@Composable
internal fun WhatsNewContent(onDismiss: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = FotogramiaSpacing.lg).padding(bottom = FotogramiaSpacing.lg)) {
        Text("Qué cambió", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Text(
            "Fotogramia tiene un diseño nuevo. Todo sigue funcionando igual y sin conexión.",
            style = MaterialTheme.typography.bodyMedium,
            color = FotogramiaColors.TextSecondary,
            modifier = Modifier.padding(top = FotogramiaSpacing.xs),
        )
        Spacer(Modifier.height(FotogramiaSpacing.md))
        Column(verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.md)) {
            CHANGES.forEach { (icon, title, body) -> ChangeRow(icon, title, body) }
        }
        Spacer(Modifier.height(FotogramiaSpacing.lg))
        Button(
            onClick = onDismiss,
            colors = ButtonDefaults.buttonColors(containerColor = FotogramiaColors.Accent, contentColor = FotogramiaColors.OnAccent),
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) { Text("Entendido") }
    }
}

@Composable
private fun ChangeRow(icon: ImageVector, title: String, body: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = FotogramiaColors.Accent, modifier = Modifier.padding(top = 2.dp).size(22.dp))
        Spacer(Modifier.width(FotogramiaSpacing.md))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodySmall, color = FotogramiaColors.TextSecondary)
        }
    }
}
