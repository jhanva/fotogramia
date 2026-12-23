package dev.fotogramia.engine.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StallWatchTest {

    @Test
    fun unaPosicionQueAvanzaNuncaEstaCongelada() {
        val watch = StallWatch(limitMs = 2_500)
        var now = 0L
        for (position in 0L..20_000L step 33) {
            assertThat(watch.isStalled(position, now)).isFalse()
            now += 33
        }
    }

    @Test
    fun laPosicionFijaSeDeclaraCongeladaAlCumplirseElLimite() {
        val watch = StallWatch(limitMs = 2_500)
        // El caso medido: la posición queda en 4335 ms con el reproductor informando que reproduce.
        assertThat(watch.isStalled(4_335, 10_000)).isFalse()
        assertThat(watch.isStalled(4_335, 11_000)).isFalse()
        assertThat(watch.isStalled(4_335, 12_499)).isFalse()
        assertThat(watch.isStalled(4_335, 12_500)).isTrue()
        assertThat(watch.isStalled(4_335, 20_000)).isTrue()
    }

    @Test
    fun unaPausaLargaDeCorteQueSigueAvanzandoNoEsCongelacion() {
        val watch = StallWatch(limitMs = 2_500)
        // Un cuadro tarda 400 ms (el peor intervalo medido) pero la posición del reloj sigue avanzando.
        var now = 0L
        for (position in listOf(0L, 400L, 800L, 1_200L)) {
            assertThat(watch.isStalled(position, now)).isFalse()
            now += 400
        }
    }

    @Test
    fun avanzarUnMilisegundoReiniciaLaCuenta() {
        val watch = StallWatch(limitMs = 2_500)
        assertThat(watch.isStalled(1_000, 0)).isFalse()
        assertThat(watch.isStalled(1_000, 2_400)).isFalse()
        assertThat(watch.isStalled(1_001, 2_450)).isFalse()
        assertThat(watch.isStalled(1_001, 4_900)).isFalse()
        assertThat(watch.isStalled(1_001, 4_950)).isTrue()
    }

    @Test
    fun trasUnReinicioLaCuentaEmpiezaDeNuevoEnLaPrimeraLectura() {
        val watch = StallWatch(limitMs = 2_500)
        watch.isStalled(500, 0)
        assertThat(watch.isStalled(500, 3_000)).isTrue()
        // Un salto o volver a reproducir: la lectura siguiente no cuenta tiempo de antes.
        watch.reset()
        assertThat(watch.isStalled(500, 3_100)).isFalse()
        assertThat(watch.isStalled(500, 5_599)).isFalse()
        assertThat(watch.isStalled(500, 5_600)).isTrue()
    }
}
