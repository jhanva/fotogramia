package dev.fotogramia.engine.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ClipTimeTest {

    private val clip = Clip(
        id = "c1",
        mediaId = "m1",
        timelineStartUs = 2_000_000,
        sourceStartUs = 500_000,
        sourceDurationUs = 4_000_000,
        speed = 2.0,
    )

    @Test
    fun `la velocidad acorta la duracion en la timeline`() {
        assertThat(clip.timelineDurationUs).isEqualTo(2_000_000)
        assertThat(clip.timelineEndUs).isEqualTo(4_000_000)
    }

    @Test
    fun `mapea tiempo de proyecto a tiempo de clip y de fuente`() {
        assertThat(clip.toClipTime(3_000_000)).isEqualTo(1_000_000)
        assertThat(clip.toSourceTime(3_000_000)).isEqualTo(2_500_000)
        assertThat(clip.toSourceTime(clip.timelineStartUs)).isEqualTo(clip.sourceStartUs)
    }

    @Test
    fun `el intervalo del clip es semiabierto`() {
        assertThat(clip.containsProjectTime(2_000_000)).isTrue()
        assertThat(clip.containsProjectTime(3_999_999)).isTrue()
        assertThat(clip.containsProjectTime(4_000_000)).isFalse()
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rechaza velocidad cero`() {
        clip.copy(speed = 0.0)
    }

    @Test
    fun `duracion del cuadro con frecuencia fraccionaria`() {
        assertThat(Canvas(1920, 1080, 30000, 1001).frameDurationUs).isEqualTo(33_366)
        assertThat(Canvas(1080, 1920, 30, 1).frameDurationUs).isEqualTo(33_333)
    }
}
