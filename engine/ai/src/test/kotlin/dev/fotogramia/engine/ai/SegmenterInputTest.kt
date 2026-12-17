package dev.fotogramia.engine.ai

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SegmenterInputTest {

    @Test
    fun convierteIgualQueElCalculoPorCanal() {
        // Todos los niveles en cada canal, con un alfa que debe ignorarse.
        val rgba = ByteArray(256 * 4) { i -> if (i % 4 == 3) 0x7F else ((i / 4 + i % 4 * 85) and 0xFF).toByte() }
        val rgb = FloatArray(256 * 3)
        rgbaToUnitRgb(rgba, rgb)
        for (p in 0 until 256) {
            for (c in 0 until 3) {
                val expected = (rgba[p * 4 + c].toInt() and 0xFF) / 255f
                assertThat(rgb[p * 3 + c]).isEqualTo(expected)
            }
        }
    }
}
