package dev.fotogramia.engine.playback

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.playback.FluidezSimulacion.Escenario
import org.junit.Test

/** El análisis original (pausas, tirones, arranque, latencia) sigue dando lo mismo, con p95 añadido. */
class FluidezAnalisisTest {

    private val g = FluidezGeometria(60, 7, 2.5, 15, 30, 4.0, 1.5, "fuente")
    private val usPorCuadro = 1_000_000.0 / 60

    @Test
    fun distingueLimitesPausasYArranqueConDatosSimulados() {
        val parada1 = 64 * 3
        val parada2 = 64 * 5 + 2 + 20
        val (entrada, primero) = FluidezSimulacion.entrada(
            g.cortes, 30, 250, listOf(parada1 to 180L, parada2 to 130L, 100 to 35L), g.pasoCuadros, usPorCuadro, 2.5,
        )
        val informe = FluidezAnalisis.analizar(entrada)
        assertThat(informe.arranqueS1Ms).isWithin(1.0).of(250.0)
        assertThat(informe.pausas.map { it.zona }).containsExactly("corte 3", "intra corte 5").inOrder()
        assertThat(informe.tirones).isEqualTo(1)
        assertThat(informe.contenido!!.cortesVistos).isEqualTo(g.cortes.size)
        assertThat(informe.contenido.saltosAdelante).isEqualTo(0)
        assertThat(primero[1]).isEqualTo(65)
        assertThat(informe.intervalos.p95).isAtLeast(informe.intervalos.p90)
        assertThat(informe.intervalos.p99).isAtLeast(informe.intervalos.p95)
        assertThat(informe.json()).contains("\"p95\"")
        val sinContenido = FluidezAnalisis.analizar(
            FluidezEntrada(
                entrada.cortes, entrada.tPlayNs, entrada.tFinNs, entrada.presentaciones, emptyList(), 0, entrada.periodoNs,
                entrada.umbralPausaNs, entrada.pasoCuadros, entrada.usPorCuadroFuente, entrada.velocidad,
            ),
        )
        assertThat(sinContenido.pausas).hasSize(2)
    }

    @Test
    fun elCodigoDeCuadroSeLeeDeLasLuminancias() {
        val celdas = FluidezCodigo.celdas(3599)
        assertThat(FluidezCodigo.decodificar(IntArray(FluidezCodigo.CELDAS) { if (celdas[it]) 235 else 16 })).isEqualTo(3599)
        val corrupto = IntArray(FluidezCodigo.CELDAS) { if (celdas[it]) 235 else 16 }.also { it[5] = if (it[5] > 100) 16 else 235 }
        assertThat(FluidezCodigo.decodificar(corrupto)).isNull()
        assertThat(FluidezCodigo.decodificar(IntArray(FluidezCodigo.CELDAS) { 120 })).isNull()
    }

    @Test
    fun parseaLaSalidaDeLatenciaDeSurfaceFlinger() {
        val parseado = FluidezAnalisis.parsearLatencia("16666666\n10 20 15\n30 9223372036854775807 35\n0 0 0\n50 60 55\n")
        assertThat(parseado!!.first).isEqualTo(16_666_666L)
        assertThat(parseado.second).containsExactly(20L, 60L).inOrder()
        assertThat(FluidezAnalisis.parsearLatencia("no es una tabla")).isNull()
        // Android 17: la capa BLAST solo devuelve el periodo de refresco.
        assertThat(FluidezAnalisis.parsearLatencia("8333333\n")!!.second).isEmpty()
    }

    @Test
    fun laEstadisticaIncluyeElPercentil95() {
        val e = FluidezEstadistica.de((1..100).map { it.toDouble() })
        assertThat(e.p50).isEqualTo(51.0)
        assertThat(e.p90).isEqualTo(90.0)
        assertThat(e.p95).isEqualTo(95.0)
        assertThat(e.p99).isEqualTo(99.0)
        assertThat(e.max).isEqualTo(100.0)
        assertThat(FluidezEstadistica.de(emptyList()).p95).isEqualTo(0.0)
    }

    @Test
    fun laSimulacionPerfectaNoTienePausasNiTirones() {
        val (entrada, _) = FluidezSimulacion.entrada(g.cortes, 30, g.pasoCuadros, usPorCuadro, 2.5, Escenario())
        val informe = FluidezAnalisis.analizar(entrada)
        assertThat(informe.pausas).isEmpty()
        assertThat(informe.tirones).isEqualTo(0)
        assertThat(informe.presentados).isEqualTo(450)
        assertThat(informe.esperados).isEqualTo(450)
    }

    @Test
    fun laMedicionAmpliadaSeparaLaPausaDeCorteDeLaDelInterior() {
        // El mismo escenario del caso instrumentado a2: 180 ms al llegar al corte 3, 130 ms a mitad del corte 5 y 35 ms sueltos.
        val (entrada, _) = FluidezSimulacion.entrada(
            g.cortes, 30, 250, listOf(64 * 3 to 180L, 64 * 5 + 2 + 20 to 130L, 100 to 35L), g.pasoCuadros, usPorCuadro, 2.5,
        )
        val m = FluidezEvaluacion.evaluar(entrada)
        assertThat(m.corte.pausas).isEqualTo(1)
        assertThat(m.resto.pausas).isEqualTo(1)
        assertThat(m.todo.tirones).isEqualTo(1)
        assertThat(m.perdida.perdidosConfirmados).isEqualTo(0)
        assertThat(m.perdida.esperados).isEqualTo(450)
        assertThat(m.arranque.primeraPresentacionS1Ms).isWithin(1.0).of(250.0)
    }
}
