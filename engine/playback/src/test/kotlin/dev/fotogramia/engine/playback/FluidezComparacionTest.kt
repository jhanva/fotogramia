package dev.fotogramia.engine.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FluidezComparacionTest {

    private fun corridas(clave: String, vararg valores: Double) = valores.map { mapOf(clave to it) }

    @Test
    fun agregaMediaYRangoEntreCiclos() {
        val a = FluidezComparacion.agregarEscalares(corridas("corte.p95", 40.0, 44.0, 42.0))
        val v = a.getValue("corte.p95")
        assertThat(v.media).isWithin(1e-9).of(42.0)
        assertThat(v.minimo).isEqualTo(40.0)
        assertThat(v.maximo).isEqualTo(44.0)
        assertThat(v.n).isEqualTo(3)
    }

    @Test
    fun soloDaPorMejorElControlSiLosRangosNoSeTocan() {
        val vivo = FluidezComparacion.agregarEscalares(corridas("corte.p95", 80.0, 90.0, 100.0))
        val separado = FluidezComparacion.agregarEscalares(corridas("corte.p95", 34.0, 35.0, 36.0))
        val d = FluidezComparacion.comparar(vivo, separado, listOf("corte.p95")).single()
        assertThat(d.separados).isTrue()
        assertThat(d.controlMejor).isTrue()
        assertThat(d.delta).isWithin(1e-9).of(35.0 - 90.0)
        assertThat(d.linea()).contains("CONTROL MEJOR")
        val solapado = FluidezComparacion.agregarEscalares(corridas("corte.p95", 70.0, 85.0, 95.0))
        val e = FluidezComparacion.comparar(vivo, solapado, listOf("corte.p95")).single()
        assertThat(e.separados).isFalse()
        assertThat(e.controlMejor).isNull()
        assertThat(e.linea()).contains("sin diferencia")
    }

    @Test
    fun enLasMetricasDondeMasEsMejorElSentidoSeInvierte() {
        val vivo = FluidezComparacion.agregarEscalares(corridas("fps", 28.0, 28.5))
        val control = FluidezComparacion.agregarEscalares(corridas("fps", 29.8, 30.0))
        assertThat(FluidezComparacion.comparar(vivo, control, listOf("fps")).single().controlMejor).isTrue()
        val peor = FluidezComparacion.agregarEscalares(corridas("fps", 20.0, 21.0))
        assertThat(FluidezComparacion.comparar(vivo, peor, listOf("fps")).single().controlMejor).isFalse()
    }

    @Test
    fun ignoraLasClavesQueNoEstanEnAmbos() {
        val vivo = FluidezComparacion.agregarEscalares(corridas("corte.p95", 50.0))
        val control = FluidezComparacion.agregarEscalares(corridas("resto.p95", 50.0))
        assertThat(FluidezComparacion.comparar(vivo, control, listOf("corte.p95", "resto.p95"))).isEmpty()
    }

    @Test
    fun loslimitesDeLaComparacionEstanEscritos() {
        assertThat(FluidezComparacion.LIMITES.size).isAtLeast(6)
        assertThat(FluidezComparacion.LIMITES.joinToString(" ")).contains("cota superior")
        assertThat(FluidezComparacion.LIMITES.joinToString(" ")).contains("costo de generar")
    }
}
