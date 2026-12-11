package dev.fotogramia.core.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val colorScheme = darkColorScheme(
    // Se fijan todos los roles que usa Material 3: los que quedan sin fijar traen los grises
    // violáceos del tema base, ajenos a la identidad (lo detectó la regresión visual, Fase 5 E).
    primary = FotogramiaColors.Accent,
    onPrimary = FotogramiaColors.OnAccent,
    primaryContainer = FotogramiaColors.AccentContainer,
    onPrimaryContainer = FotogramiaColors.TextPrimary,
    secondary = FotogramiaColors.Accent,
    onSecondary = FotogramiaColors.OnAccent,
    secondaryContainer = FotogramiaColors.AccentContainer,
    onSecondaryContainer = FotogramiaColors.TextPrimary,
    tertiary = FotogramiaColors.Accent,
    onTertiary = FotogramiaColors.OnAccent,
    tertiaryContainer = FotogramiaColors.AccentContainer,
    onTertiaryContainer = FotogramiaColors.TextPrimary,
    background = FotogramiaColors.Background,
    onBackground = FotogramiaColors.TextPrimary,
    surface = FotogramiaColors.Surface,
    onSurface = FotogramiaColors.TextPrimary,
    surfaceVariant = FotogramiaColors.SurfaceRaised,
    onSurfaceVariant = FotogramiaColors.TextSecondary,
    surfaceTint = FotogramiaColors.Accent,
    surfaceBright = FotogramiaColors.SurfaceHigh,
    surfaceDim = FotogramiaColors.Background,
    surfaceContainerLowest = FotogramiaColors.Background,
    surfaceContainerLow = FotogramiaColors.Surface,
    surfaceContainer = FotogramiaColors.Surface,
    surfaceContainerHigh = FotogramiaColors.SurfaceRaised,
    surfaceContainerHighest = FotogramiaColors.SurfaceHigh,
    inverseSurface = FotogramiaColors.TextPrimary,
    inverseOnSurface = FotogramiaColors.Background,
    inversePrimary = FotogramiaColors.OnAccent,
    outline = FotogramiaColors.Outline,
    outlineVariant = FotogramiaColors.Outline,
    error = FotogramiaColors.Negative,
    onError = FotogramiaColors.OnAccent,
    errorContainer = FotogramiaColors.SurfaceRaised,
    onErrorContainer = FotogramiaColors.Negative,
    scrim = Color.Black,
)

private val typography = Typography(
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.4.sp),
)

private val shapes = Shapes(
    small = RoundedCornerShape(FotogramiaShapes.cornerSmall),
    medium = RoundedCornerShape(FotogramiaShapes.cornerMedium),
)

/** Tema de la app. Solo existe modo oscuro: es el estándar de las herramientas de edición. */
@Composable
fun FotogramiaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colorScheme, typography = typography, shapes = shapes, content = content)
}

/**
 * Raíz de todas las pantallas: tema más una Surface que fija el color de fondo y el color de
 * contenido del texto. La usan la actividad y las pruebas de UI, para que se vean igual.
 */
@Composable
fun FotogramiaRoot(content: @Composable () -> Unit) {
    FotogramiaTheme {
        Surface(color = MaterialTheme.colorScheme.background, content = content)
    }
}
