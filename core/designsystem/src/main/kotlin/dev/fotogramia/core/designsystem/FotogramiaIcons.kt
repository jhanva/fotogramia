package dev.fotogramia.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Iconos propios de trazo simple sobre una cuadrícula de 24. Se dibujan aquí para no depender del
 * paquete de iconos extendido. El color lo aplica `Icon` mediante su tinte.
 */
object FotogramiaIcons {
    val Play = filled("play") { moveTo(8f, 5f); lineTo(19f, 12f); lineTo(8f, 19f); close() }
    val Pause = filled("pause") {
        moveTo(7f, 5f); lineTo(10f, 5f); lineTo(10f, 19f); lineTo(7f, 19f); close()
        moveTo(14f, 5f); lineTo(17f, 5f); lineTo(17f, 19f); lineTo(14f, 19f); close()
    }
    val Back = stroked("back") { moveTo(15f, 5f); lineTo(8f, 12f); lineTo(15f, 19f) }
    val Close = stroked("close") { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) }
    val More = filled("more") {
        circle(12f, 5.5f, 1.8f); circle(12f, 12f, 1.8f); circle(12f, 18.5f, 1.8f)
    }
    val Undo = stroked("undo") {
        moveTo(9f, 5f); lineTo(5f, 9f); lineTo(9f, 13f)
        moveTo(5f, 9f); lineTo(14f, 9f)
        arcTo(5f, 5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 14f, y1 = 19f)
        lineTo(10f, 19f)
    }
    val Redo = stroked("redo") {
        moveTo(15f, 5f); lineTo(19f, 9f); lineTo(15f, 13f)
        moveTo(19f, 9f); lineTo(10f, 9f)
        arcTo(5f, 5f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 10f, y1 = 19f)
        lineTo(14f, 19f)
    }
    val Split = stroked("split") {
        moveTo(12f, 3f); lineTo(12f, 21f)
        moveTo(3f, 8f); lineTo(9f, 8f); lineTo(9f, 16f); lineTo(3f, 16f)
        moveTo(21f, 8f); lineTo(15f, 8f); lineTo(15f, 16f); lineTo(21f, 16f)
    }
    val Delete = stroked("delete") {
        moveTo(4f, 7f); lineTo(20f, 7f)
        moveTo(9f, 7f); lineTo(9f, 4f); lineTo(15f, 4f); lineTo(15f, 7f)
        moveTo(6f, 7f); lineTo(7f, 20f); lineTo(17f, 20f); lineTo(18f, 7f)
        moveTo(10f, 11f); lineTo(10f, 16f); moveTo(14f, 11f); lineTo(14f, 16f)
    }
    val Duplicate = stroked("duplicate") {
        moveTo(8f, 8f); lineTo(20f, 8f); lineTo(20f, 20f); lineTo(8f, 20f); close()
        moveTo(16f, 4f); lineTo(4f, 4f); lineTo(4f, 16f)
    }
    val Join = stroked("join") {
        moveTo(3f, 8f); lineTo(10f, 8f); lineTo(10f, 16f); lineTo(3f, 16f)
        moveTo(21f, 8f); lineTo(14f, 8f); lineTo(14f, 16f); lineTo(21f, 16f)
        moveTo(8f, 12f); lineTo(16f, 12f)
    }
    val Export = stroked("export") {
        moveTo(12f, 15f); lineTo(12f, 4f); moveTo(7f, 9f); lineTo(12f, 4f); lineTo(17f, 9f)
        moveTo(5f, 14f); lineTo(5f, 20f); lineTo(19f, 20f); lineTo(19f, 14f)
    }
    val Media = stroked("media") {
        moveTo(3f, 5f); lineTo(21f, 5f); lineTo(21f, 19f); lineTo(3f, 19f); close()
        moveTo(3f, 16f); lineTo(9f, 11f); lineTo(13f, 15f); lineTo(16f, 12f); lineTo(21f, 16f)
    }
    val Warning = stroked("warning") {
        moveTo(12f, 3f); lineTo(22f, 20f); lineTo(2f, 20f); close()
        moveTo(12f, 9f); lineTo(12f, 14f); moveTo(12f, 17f); lineTo(12f, 17.2f)
    }
    val Volume = stroked("volume") {
        moveTo(4f, 9f); lineTo(8f, 9f); lineTo(13f, 5f); lineTo(13f, 19f); lineTo(8f, 15f); lineTo(4f, 15f); close()
        moveTo(16f, 9f); arcTo(4f, 4f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 16f, y1 = 15f)
    }
    /** Línea de volumen con puntos (ADR-0026). */
    val VolumeCurve = stroked("volume_curve") {
        moveTo(3f, 15f); lineTo(8f, 15f); lineTo(14f, 8f); lineTo(21f, 8f)
        circle(8f, 15f, 1.8f); circle(14f, 8f, 1.8f)
        moveTo(3f, 20f); lineTo(21f, 20f)
    }
    val Mute = stroked("mute") {
        moveTo(4f, 9f); lineTo(8f, 9f); lineTo(13f, 5f); lineTo(13f, 19f); lineTo(8f, 15f); lineTo(4f, 15f); close()
        moveTo(16f, 9f); lineTo(21f, 15f); moveTo(21f, 9f); lineTo(16f, 15f)
    }
    /** Cuadro de video arriba y forma de onda abajo, separados: separar el audio (ADR-0024). */
    val DetachAudio = stroked("detach_audio") {
        moveTo(4f, 3f); lineTo(20f, 3f); lineTo(20f, 10f); lineTo(4f, 10f); close()
        moveTo(3f, 18f); lineTo(6f, 18f); lineTo(8f, 14f); lineTo(11f, 22f); lineTo(14f, 15f)
        lineTo(16f, 20f); lineTo(18f, 18f); lineTo(21f, 18f)
    }

    /** Dos eslabones unidos: volver a sincronizar un clip anclado (ADR-0024). */
    val Link = stroked("link") {
        moveTo(10f, 14f); lineTo(14f, 10f)
        moveTo(9f, 8f); lineTo(11f, 6f)
        arcTo(5f, 5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 18f, y1 = 13f)
        lineTo(16f, 15f)
        moveTo(15f, 16f); lineTo(13f, 18f)
        arcTo(5f, 5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 6f, y1 = 11f)
        lineTo(8f, 9f)
    }

    val Transition = stroked("transition") {
        moveTo(3f, 6f); lineTo(11f, 6f); lineTo(11f, 18f); lineTo(3f, 18f); close()
        moveTo(13f, 6f); lineTo(21f, 6f); lineTo(21f, 18f); lineTo(13f, 18f); close()
        moveTo(9f, 12f); lineTo(15f, 12f)
    }
    val Check = stroked("check") { moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f) }
    val Fullscreen = stroked("fullscreen") {
        moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f); moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f)
        moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f); moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f)
    }
    val FullscreenExit = stroked("fullscreen_exit") {
        moveTo(9f, 4f); lineTo(9f, 9f); lineTo(4f, 9f); moveTo(15f, 4f); lineTo(15f, 9f); lineTo(20f, 9f)
        moveTo(20f, 15f); lineTo(15f, 15f); lineTo(15f, 20f); moveTo(9f, 20f); lineTo(9f, 15f); lineTo(4f, 15f)
    }
    val Video = stroked("video") {
        moveTo(3f, 7f); lineTo(15f, 7f); lineTo(15f, 17f); lineTo(3f, 17f); close()
        moveTo(15f, 11f); lineTo(21f, 7.5f); lineTo(21f, 16.5f); lineTo(15f, 13f)
    }

    val Text = stroked("text") {
        moveTo(5f, 6f); lineTo(19f, 6f); moveTo(12f, 6f); lineTo(12f, 19f); moveTo(9f, 19f); lineTo(15f, 19f)
    }
    val Music = stroked("music") {
        moveTo(9f, 17f); lineTo(9f, 5f); lineTo(19f, 3f); lineTo(19f, 15f)
        circle(6.5f, 17f, 2.5f)
        circle(16.5f, 15f, 2.5f)
    }
    val Layers = stroked("layers") {
        moveTo(12f, 3f); lineTo(21f, 8f); lineTo(12f, 13f); lineTo(3f, 8f); close()
        moveTo(3f, 12.5f); lineTo(12f, 17.5f); lineTo(21f, 12.5f)
    }
    val Transform = stroked("transform") {
        moveTo(6f, 6f); lineTo(18f, 6f); lineTo(18f, 18f); lineTo(6f, 18f); close()
        moveTo(3f, 3f); lineTo(6f, 6f); moveTo(21f, 3f); lineTo(18f, 6f); moveTo(21f, 21f); lineTo(18f, 18f); moveTo(3f, 21f); lineTo(6f, 18f)
    }
    val AspectRatio = stroked("aspect") {
        moveTo(3f, 6f); lineTo(21f, 6f); lineTo(21f, 18f); lineTo(3f, 18f); close()
        moveTo(7f, 13f); lineTo(7f, 10f); lineTo(10f, 10f); moveTo(17f, 11f); lineTo(17f, 14f); lineTo(14f, 14f)
    }
    val Background = stroked("background") {
        moveTo(3f, 3f); lineTo(21f, 3f); lineTo(21f, 21f); lineTo(3f, 21f); close()
        moveTo(8f, 8f); lineTo(16f, 8f); lineTo(16f, 16f); lineTo(8f, 16f); close()
    }
    val EyeOff = stroked("eye_off") {
        moveTo(2f, 12f); quadTo(12f, 3f, 22f, 12f); quadTo(12f, 21f, 2f, 12f); close()
        moveTo(4f, 4f); lineTo(20f, 20f)
    }
    val SplitScreen = stroked("split_screen") {
        moveTo(3f, 5f); lineTo(21f, 5f); lineTo(21f, 19f); lineTo(3f, 19f); close()
        moveTo(12f, 5f); lineTo(12f, 19f)
    }
    val Mask = stroked("mask") {
        moveTo(3f, 3f); lineTo(21f, 3f); lineTo(21f, 21f); lineTo(3f, 21f); close()
        circle(12f, 12f, 5f)
    }
    val Chroma = stroked("chroma") {
        moveTo(12f, 3f); quadTo(19f, 11f, 19f, 15f); quadTo(19f, 21f, 12f, 21f); quadTo(5f, 21f, 5f, 15f); quadTo(5f, 11f, 12f, 3f); close()
        moveTo(9f, 15f); quadTo(9f, 18f, 12f, 18f)
    }

    /** Velocímetro: arco y aguja. */
    val Speed = stroked("speed") {
        moveTo(4f, 17f); arcTo(8f, 8f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 20f, y1 = 17f)
        moveTo(12f, 15f); lineTo(16f, 9f)
    }

    /** Copo: tres ejes cruzados. */
    val Freeze = stroked("freeze") {
        moveTo(12f, 3f); lineTo(12f, 21f)
        moveTo(4.2f, 7.5f); lineTo(19.8f, 16.5f)
        moveTo(4.2f, 16.5f); lineTo(19.8f, 7.5f)
        moveTo(9.5f, 4.5f); lineTo(12f, 6.5f); lineTo(14.5f, 4.5f)
        moveTo(9.5f, 19.5f); lineTo(12f, 17.5f); lineTo(14.5f, 19.5f)
    }

    /** Flecha que vuelve hacia atrás. */
    val Reverse = stroked("reverse") {
        // Flecha horizontal hacia la izquierda sobre una línea de tiempo.
        moveTo(20f, 9f); lineTo(5f, 9f)
        moveTo(9f, 5f); lineTo(5f, 9f); lineTo(9f, 13f)
        moveTo(4f, 18f); lineTo(20f, 18f)
        moveTo(8f, 16f); lineTo(8f, 20f)
        moveTo(16f, 16f); lineTo(16f, 20f)
    }

    /** Destello de cuatro puntas con otro pequeño: efectos. */
    val Effects = stroked("effects") {
        moveTo(10f, 4f); quadTo(11f, 10f, 17f, 11f); quadTo(11f, 12f, 10f, 18f); quadTo(9f, 12f, 3f, 11f); quadTo(9f, 10f, 10f, 4f); close()
        moveTo(18f, 15f); lineTo(18f, 21f)
        moveTo(15f, 18f); lineTo(21f, 18f)
    }

    /** Tres faders verticales con sus mandos: mezclador. */
    val Mixer = stroked("mixer") {
        moveTo(6f, 4f); lineTo(6f, 20f)
        moveTo(12f, 4f); lineTo(12f, 20f)
        moveTo(18f, 4f); lineTo(18f, 20f)
        moveTo(4f, 14f); lineTo(8f, 14f)
        moveTo(10f, 8f); lineTo(14f, 8f)
        moveTo(16f, 16f); lineTo(20f, 16f)
    }

    /** Rombo con un más: añadir keyframe. */
    val KeyframeAdd = stroked("keyframe_add") {
        moveTo(12f, 3f); lineTo(21f, 12f); lineTo(12f, 21f); lineTo(3f, 12f); close()
        moveTo(12f, 8.5f); lineTo(12f, 15.5f)
        moveTo(8.5f, 12f); lineTo(15.5f, 12f)
    }

    /** Rombo con un menos: quitar keyframe. */
    val KeyframeRemove = stroked("keyframe_remove") {
        moveTo(12f, 3f); lineTo(21f, 12f); lineTo(12f, 21f); lineTo(3f, 12f); close()
        moveTo(8.5f, 12f); lineTo(15.5f, 12f)
    }

    /** Barra y flecha a la izquierda: keyframe anterior. */
    val KeyframePrevious = stroked("keyframe_previous") {
        moveTo(14f, 6f); lineTo(8f, 12f); lineTo(14f, 18f)
        moveTo(18f, 6f); lineTo(18f, 18f)
    }

    /** Flecha a la derecha y barra: keyframe siguiente. */
    val KeyframeNext = stroked("keyframe_next") {
        moveTo(10f, 6f); lineTo(16f, 12f); lineTo(10f, 18f)
        moveTo(6f, 6f); lineTo(6f, 18f)
    }

    /** Rectángulo con dos líneas de texto abajo: subtítulos. */
    val Subtitles = stroked("subtitles") {
        moveTo(4f, 5f); lineTo(20f, 5f); lineTo(20f, 19f); lineTo(4f, 19f); close()
        moveTo(7f, 12f); lineTo(13f, 12f); moveTo(15f, 12f); lineTo(17f, 12f)
        moveTo(7f, 15.5f); lineTo(10f, 15.5f); moveTo(12f, 15.5f); lineTo(17f, 15.5f)
    }

    /** Silueta de busto: recorte de persona. */
    val Person = stroked("person") {
        circle(12f, 8.5f, 3.5f)
        moveTo(5f, 20f); curveTo(5f, 15.5f, 8f, 13.5f, 12f, 13.5f); curveTo(16f, 13.5f, 19f, 15.5f, 19f, 20f)
    }

    /** Marco vertical con esquinas de enfoque: reencuadre. */
    val Reframe = stroked("reframe") {
        moveTo(8f, 3f); lineTo(5f, 3f); lineTo(5f, 6f)
        moveTo(16f, 3f); lineTo(19f, 3f); lineTo(19f, 6f)
        moveTo(8f, 21f); lineTo(5f, 21f); lineTo(5f, 18f)
        moveTo(16f, 21f); lineTo(19f, 21f); lineTo(19f, 18f)
        circle(12f, 12f, 2.5f)
    }

    /** Destellos: funciones de IA y mejora de imagen. */
    val Sparkle = stroked("sparkle") {
        moveTo(10f, 4f); lineTo(11.5f, 8.5f); lineTo(16f, 10f); lineTo(11.5f, 11.5f); lineTo(10f, 16f); lineTo(8.5f, 11.5f); lineTo(4f, 10f); lineTo(8.5f, 8.5f); close()
        moveTo(17f, 15f); lineTo(17f, 20f); moveTo(14.5f, 17.5f); lineTo(19.5f, 17.5f)
    }

    /** Ajustes: tres reguladores horizontales. */
    val Settings = stroked("settings") {
        // Cada línea se corta alrededor de su perilla para que no se vea a través del círculo.
        moveTo(4f, 7f); lineTo(7f, 7f); moveTo(11f, 7f); lineTo(20f, 7f); circle(9f, 7f, 2f)
        moveTo(4f, 12f); lineTo(13f, 12f); moveTo(17f, 12f); lineTo(20f, 12f); circle(15f, 12f, 2f)
        moveTo(4f, 17f); lineTo(6f, 17f); moveTo(10f, 17f); lineTo(20f, 17f); circle(8f, 17f, 2f)
    }

    val ChevronRight = stroked("chevron_right") { moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f) }

    /** Documento con líneas: licencias y textos legales. */
    val Document = stroked("document") {
        moveTo(7f, 3f); lineTo(14f, 3f); lineTo(19f, 8f); lineTo(19f, 21f); lineTo(7f, 21f); close()
        moveTo(14f, 3f); lineTo(14f, 8f); lineTo(19f, 8f)
        moveTo(10f, 13f); lineTo(16f, 13f); moveTo(10f, 17f); lineTo(16f, 17f)
    }

    val Info = stroked("info") {
        circle(12f, 12f, 9f)
        moveTo(12f, 11f); lineTo(12f, 16.5f); moveTo(12f, 7.75f); lineTo(12f, 8f)
    }

    /** Candado cerrado: pista bloqueada. */
    val Lock = stroked("lock") {
        moveTo(6f, 11f); lineTo(18f, 11f); lineTo(18f, 20f); lineTo(6f, 20f); close()
        moveTo(8.5f, 11f); lineTo(8.5f, 8f); arcTo(3.5f, 3.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 15.5f, y1 = 8f); lineTo(15.5f, 11f)
    }

    /** Candado abierto: pista desbloqueada. */
    val Unlock = stroked("unlock") {
        moveTo(6f, 11f); lineTo(18f, 11f); lineTo(18f, 20f); lineTo(6f, 20f); close()
        moveTo(8.5f, 11f); lineTo(8.5f, 8f); arcTo(3.5f, 3.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 15.5f, y1 = 8f)
    }

    val ArrowUp = stroked("arrow_up") { moveTo(12f, 19f); lineTo(12f, 5f); moveTo(6f, 11f); lineTo(12f, 5f); lineTo(18f, 11f) }

    val ArrowDown = stroked("arrow_down") { moveTo(12f, 5f); lineTo(12f, 19f); moveTo(6f, 13f); lineTo(12f, 19f); lineTo(18f, 13f) }

    val Edit = stroked("edit") {
        moveTo(5f, 19f); lineTo(5f, 15f); lineTo(15f, 5f); lineTo(19f, 9f); lineTo(9f, 19f); close()
        moveTo(13f, 7f); lineTo(17f, 11f)
    }

    val Add = stroked("add") { moveTo(12f, 5f); lineTo(12f, 19f); moveTo(5f, 12f); lineTo(19f, 12f) }

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = cx + r, y1 = cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = cx - r, y1 = cy)
        close()
    }

    private fun builder(name: String) = ImageVector.Builder(
        name = "Fotogramia.$name",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )

    private fun filled(name: String, block: PathBuilder.() -> Unit): ImageVector =
        builder(name).path(fill = SolidColor(Color.Black), pathBuilder = block).build()

    private fun stroked(name: String, block: PathBuilder.() -> Unit): ImageVector =
        builder(name).path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        ).build()
}
