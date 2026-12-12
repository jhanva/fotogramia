package dev.fotogramia.core.designsystem

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Contorno de un formato (ancho / alto = [ratio]) que cabe en un cuadrado de [box]: el dibujo con
 * que se reconocen los formatos en inicio y export.
 */
@Composable
fun AspectOutline(ratio: Float, box: Dp, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .then(if (ratio >= 1f) Modifier.width(box) else Modifier.size(width = box * ratio, height = box))
            .aspectRatio(ratio)
            .border(2.dp, color, RoundedCornerShape(FotogramiaShapes.cornerSmall)),
    )
}
