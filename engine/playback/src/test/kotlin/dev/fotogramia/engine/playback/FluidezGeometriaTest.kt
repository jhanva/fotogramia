package dev.fotogramia.engine.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** El escenario de la medición: 7 cortes separados de una fuente 4K60, a 2,5x, en 15 s a 30 fps. */
class FluidezGeometriaTest {

    private val g = FluidezGeometria(60, 7, 2.5, 15, 30, 4.0, 1.5, "fuente")

    @Test
    fun elEscenarioDuraQuinceSegundosYTieneCuatrocientosCincuentaCuadrosDeSalida() {
        assertThat(g.cortes).hasSize(7)
        assertThat(g.salidasTotales).isEqualTo(450)
        assertThat(g.cortes.map { it.salidas }).containsExactly(65, 65, 64, 64, 64, 64, 64).inOrder()
        assertThat(g.duracionProyectoUs.toDouble()).isWithin(1000.0).of(15_000_000.0)
    }

    @Test
    fun cadaCuadroDeSalidaAvanzaCincoCuadrosDeLaFuente() {
        assertThat(g.pasoCuadros).isEqualTo(5.0)
        assertThat(g.cortes.first().cuadroInicio).isEqualTo(90)
        for (corte in g.cortes) assertThat(corte.cuadros).isAtLeast(corte.salidas * 5 - 4)
    }

    @Test
    fun losCortesEstanSeparadosEnLaFuenteYSeguidosEnLaLineaDeTiempo() {
        g.cortes.zipWithNext().forEach { (a, b) ->
            assertThat(b.cuadroInicio - (a.cuadroInicio + a.cuadros)).isEqualTo(240)
            assertThat(b.inicioProyectoUs).isEqualTo(a.inicioProyectoUs + a.duracionProyectoUs)
        }
        val ultimo = g.cortes.last()
        assertThat(g.segundosFuente * 60).isAtLeast(ultimo.cuadroInicio + ultimo.cuadros)
    }

    @Test
    fun loQueLaCadenciaDescartaSonCuatroQuintosDeLosCuadrosDeLaFuente() {
        val usados = g.cortes.sumOf { it.cuadros }
        assertThat(g.descartesIntencionales).isEqualTo(usados - 450)
        assertThat(g.descartesIntencionales.toDouble() / usados).isWithin(0.01).of(0.8)
    }

    @Test
    fun lasSalidasPorOmisionSeCalculanConElPeriodo() {
        val sin = FluidezCorte(0, 0, 320, 0, 2_133_333)
        assertThat(sin.salidasA(33_333_333)).isEqualTo(64)
        assertThat(g.cortes[0].salidasA(33_333_333)).isEqualTo(65)
    }
}
