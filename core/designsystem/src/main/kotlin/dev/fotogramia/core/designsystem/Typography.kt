package dev.fotogramia.core.designsystem

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Inter 4.1 variable (SIL OFL 1.1, ADR-0023). Un solo archivo da todos los pesos a través del eje
 * de peso; se declaran los que usa la escala.
 */
val InterFamily = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { weight ->
        Font(R.font.inter_variable, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))
    },
)

/**
 * Cifras tabulares en toda la interfaz: los tiempos, duraciones y resoluciones no se mueven al
 * cambiar de valor durante la reproducción o el arrastre.
 */
const val TABULAR_FIGURES = "tnum"

private fun TextStyle.inter() = copy(fontFamily = InterFamily, fontFeatureSettings = TABULAR_FIGURES)

/**
 * Escala corta: título de pantalla (headlineSmall), título de sección (titleMedium), título de
 * panel (titleSmall), cuerpo (bodyMedium y bodySmall) y etiquetas (labelLarge a labelSmall).
 */
internal val FotogramiaTypography: Typography = Typography().run {
    Typography(
        displayLarge = displayLarge.inter(),
        displayMedium = displayMedium.inter(),
        displaySmall = displaySmall.inter(),
        headlineLarge = headlineLarge.inter(),
        headlineMedium = headlineMedium.inter(),
        headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp).inter(),
        titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold).inter(),
        titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold).inter(),
        titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold).inter(),
        bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp).inter(),
        bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp).inter(),
        bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp).inter(),
        labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium).inter(),
        labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium).inter(),
        labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp).inter(),
    )
}
