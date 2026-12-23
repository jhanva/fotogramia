package dev.fotogramia.core.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/** Rectángulo seguro dentro de un lienzo, en las unidades de [SafeZoneGuide.safeRect]. */
data class SafeRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/**
 * Guía de zonas seguras para video vertical: fracciones del cuadro que la interfaz de cada
 * plataforma puede tapar (perfil, descripción, botones). Es una ayuda de edición: se dibuja sobre
 * la vista previa y nunca forma parte del proyecto ni del export.
 *
 * Fuentes (consultadas el 2026-12-22):
 * - Reels: Meta Ads Guide, Instagram Reels, "14 % arriba, 35 % abajo y 6 % a cada lado".
 * - Shorts: YouTube Shorts Ads, "zonas rojas": arriba 10 %, abajo 25 % y derecha 10 %.
 * - TikTok: la ayuda oficial no publica márgenes numéricos (dependen de la longitud del texto y
 *   solo ofrece plantillas descargables); se usa el mayor margen de las dos guías anteriores en
 *   cada borde y se marca como no oficial ([official] es `false`).
 */
enum class SafeZoneGuide(
    val label: String,
    val top: Float,
    val bottom: Float,
    val left: Float,
    val right: Float,
    val official: Boolean,
    val source: String,
) {
    REELS("Reels", 0.14f, 0.35f, 0.06f, 0.06f, true, "Meta Ads Guide: Instagram Reels"),
    TIKTOK("TikTok", 0.14f, 0.35f, 0.06f, 0.10f, false, "Referencia propia: TikTok no publica márgenes; mayor margen de Meta y YouTube"),
    SHORTS("Shorts", 0.10f, 0.25f, 0f, 0.10f, true, "YouTube Shorts Ads: zonas rojas"),
    ;

    /** Área libre de interfaz para un cuadro de [width] x [height]. */
    fun safeRect(width: Float, height: Float): SafeRect =
        SafeRect(left * width, top * height, width - right * width, height - bottom * height)

    /** Márgenes en una línea, por ejemplo "arriba 14 % · abajo 35 % · izquierda 6 % · derecha 6 %". */
    fun marginsLine(): String {
        fun pct(v: Float) = "${Math.round(v * 100)} %"
        return "arriba ${pct(top)} · abajo ${pct(bottom)} · izquierda ${pct(left)} · derecha ${pct(right)}"
    }

    companion object {
        /** Siguiente guía al pulsar el control del editor: la lista en orden y luego ninguna (`null`). */
        fun cycle(current: SafeZoneGuide?): SafeZoneGuide? = when (current) {
            null -> entries.first()
            else -> entries.getOrNull(current.ordinal + 1)
        }
    }
}

/**
 * Dibuja [guide] sobre la vista previa: oscurece lo que la interfaz puede tapar y rodea el área
 * segura con una línea discontinua. No recibe toques, así que no estorba a los gestos del visor.
 */
@Composable
fun SafeZoneOverlay(guide: SafeZoneGuide, modifier: Modifier = Modifier) {
    val line = FotogramiaColors.Accent
    Canvas(modifier) {
        val safe = guide.safeRect(size.width, size.height)
        val shade = Color.Black.copy(alpha = 0.42f)
        drawRect(shade, Offset.Zero, Size(size.width, safe.top))
        drawRect(shade, Offset(0f, safe.bottom), Size(size.width, size.height - safe.bottom))
        drawRect(shade, Offset(0f, safe.top), Size(safe.left, safe.height))
        drawRect(shade, Offset(safe.right, safe.top), Size(size.width - safe.right, safe.height))
        drawRect(
            color = line,
            topLeft = Offset(safe.left, safe.top),
            size = Size(safe.width, safe.height),
            style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 6.dp.toPx()))),
        )
    }
}

/**
 * Control del visor que recorre las guías: ninguna, Reels, TikTok, Shorts y de nuevo ninguna. Con
 * una guía activa muestra su nombre (y "ref." si no es oficial) para que se sepa de dónde sale.
 */
@Composable
fun SafeZoneToggle(guide: SafeZoneGuide?, onChange: (SafeZoneGuide?) -> Unit, modifier: Modifier = Modifier) {
    val active = guide != null
    val description = if (guide == null) "Zonas seguras" else "Zonas seguras de ${guide.label}"
    Row(
        modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(RoundedCornerShape(FotogramiaShapes.cornerLarge))
            .clickable(role = Role.Button, onClickLabel = "Cambiar guía de zonas seguras") { onChange(SafeZoneGuide.cycle(guide)) }
            .semantics {
                contentDescription = description
                stateDescription = if (guide == null) "Desactivadas" else guide.marginsLine() + if (guide.official) "" else ", referencia no oficial"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (active) FotogramiaColors.Accent else FotogramiaColors.TextPrimary
        Box(
            Modifier.padding(start = 12.dp, end = if (active) 6.dp else 12.dp).size(24.dp).background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(20.dp)) {
                drawRect(
                    tint,
                    style = Stroke(1.5.dp.toPx()),
                )
                drawRect(
                    tint,
                    Offset(size.width * 0.25f, size.height * 0.2f),
                    Size(size.width * 0.5f, size.height * 0.45f),
                    style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))),
                )
            }
        }
        if (guide != null) {
            Text(
                guide.label + if (guide.official) "" else " ref.",
                style = MaterialTheme.typography.labelLarge,
                color = tint,
                modifier = Modifier.padding(end = 12.dp),
            )
        }
    }
}
