package dev.fotogramia.engine.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FaceReframeTest {

    private val vertical = Canvas(1080, 1920)

    @Test
    fun `un video horizontal se amplia hasta cubrir el lienzo vertical`() {
        val (scale, covered) = FaceReframe.coverScale(1920, 1080, vertical)
        // Ajustado ocupa todo el ancho y 0.316 del alto: hay que ampliar 3.16 veces.
        assertThat(scale).isWithin(1e-3f).of((16f / 9f) * (16f / 9f))
        assertThat(covered).isWithin(1e-3f).of(scale)
    }

    @Test
    fun `una cara quieta a la derecha da un desplazamiento constante hacia la izquierda`() {
        val clip = Clip("c", "m", 0, 0, 2_000_000)
        val samples = FaceReframe.sampleTimes(clip).map { FaceSample(it, 0.7f) }
        val transform = FaceReframe.transformFor(clip, 1920, 1080, vertical, samples)
        assertThat(transform.offsetX.isAnimated).isFalse()
        val covered = FaceReframe.coverScale(1920, 1080, vertical).second
        assertThat(transform.offsetX.constant).isWithin(1e-3f).of(-0.2f * covered)
    }

    @Test
    fun `el desplazamiento no deja ver bordes y respeta el volteo`() {
        val clip = Clip("c", "m", 0, 0, 1_000_000, transform = ClipTransform(flipHorizontal = true))
        val samples = listOf(FaceSample(0, 0.0f), FaceSample(500_000, 0.0f))
        val transform = FaceReframe.transformFor(clip, 1920, 1080, vertical, samples)
        val covered = FaceReframe.coverScale(1920, 1080, vertical).second
        // Volteado, la cara de la izquierda queda a la derecha: desplazamiento negativo al límite.
        assertThat(transform.offsetX.constant).isWithin(1e-3f).of(-(covered - 1f) / 2f)
        assertThat(transform.flipHorizontal).isTrue()
    }

    @Test
    fun `la zona muerta ignora temblores y los huecos usan la ultima cara`() {
        val path = FaceReframe.smooth(
            listOf(FaceSample(0, 0.5f), FaceSample(1, 0.52f), FaceSample(2, null), FaceSample(3, 0.48f)),
        )
        assertThat(path.map { it.second }.distinct()).containsExactly(0.5f)
    }

    @Test
    fun `un cambio de lado anima el desplazamiento con pocos keyframes`() {
        val clip = Clip("c", "m", 0, 0, 4_000_000)
        val samples = FaceReframe.sampleTimes(clip).map { FaceSample(it, if (it < 2_000_000) 0.3f else 0.7f) }
        val transform = FaceReframe.transformFor(clip, 1920, 1080, vertical, samples)
        assertThat(transform.offsetX.isAnimated).isTrue()
        assertThat(transform.offsetX.keyframes.size).isLessThan(samples.size)
        assertThat(transform.offsetX.valueAt(0)).isGreaterThan(0f)
        assertThat(transform.offsetX.valueAt(3_999_999)).isLessThan(0f)
    }
}
