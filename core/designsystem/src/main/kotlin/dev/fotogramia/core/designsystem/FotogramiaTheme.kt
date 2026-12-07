package dev.fotogramia.core.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val colorScheme = darkColorScheme(
    primary = FotogramiaColors.Accent,
    onPrimary = FotogramiaColors.OnAccent,
    background = FotogramiaColors.Background,
    onBackground = FotogramiaColors.TextPrimary,
    surface = FotogramiaColors.Surface,
    onSurface = FotogramiaColors.TextPrimary,
    surfaceVariant = FotogramiaColors.SurfaceRaised,
    onSurfaceVariant = FotogramiaColors.TextSecondary,
    outline = FotogramiaColors.Outline,
    error = FotogramiaColors.Negative,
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
