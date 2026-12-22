package dev.fotogramia.feature.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.fotogramia.core.designsystem.FotogramiaColors
import dev.fotogramia.core.designsystem.FotogramiaSpacing
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Karaoke
import dev.fotogramia.engine.model.KaraokeStyle
import dev.fotogramia.engine.model.PersonMatte
import dev.fotogramia.engine.model.PersonMatteMode
import dev.fotogramia.engine.model.SubtitleBuilder
import dev.fotogramia.engine.model.SubtitleStyle
import dev.fotogramia.engine.model.SubtitleStyles
import dev.fotogramia.engine.model.TextAlignment
import dev.fotogramia.engine.model.TextFont
import dev.fotogramia.engine.model.TextSpec
import kotlin.math.roundToInt

/** Idiomas que se ofrecen para transcribir; whisper reconoce más con "Automático". */
private val LANGUAGES = listOf("auto" to "Automático", "es" to "Español", "en" to "Inglés", "pt" to "Portugués")

/** Alto máximo del panel de IA: la vista previa animada y los ajustes caben sin tapar el visor del todo. */
private val AI_PANEL_MAX_HEIGHT = 300.dp

private enum class SubtitleTarget(val label: String) { TEXT("Texto"), STROKE("Contorno"), BOX("Fondo") }

private enum class HighlightTarget(val label: String) { COLOR("Color"), BOX("Caja"), SIZE("Tamaño") }

/**
 * Funciones de IA del proyecto (ADR-0022): subtítulos automáticos o karaoke con vista previa
 * animada y ajustes de estilo, exportación a SRT o VTT y reencuadre vertical que sigue las caras.
 * Todo corre en el teléfono.
 *
 * Con [canRestyleSubtitles] el mismo estilo se aplica a los subtítulos que ya hay sin transcribir de
 * nuevo ([onRestyleSubtitles]): el texto y el tiempo de cada palabra se conservan.
 */
@Composable
fun AiPanel(
    canExportSubtitles: Boolean,
    canRestyleSubtitles: Boolean,
    onSubtitles: (language: String, style: SubtitleStyle) -> Unit,
    onRestyleSubtitles: (style: SubtitleStyle) -> Unit,
    onExportSubtitles: (vtt: Boolean) -> Unit,
    onReframe: () -> Unit,
    onClose: () -> Unit,
) {
    var language by rememberSaveable { mutableStateOf("auto") }
    var style by rememberSaveable(stateSaver = SubtitleStyleSaver) { mutableStateOf(SubtitleStyles.all.first()) }
    var target by rememberSaveable { mutableStateOf(SubtitleTarget.TEXT) }
    var highlight by rememberSaveable { mutableStateOf(HighlightTarget.COLOR) }
    val text = style.text
    fun editText(change: (TextSpec) -> TextSpec) {
        style = style.custom().copy(text = change(style.text))
    }
    Panel("Inteligencia artificial", onClose, maxHeight = AI_PANEL_MAX_HEIGHT) {
        SectionLabel("Subtítulos automáticos")
        Row(Modifier.fillMaxWidth().padding(start = FotogramiaSpacing.lg), verticalAlignment = Alignment.Top) {
            SubtitlePreview(style, Modifier.height(168.dp))
            Column(Modifier.weight(1f)) {
                SectionLabel("Plantillas verticales")
                ChipRow { SubtitleStyles.all.forEach { template -> Chip(template.name, style.id == template.id) { style = template } } }
                SectionLabel("Resaltado")
                ChipRow {
                    Chip("Normales", style.karaoke == KaraokeStyle.NONE) { style = style.custom().copy(karaoke = KaraokeStyle.NONE) }
                    Chip("Palabra a palabra", style.karaoke == KaraokeStyle.WORD) { style = style.custom().copy(karaoke = KaraokeStyle.WORD) }
                    Chip("Relleno", style.karaoke == KaraokeStyle.FILL) { style = style.custom().copy(karaoke = KaraokeStyle.FILL) }
                }
                SectionLabel("Idioma")
                ChipRow { LANGUAGES.forEach { (code, name) -> Chip(name, language == code) { language = code } } }
            }
        }
        if (style.isKaraoke) {
            SectionLabel("Palabra activa")
            CategoryGroup(HighlightTarget.entries, highlight, { it.label }) { highlight = it }
            when (highlight) {
                HighlightTarget.COLOR -> SwatchRow(style.highlightColor) { style = style.custom().copy(highlightColor = it) }
                HighlightTarget.BOX -> SwatchRow(style.highlightBackground, none = true) { style = style.custom().copy(highlightBackground = it) }
                HighlightTarget.SIZE -> ValueSlider(
                    "Tamaño",
                    style.highlightScale,
                    Karaoke.MIN_SCALE..Karaoke.MAX_SCALE,
                    { "${(it * 100).roundToInt()} %" },
                    neutral = 1f,
                ) { style = style.custom().copy(highlightScale = it) }
            }
        }
        SectionLabel("Texto")
        CategoryGroup(SubtitleTarget.entries, target, { it.label }) { target = it }
        when (target) {
            SubtitleTarget.TEXT -> SwatchRow(text.color) { color -> editText { it.copy(color = color) } }
            SubtitleTarget.STROKE -> {
                SwatchRow(if (text.strokeWidth > 0f) text.strokeColor else 0, none = true) { color ->
                    editText {
                        if (color == 0) it.copy(strokeWidth = 0f) else it.copy(strokeColor = color, strokeWidth = it.strokeWidth.takeIf { w -> w > 0f } ?: 0.1f)
                    }
                }
                if (text.strokeWidth > 0f) {
                    ValueSlider("Grosor", text.strokeWidth, 0.02f..0.3f, { "${(it * 100).roundToInt()} %" }) { width -> editText { it.copy(strokeWidth = width) } }
                }
            }
            SubtitleTarget.BOX -> SwatchRow(text.backgroundColor, none = true) { color -> editText { it.copy(backgroundColor = color) } }
        }
        ChipRow {
            Chip("Sombra", text.shadow) { editText { it.copy(shadow = !it.shadow) } }
            Chip("Negrita", text.bold) { editText { it.copy(bold = !it.bold) } }
            Chip("Cursiva", text.italic) { editText { it.copy(italic = !it.italic) } }
        }
        ValueSlider("Tamaño", text.sizeFraction, 0.025f..0.12f, { "${(it * 1000).roundToInt() / 10f}" }) { size -> editText { it.copy(sizeFraction = size) } }
        ValueSlider(
            "Posición",
            style.offsetY,
            -SubtitleStyle.MAX_OFFSET..SubtitleStyle.MAX_OFFSET,
            { "${((0.5f + it) * 100).roundToInt()} %" },
        ) { style = style.custom().copy(offsetY = it) }
        SectionLabel("Líneas")
        ChipRow { (1..SubtitleStyle.MAX_LINES).forEach { n -> Chip(if (n == 1) "1 línea" else "$n líneas", style.maxLines == n) { style = style.custom().copy(maxLines = n) } } }
        SectionLabel("Palabras por línea")
        ChipRow {
            Chip("Automático", style.maxWordsPerLine == 0) { style = style.custom().copy(maxWordsPerLine = 0) }
            (1..SubtitleBuilder.MAX_WORDS_PER_LINE).forEach { n -> Chip("$n", style.maxWordsPerLine == n) { style = style.custom().copy(maxWordsPerLine = n) } }
        }
        ChipRow {
            Chip("Generar subtítulos", false) { onSubtitles(language, style) }
            if (canRestyleSubtitles) Chip("Aplicar a los existentes", false) { onRestyleSubtitles(style) }
            if (canExportSubtitles) {
                Chip("Exportar SRT", false) { onExportSubtitles(false) }
                Chip("Exportar VTT", false) { onExportSubtitles(true) }
            }
        }
        Hint("Con un clip seleccionado se transcribe ese clip; si no, la pista principal.")
        if (canRestyleSubtitles) {
            Hint("Aplicar a los existentes cambia el estilo, la posición y las líneas sin volver a transcribir: el texto y el tiempo de cada palabra se conservan.")
        }
        SectionLabel("Reencuadre")
        ChipRow { Chip("Vertical 9:16 siguiendo caras", false, onReframe) }
        Hint("Cambia el lienzo a 9:16 y mueve cada clip para mantener la cara en el centro.")
    }
}

