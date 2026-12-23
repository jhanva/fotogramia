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
    fun etiquetasDeFrecuencia() {
        assertThat(EditorLayout.fpsLabel(30.0)).isEqualTo("30")
        assertThat(EditorLayout.fpsLabel(59.65)).isEqualTo("59.65")
        assertThat(EditorLayout.fpsLabel(30000.0 / 1001)).isEqualTo("29.97")
    }

    @Test
    fun notaDeFrecuenciaDelPanel() {
        assertThat(EditorLayout.frameRateNote(30.0, 59.65, false)).isEqualTo("Proyecto a 30 fps. El video es de 59.65 fps: se descartan cuadros para no pasar de 30.")
        assertThat(EditorLayout.frameRateNote(30.0, 24.0, false)).contains("no se inventan cuadros")
        assertThat(EditorLayout.frameRateNote(30.0, 29.97, false)).isEqualTo("Proyecto a 30 fps. El video es de 29.97 fps: coincide.")
        assertThat(EditorLayout.frameRateNote(30.0, null, false)).isEqualTo("Proyecto a 30 fps.")
        assertThat(EditorLayout.frameRateNote(30.0, null, true)).contains("importados antes de esta versión")
        assertThat(EditorLayout.frameRateNote(30.0, null, true)).contains("se limitan a 30 fps")
        // Sin margen: 30,5 sobre 30 y 30 sobre 29,97 ya descartan cuadros.
        assertThat(EditorLayout.frameRateNote(30.0, 30.5, false)).contains("se descartan cuadros")
        assertThat(EditorLayout.frameRateNote(30000.0 / 1001, 30.0, false)).contains("se descartan cuadros")
    }

    @Test
    fun conPanelAbiertoSoloQuedaLaPrincipal() {
        // El panel manda sobre la posición del divisor, incluso ampliada.
        assertThat(EditorLayout.regionHeight(400f, 210f, 600f, TimelineSize.EXPANDED, panelCapDp = 136f)).isEqualTo(136f)
        assertThat(EditorLayout.regionHeight(120f, 210f, 600f, TimelineSize.COMPACT, panelCapDp = 136f)).isEqualTo(120f)
    }
}
