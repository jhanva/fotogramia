package dev.fotogramia.core.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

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

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(FotogramiaShapes.cornerExtraSmall),
    small = RoundedCornerShape(FotogramiaShapes.cornerSmall),
    medium = RoundedCornerShape(FotogramiaShapes.cornerMedium),
    large = RoundedCornerShape(FotogramiaShapes.cornerLarge),
    extraLarge = RoundedCornerShape(FotogramiaShapes.cornerExtraLarge),
)

/**
 * Tema de la app. Solo existe modo oscuro: es el estándar de las herramientas de edición. El
 * movimiento usa el esquema expresivo de Material 3 (muelles) en hojas, barras y transiciones.
 */
@Composable
fun FotogramiaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        shapes = shapes,
        typography = FotogramiaTypography,
        content = content,
    )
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
