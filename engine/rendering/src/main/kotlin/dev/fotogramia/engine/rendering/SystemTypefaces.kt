package dev.fotogramia.engine.rendering

import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.fonts.FontStyle
import android.graphics.fonts.SystemFonts
import android.util.Log
import dev.fotogramia.engine.model.TextFont
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Tipografías del sistema para los clips de texto, sin descargas.
 *
 * Algunos fabricantes reemplazan todas las familias genéricas por la fuente elegida en los
 * ajustes del teléfono: en un Galaxy S23 Ultra `Typeface.SERIF`, `MONOSPACE` y
 * `create("serif")` miden igual que la sans del sistema. Por eso las familias serif, mono y
 * estrecha se cargan desde sus archivos en `/system/fonts` cuando existen, y solo si faltan se
 * recurre a la familia genérica. La sans sigue la fuente del sistema a propósito.
 */
object SystemTypefaces {

    private const val TAG = "SystemTypefaces"
    private val cache = ConcurrentHashMap<Key, Typeface>()
    private val files: Map<String, File> by lazy {
        runCatching {
            SystemFonts.getAvailableFonts().mapNotNull { it.file }.associateBy { it.name }
        }.getOrElse {
            Log.w(TAG, "No se pudo listar las fuentes del sistema", it)
            emptyMap()
        }
    }

    private data class Key(val font: TextFont, val bold: Boolean, val italic: Boolean)

    fun resolve(font: TextFont, bold: Boolean, italic: Boolean): Typeface =
        cache.getOrPut(Key(font, bold, italic)) { build(font, bold, italic) }

    private fun build(font: TextFont, bold: Boolean, italic: Boolean): Typeface {
        val style = FontStyle(
            if (bold) FontStyle.FONT_WEIGHT_BOLD else FontStyle.FONT_WEIGHT_NORMAL,
            if (italic) FontStyle.FONT_SLANT_ITALIC else FontStyle.FONT_SLANT_UPRIGHT,
        )
        val fromFile = when (font) {
            TextFont.SANS -> null
            TextFont.SERIF -> {
                val name = when {
                    bold && italic -> "NotoSerif-BoldItalic.ttf"
                    bold -> "NotoSerif-Bold.ttf"
                    italic -> "NotoSerif-Italic.ttf"
                    else -> "NotoSerif-Regular.ttf"
                }
                fromFile(listOf(name, "NotoSerif-Regular.ttf"), style, variation = null)
            }
            TextFont.MONO -> fromFile(listOf("DroidSansMono.ttf", "CutiveMono.ttf"), style, variation = null)
            // Roboto variable admite el eje de ancho; en versiones sin ese eje queda la Roboto normal.
            TextFont.CONDENSED -> fromFile(
                listOf("Roboto-Regular.ttf", "RobotoStatic-Regular.ttf"),
                style,
                variation = "'wdth' 75, 'wght' ${style.weight}",
            )
        }
        return fromFile ?: generic(font, bold, italic)
    }

    /**
     * Familia con un único archivo. Si el estilo pedido no está en el archivo, el motor de texto
     * sintetiza negrita o cursiva a partir del estilo declarado en el constructor.
     */
    private fun fromFile(names: List<String>, style: FontStyle, variation: String?): Typeface? {
        val file = names.firstNotNullOfOrNull { files[it] } ?: return null
        return runCatching {
            val font = Font.Builder(file).apply {
                if (variation != null) setFontVariationSettings(variation)
                // Se declara el estilo real del archivo para que el motor sepa cuándo sintetizar.
                // Con ejes variables el peso ya sale de la variación.
                val weight = when {
                    variation != null -> style.weight
                    file.name.contains("Bold") -> FontStyle.FONT_WEIGHT_BOLD
                    else -> FontStyle.FONT_WEIGHT_NORMAL
                }
                setWeight(weight)
                setSlant(if (file.name.contains("Italic")) FontStyle.FONT_SLANT_ITALIC else FontStyle.FONT_SLANT_UPRIGHT)
            }.build()
            Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build())
                .setSystemFallback("sans-serif")
                .setStyle(style)
                .build()
        }.onFailure { Log.w(TAG, "No se pudo cargar ${file.name}", it) }.getOrNull()
    }

    /**
     * Familia genérica pedida por nombre. En el S23 Ultra `create(SANS_SERIF, BOLD)` y la API de
     * peso con cursiva devuelven la regular sin cambios; `create("sans-serif", estilo)` sí aplica
     * negrita y cursiva.
     */
    private fun generic(font: TextFont, bold: Boolean, italic: Boolean): Typeface {
        val family = when (font) {
            TextFont.SANS -> "sans-serif"
            TextFont.SERIF -> "serif"
            TextFont.MONO -> "monospace"
            TextFont.CONDENSED -> "sans-serif-condensed"
        }
        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        return Typeface.create(family, style)
    }
}
