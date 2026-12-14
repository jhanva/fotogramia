package dev.fotogramia.feature.editor

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EditorLayoutTest {

    @Test
    fun compactoRecortaAlTopeYAmpliadoDejaLaVistaPrevia() {
        assertThat(EditorLayout.regionHeight(400f, 210f, 600f, TimelineSize.COMPACT)).isEqualTo(210f)
        assertThat(EditorLayout.regionHeight(400f, 210f, 600f, TimelineSize.EXPANDED)).isEqualTo(360f)
        assertThat(EditorLayout.regionHeight(300f, 210f, 600f, TimelineSize.EXPANDED)).isEqualTo(300f)
    }

    @Test
    fun contenidoPequenoNoCambiaNiMuestraDivisor() {
        assertThat(EditorLayout.regionHeight(136f, 210f, 600f, TimelineSize.COMPACT)).isEqualTo(136f)
        assertThat(EditorLayout.regionHeight(136f, 210f, 600f, TimelineSize.EXPANDED)).isEqualTo(136f)
        assertThat(EditorLayout.canExpand(210f, 210f)).isFalse()
        assertThat(EditorLayout.canExpand(250f, 210f)).isTrue()
    }

    @Test
    fun enPantallaBajaAmpliadoNoQuedaPorDebajoDeCompacto() {
        assertThat(EditorLayout.regionHeight(400f, 210f, 300f, TimelineSize.EXPANDED)).isEqualTo(210f)
    }

    @Test
    fun alSoltarSeEncajaSegunElSentido() {
        assertThat(EditorLayout.settle(TimelineSize.COMPACT, -40f)).isEqualTo(TimelineSize.EXPANDED)
        assertThat(EditorLayout.settle(TimelineSize.EXPANDED, 40f)).isEqualTo(TimelineSize.COMPACT)
        assertThat(EditorLayout.settle(TimelineSize.EXPANDED, -10f)).isEqualTo(TimelineSize.EXPANDED)
        assertThat(EditorLayout.settle(TimelineSize.COMPACT, 10f)).isEqualTo(TimelineSize.COMPACT)
    }

    @Test
    fun lecturaDelLienzo() {
        assertThat(EditorLayout.canvasReading(1080, 1920, 30, 1)).isEqualTo("1080p30")
        assertThat(EditorLayout.canvasReading(3840, 2160, 30000, 1001)).isEqualTo("2160p29.97")
    }

    @Test
    fun conPanelAbiertoSoloQuedaLaPrincipal() {
        // El panel manda sobre la posición del divisor, incluso ampliada.
        assertThat(EditorLayout.regionHeight(400f, 210f, 600f, TimelineSize.EXPANDED, panelCapDp = 136f)).isEqualTo(136f)
        assertThat(EditorLayout.regionHeight(120f, 210f, 600f, TimelineSize.COMPACT, panelCapDp = 136f)).isEqualTo(120f)
    }
}
