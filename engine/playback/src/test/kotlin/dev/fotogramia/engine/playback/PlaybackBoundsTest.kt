package dev.fotogramia.engine.playback

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class PlaybackBoundsTest {

    /** 15 s a 30 fps: el proyecto recortado de un medio de 30 minutos. */
    private val bounds = PlaybackBounds(durationUs = 15_000_000, frameUs = 33_333)

    @Test
    fun terminaAlLlegarALaDuracionDelProyecto() {
        assertThat(bounds.hasEnded(14_999_999)).isFalse()
        assertThat(bounds.hasEnded(15_000_000)).isTrue()
    }

    @Test
    fun terminaSiElReproductorSigueMuchoMasAllaDelFin() {
        // Un reproductor que cree que el medio dura 30 minutos pasa de largo el fin del proyecto.
        assertThat(bounds.hasEnded(16_000_000)).isTrue()
        assertThat(bounds.hasEnded(30L * 60 * 1_000_000)).isTrue()
    }

    @Test
    fun sinProyectoNoLimitaNada() {
        val empty = PlaybackBounds(durationUs = 0, frameUs = 33_333)
        assertThat(empty.hasEnded(5_000_000)).isFalse()
        assertThat(empty.isAtEnd(5_000_000)).isFalse()
        assertThat(empty.clamp(5_000_000)).isEqualTo(5_000_000)
        assertThat(empty.lastFrameUs).isEqualTo(0)
    }

    @Test
    fun elUltimoCuadroEmpiezaUnCuadroAntesDelFinEnMilisegundosEnteros() {
        // 15 s - 33,333 ms = 14 966,667 ms: el reproductor solo informa milisegundos enteros.
        assertThat(bounds.lastFrameUs).isEqualTo(14_966_000)
        assertThat(bounds.lastFrameUs % 1000).isEqualTo(0)
    }

    /**
     * Regresión: el motor salta a `lastFrameUs` en milisegundos (`us / 1000`) y publica la posición
     * como `ms * 1000`. Con el último cuadro en microsegundos sueltos esa posición quedaba por debajo
     * del umbral de [PlaybackBounds.isAtEnd] y Play reanudaba en el último cuadro en vez de empezar de cero.
     */
    @Test
    fun laPosicionPublicadaTrasSaltarAlUltimoCuadroCuentaComoElFinParaCualquierDuracion() {
        val frames = listOf(16_667L, 33_333L, 41_667L, 33_334L, 1L, 1_000L)
        val durations = listOf(15_000_000L, 1_500_333L, 2_000_001L, 999_999L, 61_234_567L, 7_000_000L)
        for (frame in frames) for (duration in durations) {
            val b = PlaybackBounds(durationUs = duration, frameUs = frame)
            val seekMs = b.lastFrameUs.coerceIn(0, duration - 1) / 1000
            val published = seekMs * 1000
            assertWithMessage("duración $duration, cuadro $frame, publicada $published, último ${b.lastFrameUs}")
                .that(b.isAtEnd(published)).isTrue()
            assertThat(b.lastFrameUs).isLessThan(duration)
            assertThat(b.lastFrameUs).isAtLeast(0)
        }
    }

    @Test
    fun laPosicionPublicadaUnMilisegundoAntesDelUltimoCuadroNoEsElFin() {
        assertThat(bounds.isAtEnd(bounds.lastFrameUs - 1000)).isFalse()
    }

    @Test
    fun elUltimoCuadroNuncaEsNegativo() {
        assertThat(PlaybackBounds(durationUs = 10_000, frameUs = 33_333).lastFrameUs).isEqualTo(0)
    }

    @Test
    fun alFinalPlayReiniciaPeroACuatroSegundosReanuda() {
        assertThat(bounds.isAtEnd(bounds.lastFrameUs)).isTrue()
        assertThat(bounds.isAtEnd(15_000_000)).isTrue()
        assertThat(bounds.isAtEnd(bounds.lastFrameUs - 1)).isFalse()
        assertThat(bounds.isAtEnd(14_000_000)).isFalse()
        assertThat(bounds.isAtEnd(4_000_000)).isFalse()
        assertThat(bounds.isAtEnd(0)).isFalse()
    }

    @Test
    fun laPosicionPublicadaNoPasaDelFinNiBajaDeCero() {
        assertThat(bounds.clamp(20_000_000)).isEqualTo(15_000_000)
        assertThat(bounds.clamp(-5)).isEqualTo(0)
        assertThat(bounds.clamp(7_000_000)).isEqualTo(7_000_000)
    }

    @Test
    fun unaDuracionDeCuadroInvalidaNoRompeElCalculo() {
        assertThat(PlaybackBounds(durationUs = 1_000_000, frameUs = 0).lastFrameUs).isEqualTo(999_000)
    }
}
