package dev.fotogramia.engine.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.fotogramia.engine.model.TextFont
import dev.fotogramia.engine.rendering.SystemTypefaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Las familias de texto deben ser distintas aunque el fabricante sustituya las genéricas por la
 * fuente del sistema (caso medido en un Galaxy S23 Ultra).
 */
@RunWith(AndroidJUnit4::class)
class TextFontTest {

    private fun width(typeface: Typeface, text: String) =
        Paint().apply { this.typeface = typeface; textSize = 100f }.measureText(text)

    private fun regular(font: TextFont) = SystemTypefaces.resolve(font, bold = false, italic = false)

    @Test
    fun lasFamiliasSeDistinguen() {
        val sample = SAMPLE
        val sans = width(regular(TextFont.SANS), sample)
        assertNotEquals(sans, width(regular(TextFont.SERIF), sample), 0.5f)
        assertNotEquals(sans, width(regular(TextFont.MONO), sample), 0.5f)
        assertNotEquals(sans, width(regular(TextFont.CONDENSED), sample), 0.5f)
    }

    @Test
    fun laMonoTieneAnchoFijo() {
        val mono = regular(TextFont.MONO)
        assertEquals(width(mono, "iiii"), width(mono, "MMMM"), 0.5f)
    }

    /** Píxeles con tinta al dibujar [text]: la negrita los aumenta aunque el avance no cambie. */
    private fun ink(typeface: Typeface, text: String = SAMPLE): Int = render(typeface, text).count { Color.alpha(it) > 128 }

    private fun render(typeface: Typeface, text: String = SAMPLE): IntArray {
        val bitmap = Bitmap.createBitmap(1200, 160, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawText(text, 10f, 120f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.typeface = typeface; textSize = 100f })
        return IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
    }

    private companion object {
        const val SAMPLE = "Fase 2 Hamburgo"
    }

    @Test
    fun laNegritaEngruesaElTrazo() {
        for (font in TextFont.entries) {
            val normal = ink(regular(font))
            val bold = ink(SystemTypefaces.resolve(font, bold = true, italic = false))
            assert(bold > normal * 1.1) { "$font: negrita $bold no supera a normal $normal" }
        }
    }

    @Test
    fun laCursivaCambiaElDibujo() {
        for (font in TextFont.entries) {
            val normal = render(regular(font))
            val italic = render(SystemTypefaces.resolve(font, bold = false, italic = true))
            assert(!normal.contentEquals(italic)) { "$font: la cursiva se dibuja igual que la normal" }
        }
    }
}
