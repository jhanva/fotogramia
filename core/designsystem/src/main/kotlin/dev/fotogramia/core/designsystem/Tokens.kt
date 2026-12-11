package dev.fotogramia.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Tokens del sistema de diseño. La identidad es oscura y sobria, pensada para que el color del
 * video sea lo único llamativo en pantalla; el acento ámbar recuerda a la luz de un proyector.
 */
object FotogramiaColors {
    val Background = Color(0xFF0E0F11)
    val Surface = Color(0xFF17191C)
    val SurfaceRaised = Color(0xFF202327)
    val Outline = Color(0xFF34383E)
    val TextPrimary = Color(0xFFECEDEF)
    val TextSecondary = Color(0xFF9EA3AA)
    val Accent = Color(0xFFF2A93B)
    val OnAccent = Color(0xFF1B1203)

    /** Fondo de elementos elegidos (chips): ámbar oscuro, con el acento o texto claro encima. */
    val AccentContainer = Color(0xFF3D2E15)

    /** Superficie de diálogos y menús, un escalón sobre [SurfaceRaised]. */
    val SurfaceHigh = Color(0xFF25282C)
    val Positive = Color(0xFF5FC88F)
    val Negative = Color(0xFFE5675C)

    /** Colores de pista en la timeline. */
    val TrackVideo = Color(0xFF4C7DD9)
    val TrackAudio = Color(0xFF3FB59A)
    val TrackText = Color(0xFFC77DDB)
}

object FotogramiaSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
}

object FotogramiaShapes {
    val cornerSmall = 6.dp
    val cornerMedium = 10.dp
}
