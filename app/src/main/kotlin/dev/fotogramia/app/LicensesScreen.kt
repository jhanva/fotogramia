package dev.fotogramia.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.core.designsystem.ScreenTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Ruta del texto de avisos de terceros dentro de los assets (Fase 5, bloque F). */
internal const val NOTICES_ASSET = "licenses/THIRD_PARTY_NOTICES.txt"

/**
 * Avisos y licencias de terceros que la app distribuye. MIT y BSD-3 piden incluir el aviso de
 * copyright y el texto en cada copia; Apache 2.0, el texto y los NOTICE. Se abre desde
 * Ajustes.
 */
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var paragraphs by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(Unit) {
        paragraphs = withContext(Dispatchers.IO) {
            context.assets.open(NOTICES_ASSET).bufferedReader().use { it.readText() }
        }.let(::noticeParagraphs)
    }
    Scaffold(
        containerColor = FotogramiaColors.Background,
        topBar = { ScreenTopBar("Licencias de terceros", onBack) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(FotogramiaSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(FotogramiaSpacing.sm),
        ) {
            itemsIndexed(paragraphs) { _, paragraph ->
                if (paragraph.startsWith("=== ")) {
                    Text(
                        paragraph.removePrefix("=== ").removeSuffix(" ==="),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                } else {
                    Text(paragraph, style = MaterialTheme.typography.bodySmall, color = FotogramiaColors.TextSecondary)
                }
            }
        }
    }
}

/** Separa el texto en párrafos por líneas en blanco, para mostrarlo en una lista perezosa. */
internal fun noticeParagraphs(text: String): List<String> =
    text.replace("\r\n", "\n").split(Regex("\n[ \t]*\n")).map { it.trimEnd() }.filter { it.isNotBlank() }