/** El estilo tras un ajuste a mano: deja de ser la plantilla que era. */
private fun SubtitleStyle.custom(): SubtitleStyle =
    if (id == SubtitleStyle.DEFAULT.id) this else copy(id = SubtitleStyle.DEFAULT.id, name = SubtitleStyle.DEFAULT.name)

/** Guarda el estilo elegido al girar la pantalla o cambiar de panel. */
private val SubtitleStyleSaver: Saver<SubtitleStyle, Any> = listSaver(
    save = { s ->
        listOf(
            s.id, s.name, s.text.font.name, s.text.bold, s.text.italic, s.text.sizeFraction, s.text.color, s.text.align.name,
            s.text.strokeColor, s.text.strokeWidth, s.text.backgroundColor, s.text.shadow, s.offsetY, s.karaoke.name,
            s.highlightColor, s.highlightBackground, s.highlightScale, s.maxLines, s.maxWordsPerLine, s.maxLineChars,
        )
    },
    restore = { v ->
        SubtitleStyle(
            id = v[0] as String,
            name = v[1] as String,
            text = TextSpec(
                content = "",
                font = TextFont.valueOf(v[2] as String),
                bold = v[3] as Boolean,
                italic = v[4] as Boolean,
                sizeFraction = v[5] as Float,
                color = v[6] as Int,
                align = TextAlignment.valueOf(v[7] as String),
                strokeColor = v[8] as Int,
                strokeWidth = v[9] as Float,
                backgroundColor = v[10] as Int,
                shadow = v[11] as Boolean,
            ),
            offsetY = v[12] as Float,
            karaoke = KaraokeStyle.valueOf(v[13] as String),
            highlightColor = v[14] as Int,
            highlightBackground = v[15] as Int,
            highlightScale = v[16] as Float,
            maxLines = v[17] as Int,
            maxWordsPerLine = v[18] as Int,
            maxLineChars = v[19] as Int,
        )
    },
)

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
