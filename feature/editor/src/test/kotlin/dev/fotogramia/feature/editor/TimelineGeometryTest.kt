package dev.fotogramia.feature.editor

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.edit.MainTrack
import org.junit.Test

class TimelineGeometryTest {

    private val geometry = TimelineGeometry(widthPx = 1000f, pxPerSecond = 100f, positionUs = 5_000_000)
    private val video = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 10_000_000)
    private val image = MediaRef("i", "content://i", MediaKind.IMAGE, durationUs = 0)

    @Test
    fun `el cabezal está en el centro y la conversión es reversible`() {
        assertThat(geometry.xOf(5_000_000)).isEqualTo(500f)
        assertThat(geometry.xOf(6_000_000)).isEqualTo(600f)
        assertThat(geometry.timeAt(400f)).isEqualTo(4_000_000)
        assertThat(geometry.isVisible(0, 1_000_000)).isTrue()
        assertThat(geometry.isVisible(11_000_000, 12_000_000)).isFalse()
    }

    @Test
    fun `las miniaturas visibles cubren solo la parte en pantalla`() {
        val clip = Clip("a", "v", timelineStartUs = 0, sourceStartUs = 2_000_000, sourceDurationUs = 20_000_000)
        val tiles = geometry.tiles(clip, video.copy(durationUs = 30_000_000), tileWidthPx = 100f, marginPx = 0f)
        // El clip empieza en x = 0; caben diez miniaturas en 1000 px.
        assertThat(tiles).hasSize(10)
        assertThat(tiles.first()).isEqualTo(TimelineGeometry.Tile(0f, 2_000_000))
        assertThat(tiles[3].sourceUs).isEqualTo(5_000_000)
    }

    @Test
    fun `recortar un video respeta los límites del medio`() {
        val clip = Clip("a", "v", 0, sourceStartUs = 1_000_000, sourceDurationUs = 5_000_000)
        assertThat(trimmedRange(clip, video, TrimEdge.START, -3_000_000)).isEqualTo(0L to 6_000_000L)
        assertThat(trimmedRange(clip, video, TrimEdge.START, 2_000_000)).isEqualTo(3_000_000L to 3_000_000L)
        assertThat(trimmedRange(clip, video, TrimEdge.END, 9_000_000)).isEqualTo(1_000_000L to 9_000_000L)
        assertThat(trimmedRange(clip, video, TrimEdge.END, -9_000_000).second).isEqualTo(MainTrack.MIN_CLIP_DURATION_US)
    }

    @Test
    fun `recortar una imagen cambia solo su duración`() {
        val clip = Clip("b", "i", 0, 0, 3_000_000)
        assertThat(trimmedRange(clip, image, TrimEdge.END, 7_000_000)).isEqualTo(0L to 10_000_000L)
        assertThat(trimmedRange(clip, image, TrimEdge.START, 1_000_000)).isEqualTo(0L to 2_000_000L)
    }

    @Test
    fun `el índice de destino depende del centro de los demás clips`() {
        val clips = listOf(
            Clip("a", "v", 0, 0, 2_000_000),
            Clip("b", "v", 2_000_000, 0, 2_000_000),
            Clip("c", "v", 4_000_000, 0, 2_000_000),
        )
        assertThat(dropIndex(clips, "a", 5_500_000)).isEqualTo(2)
        assertThat(dropIndex(clips, "c", 500_000)).isEqualTo(0)
        assertThat(dropIndex(clips, "a", 3_500_000)).isEqualTo(1)
    }

    @Test
    fun `con velocidad el recorte convierte el arrastre y las miniaturas siguen la fuente`() {
        val fast = Clip("a", "v", timelineStartUs = 0, sourceStartUs = 0, sourceDurationUs = 8_000_000, speed = 2.0)
        // Arrastrar 1 s de timeline recorta 2 s de fuente.
        assertThat(trimmedRange(fast, video, TrimEdge.START, 1_000_000)).isEqualTo(2_000_000L to 6_000_000L)
        assertThat(trimmedRange(fast, video, TrimEdge.END, -1_000_000)).isEqualTo(0L to 6_000_000L)
        val tiles = geometry.tiles(fast, video, tileWidthPx = 100f, marginPx = 0f)
        assertThat(tiles[1].sourceUs).isEqualTo(2_000_000)
    }

    @Test
    fun `en reversa el borde izquierdo recorta el final de la fuente`() {
        val reversed = Clip("a", "v", timelineStartUs = 0, sourceStartUs = 2_000_000, sourceDurationUs = 6_000_000, reversed = true)
        assertThat(trimmedRange(reversed, video, TrimEdge.START, 1_000_000)).isEqualTo(2_000_000L to 5_000_000L)
        assertThat(trimmedRange(reversed, video, TrimEdge.END, -1_000_000)).isEqualTo(3_000_000L to 5_000_000L)
        // Alargar por la izquierda queda dentro del medio.
        assertThat(trimmedRange(reversed, video, TrimEdge.START, -5_000_000)).isEqualTo(2_000_000L to 8_000_000L)
        val tiles = geometry.tiles(reversed, video, tileWidthPx = 100f, marginPx = 0f)
        assertThat(tiles[0].sourceUs).isEqualTo(8_000_000)
        assertThat(tiles[1].sourceUs).isEqualTo(7_000_000)
    }
}
