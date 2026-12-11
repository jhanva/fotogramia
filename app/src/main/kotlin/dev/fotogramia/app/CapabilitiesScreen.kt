package dev.fotogramia.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.engine.export.DeviceCodecReport
import dev.fotogramia.engine.export.DeviceCodecs
import dev.fotogramia.engine.export.VideoCodecSupport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Diagnóstico de códecs (PoC 5 y 6): muestra qué puede importar y exportar este dispositivo.
 * Se abre desde la lista de proyectos.
 */
@Composable
fun CapabilitiesScreen(onOpenLicenses: () -> Unit) {
    var report by remember { mutableStateOf<DeviceCodecReport?>(null) }
    LaunchedEffect(Unit) {
        report = withContext(Dispatchers.Default) { DeviceCodecs.report() }
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentPadding = PaddingValues(FotogramiaSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm),
    ) {
        item {
            Text(stringResource(R.string.capabilities_title), style = MaterialTheme.typography.headlineSmall)
            Text(
                stringResource(R.string.capabilities_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onOpenLicenses, modifier = Modifier.padding(top = FotogramiaSpacing.sm)) {
                Text("Licencias de terceros")
            }
        }
        val current = report ?: return@LazyColumn
        section(R.string.encoders, current.encoders)
        section(R.string.decoders, current.decoders)
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(title: Int, codecs: List<VideoCodecSupport>) {
    item {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = FotogramiaSpacing.lg),
        )
        if (codecs.isEmpty()) Text(stringResource(R.string.none_found), style = MaterialTheme.typography.bodyMedium)
    }
    items(codecs, key = { it.codecName + it.mimeType }) { CodecRow(it) }
}

@Composable
private fun CodecRow(codec: VideoCodecSupport) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.medium)
            .padding(FotogramiaSpacing.md),
    ) {
        Text(codec.codecName, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm)) {
            Tag(codec.mimeType.removePrefix("video/"), true)
            Tag(stringResource(if (codec.hardwareAccelerated) R.string.hardware else R.string.software), codec.hardwareAccelerated)
            Tag("1080p60", codec.supports1080p60)
            Tag("4K30", codec.supports4k30)
            Tag("4K60", codec.supports4k60)
            if (codec.hdrEditing) Tag("HDR", true)
        }
    }
}

@Composable
private fun Tag(label: String, positive: Boolean) {
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        color = if (positive) FotogramiaColors.Positive else FotogramiaColors.TextSecondary,
    )
}
