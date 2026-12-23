package dev.fotogramia.engine.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FluidezPixelesTest {

    private val ancho = 336
    private val alto = 189

    @Test
    fun laMismaEscenaNoTieneError() {
        val a = FluidezPixeles.referencia(10, ancho, alto)
        assertThat(FluidezPixeles.errorPorBloques(a, a.copyOf(), ancho, alto, excluirTexto = false)).isEqualTo(0.0)
    }

    @Test
    fun otroCuadroTieneUnErrorClaro() {
        val a = FluidezPixeles.referencia(10, ancho, alto)
        val b = FluidezPixeles.referencia(300, ancho, alto)
        assertThat(FluidezPixeles.errorPorBloques(a, b, ancho, alto, excluirTexto = false)).isGreaterThan(5.0)
    }

    @Test
    fun noCuentaLaBandaDelCodigo() {
        val a = FluidezPixeles.referencia(10, ancho, alto)
        val b = a.copyOf()
        val filasBanda = (alto * FluidezEscena.ALTO_BANDA).toInt()
        for (y in 0 until filasBanda) for (x in 0 until ancho) b[y * ancho + x] = 0xFFFFFFFF.toInt()
        assertThat(FluidezPixeles.errorPorBloques(a, b, ancho, alto, excluirTexto = false)).isEqualTo(0.0)
    }

    @Test
    fun conTextoNoCuentaLaFranjaDeLosRotulos() {
        val a = FluidezPixeles.referencia(10, ancho, alto)
        val b = a.copyOf()
        // Un rótulo blanco en la franja superior (entre el 15 % y el 30 % del alto).
        for (y in (alto * 0.15).toInt() until (alto * 0.30).toInt()) for (x in 40 until 300) b[y * ancho + x] = 0xFFFFFFFF.toInt()
        assertThat(FluidezPixeles.errorPorBloques(a, b, ancho, alto, excluirTexto = false)).isGreaterThan(0.5)
        assertThat(FluidezPixeles.errorPorBloques(a, b, ancho, alto, excluirTexto = true)).isEqualTo(0.0)
    }

    @Test
    fun resumeLasMuestras() {
        val r = FluidezPixeles.resumir(listOf(1.0, 2.0, 3.0, 10.0), descartadas = 2)
        assertThat(r.muestras).isEqualTo(4)
        assertThat(r.descartadas).isEqualTo(2)
        assertThat(r.errorMedio).isWithin(1e-9).of(4.0)
        assertThat(r.errorMax).isEqualTo(10.0)
        assertThat(r.json()).contains("\"errorMax\":10.000")
    }
}
