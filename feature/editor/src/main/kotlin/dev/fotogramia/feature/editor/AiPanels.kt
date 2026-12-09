package dev.fotogramia.feature.editor

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.KaraokeStyle
import dev.fotogramia.engine.model.PersonMatte
import dev.fotogramia.engine.model.PersonMatteMode
import kotlin.math.roundToInt

/** Idiomas que se ofrecen para transcribir; whisper reconoce más con "Automático". */
private val LANGUAGES = listOf("auto" to "Automático", "es" to "Español", "en" to "Inglés", "pt" to "Portugués")

/**
 * Funciones de IA del proyecto (ADR-0022): subtítulos automáticos o karaoke, exportación a SRT o
 * VTT y reencuadre vertical que sigue las caras. Todo corre en el teléfono.
 */
@Composable
fun AiPanel(
    canExportSubtitles: Boolean,
    onSubtitles: (language: String, karaoke: KaraokeStyle?) -> Unit,
    onExportSubtitles: (vtt: Boolean) -> Unit,
    onReframe: () -> Unit,
    onClose: () -> Unit,
) {
    var language by rememberSaveable { mutableStateOf("auto") }
    var style by rememberSaveable { mutableStateOf<String?>(null) }
    Panel("Inteligencia artificial", onClose) {
        SectionLabel("Subtítulos automáticos")
        ChipRow { LANGUAGES.forEach { (code, name) -> Chip(name, language == code) { language = code } } }
        ChipRow {
            Chip("Normales", style == null) { style = null }
            Chip("Karaoke por palabra", style == KaraokeStyle.WORD.name) { style = KaraokeStyle.WORD.name }
            Chip("Karaoke relleno", style == KaraokeStyle.FILL.name) { style = KaraokeStyle.FILL.name }
        }
        ChipRow {
            Chip("Generar subtítulos", false) { onSubtitles(language, style?.let { KaraokeStyle.valueOf(it) }) }
            if (canExportSubtitles) {
                Chip("Exportar SRT", false) { onExportSubtitles(false) }
                Chip("Exportar VTT", false) { onExportSubtitles(true) }
            }
        }
        Hint("Con un clip seleccionado se transcribe ese clip; si no, la pista principal.")
        SectionLabel("Reencuadre")
        ChipRow { Chip("Vertical 9:16 siguiendo caras", false, onReframe) }
        Hint("Cambia el lienzo a 9:16 y mueve cada clip para mantener la cara en el centro.")
    }
}

/** Recorte de la persona de un clip de video: quitar o desenfocar el fondo (ADR-0022). */
@Composable
fun PersonPanel(clip: Clip, onCommit: (PersonMatte?) -> Unit, onClose: () -> Unit) {
    val person = clip.person
    Panel("Fondo con IA", onClose) {
        ChipRow {
            Chip("Ninguno", person == null) { onCommit(null) }
            Chip("Quitar fondo", person?.mode == PersonMatteMode.REMOVE) {
                onCommit((person ?: PersonMatte()).copy(mode = PersonMatteMode.REMOVE))
            }
            Chip("Desenfocar fondo", person?.mode == PersonMatteMode.BLUR) {
                onCommit((person ?: PersonMatte()).copy(mode = PersonMatteMode.BLUR))
            }
        }
        if (person != null) {
            if (person.mode == PersonMatteMode.BLUR) {
                ValueSlider("Desenfoque", person.blur, 0.005f..PersonMatte.MAX_BLUR, { "${(it / PersonMatte.MAX_BLUR * 100).roundToInt()} %" }) {
                    onCommit(person.copy(blur = it))
                }
            }
            ValueSlider("Borde", person.softness, 0f..1f, { "${(it * 100).roundToInt()} %" }) { onCommit(person.copy(softness = it)) }
            Hint(
                if (person.mode == PersonMatteMode.REMOVE) {
                    "El fondo queda transparente: se ve la pista de abajo o el fondo del lienzo."
                } else {
                    "La persona queda nítida y el resto se desenfoca."
                },
            )
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = FotogramiaColors.TextSecondary,
        modifier = Modifier.padding(horizontal = FotogramiaSpacing.lg, vertical = FotogramiaSpacing.xs),
    )
}
