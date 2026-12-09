package dev.fotogramia.engine.ai

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class VisionMathTest {

    @Test
    fun `las anclas cubren la rejilla de 48 por 48`() {
        val a = BlazeFaceDecoder.anchors
        assertThat(a.size).isEqualTo(BlazeFaceDecoder.ANCHORS * 2)
        assertThat(a[0]).isWithin(1e-6f).of(0.5f / 48)
        assertThat(a[a.size - 1]).isWithin(1e-6f).of(47.5f / 48)
    }

    @Test
    fun `decodifica la caja del ancla con puntuacion alta y suprime el solape`() {
        val regressors = FloatArray(BlazeFaceDecoder.ANCHORS * BlazeFaceDecoder.COORDS)
        val scores = FloatArray(BlazeFaceDecoder.ANCHORS) { -10f }
        val anchor = 24 * 48 + 24
        regressors[anchor * 16] = 9.6f // desplaza 0.05 a la derecha
        regressors[anchor * 16 + 2] = 38.4f // ancho 0.2
        regressors[anchor * 16 + 3] = 38.4f
        scores[anchor] = 4f
        // Una vecina casi igual con menos puntuación debe desaparecer.
        regressors[(anchor + 1) * 16 + 2] = 38.4f
        regressors[(anchor + 1) * 16 + 3] = 38.4f
        scores[anchor + 1] = 2f
        val faces = BlazeFaceDecoder.decode(regressors, scores)
        assertThat(faces).hasSize(1)
        assertThat(faces[0].centerX).isWithin(1e-4f).of(24.5f / 48 + 0.05f)
        assertThat(faces[0].width).isWithin(1e-4f).of(0.2f)
    }

    @Test
    fun `quita las bandas de una imagen horizontal`() {
        // 1920x1080 ajustada a 192: ocupa todo el ancho y 0.5625 del alto, centrada.
        val face = Face(0.5f, 0.5f + 0.5625f / 4, 0.1f, 0.1f, 1f)
        val mapped = BlazeFaceDecoder.unletterbox(face, 1920, 1080)
        assertThat(mapped.centerX).isWithin(1e-4f).of(0.5f)
        assertThat(mapped.centerY).isWithin(1e-4f).of(0.75f)
        assertThat(mapped.height).isWithin(1e-4f).of(0.1f / 0.5625f)
    }

    @Test
    fun `las teselas cubren la imagen sin huecos ni repeticiones`() {
        val width = 300
        val height = 130
        val covered = Array(height) { IntArray(width) }
        val tiles = Tiling.plan(width, height, 128, 8)
        tiles.forEach { t ->
            assertThat(t.keepX - t.x).isEqualTo(8)
            for (y in t.keepY until t.keepY + t.keepHeight) for (x in t.keepX until t.keepX + t.keepWidth) covered[y][x]++
        }
        assertThat(covered.all { row -> row.all { it == 1 } }).isTrue()
        assertThat(tiles).hasSize(3 * 2)
    }
}
