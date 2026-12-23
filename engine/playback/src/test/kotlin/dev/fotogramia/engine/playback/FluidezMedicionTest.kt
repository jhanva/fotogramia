package dev.fotogramia.engine.playback

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.engine.playback.FluidezSimulacion.Escenario
import org.junit.Test

/**
 * La medición ampliada sobre líneas de tiempo simuladas: cada caso inyecta un defecto conocido y la
 * evaluación tiene que encontrarlo donde está (ventana de corte o resto) y solo ahí.
 */
class FluidezMedicionTest {

    private val geometria = FluidezGeometria(60, 7, 2.5, 15, 30, 4.0, 1.5, "fuente")
    private val usPorCuadro = 1_000_000.0 / 60

    /** Primer cuadro de salida de cada corte: 0, 65, 130, 194, 258, 322, 386. */
    private val primero = intArrayOf(0, 65, 130, 194, 258, 322, 386)

    private fun entrada(e: Escenario = Escenario()) = FluidezSimulacion.entrada(geometria.cortes, 30, geometria.pasoCuadros, usPorCuadro, 2.5, e).first

    private fun medir(e: Escenario = Escenario(), o: FluidezOpciones = FluidezOpciones()) = FluidezEvaluacion.evaluar(entrada(e), o)

    @Test
    fun unaReproduccionPerfectaNoPierdeNiRetrasaNada() {
        val m = medir()
        assertThat(m.cadencia).isEqualTo(FuenteCadencia.SURFACEFLINGER)
        assertThat(m.perdida.porCuadro).isTrue()
        assertThat(m.perdida.esperados).isEqualTo(450)
        assertThat(m.perdida.perdidosConfirmados).isEqualTo(0)
        assertThat(m.perdida.perdidosNoObservables).isEqualTo(0)
        assertThat(m.perdida.colaSinMostrar).isEqualTo(0)
        assertThat(m.perdida.extras).isEqualTo(0)
        assertThat(m.perdida.completa).isTrue()
        assertThat(m.perdida.mostrados).isEqualTo(450)
        assertThat(m.corte.pausas + m.resto.pausas).isEqualTo(0)
        assertThat(m.corte.tirones + m.resto.tirones).isEqualTo(0)
        assertThat(m.todo.intervalos.p95).isWithin(0.1).of(33.33)
        assertThat(m.fpsEntregado).isWithin(0.05).of(30.0)
        assertThat(m.progreso.disponible).isTrue()
        assertThat(m.progreso.velocidadRelativa).isWithin(0.001).of(1.0)
        assertThat(m.progreso.retrasoFinalMs).isWithin(12.0).of(0.0)
        assertThat(m.fidelidad!!.alineadosPct).isEqualTo(100.0)
        assertThat(m.fidelidad.cortesVistos).isEqualTo(7)
        assertThat(m.fidelidad.cortesEnOrden).isTrue()
        assertThat(m.fidelidad.retrocesos).isEqualTo(0)
    }

    @Test
    fun hayUnaVentanaDeQuinientosMilisegundosPorCadaCorteDespuesDelPrimero() {
        val m = medir()
        assertThat(m.ventanas.map { it.first }).containsExactly(1, 2, 3, 4, 5, 6).inOrder()
        m.ventanas.forEach { assertThat(it.third - it.second).isWithin(0.01).of(500.0) }
        // 6 ventanas de 500 ms a 33,3 ms: unos 90 intervalos de corte entre 450.
        assertThat(m.corte.intervalos.n).isIn(80..100)
        assertThat(m.corte.intervalos.n + m.resto.intervalos.n).isEqualTo(m.todo.intervalos.n)
    }

    @Test
    fun unaPausaEnElLimiteDeCorteSeAtribuyeALaVentanaDeCorte() {
        val m = medir(Escenario(paradas = listOf(primero[3] to 180L)))
        assertThat(m.corte.pausas).isEqualTo(1)
        assertThat(m.corte.intervalos.max).isWithin(1.0).of(213.3)
        assertThat(m.resto.pausas).isEqualTo(0)
        assertThat(m.resto.intervalos.max).isWithin(0.5).of(33.33)
        assertThat(m.corte.intervalos.p95).isWithin(0.5).of(33.33)
        assertThat(m.perdida.perdidosConfirmados).isEqualTo(0)
    }

    @Test
    fun unaPausaAlMedioDeUnCorteSeAtribuyeAlResto() {
        val m = medir(Escenario(paradas = listOf(230 to 180L)))
        assertThat(m.resto.pausas).isEqualTo(1)
        assertThat(m.resto.intervalos.max).isWithin(1.0).of(213.3)
        assertThat(m.corte.pausas).isEqualTo(0)
        assertThat(m.restoEstable.pausas).isEqualTo(1)
    }

    @Test
    fun laVentanaDeCorteEsConfigurable() {
        // 150 ms antes del corte: dentro de +-250 y fuera de +-100.
        val e = Escenario(paradas = listOf((primero[3] - 5) to 120L))
        assertThat(medir(e).corte.pausas).isEqualTo(1)
        assertThat(medir(e, FluidezOpciones(ventanaCorteMs = 100)).corte.pausas).isEqualTo(0)
        assertThat(medir(e, FluidezOpciones(ventanaCorteMs = 100)).resto.pausas).isEqualTo(1)
    }

    @Test
    fun lasPercentilesSeparanElPeorCasoDelTipico() {
        // Diez tirones de 80 ms repartidos por el resto: el p95 del resto no los ve en 360 intervalos, el máximo sí.
        val paradas = listOf(20, 40, 80, 100, 150, 170, 220, 240, 290, 340, 360, 420).map { it to 50L }
        val m = medir(Escenario(paradas = paradas))
        assertThat(m.todo.intervalos.max).isWithin(1.0).of(83.3)
        assertThat(m.todo.intervalos.p50).isWithin(0.1).of(33.33)
        assertThat(m.todo.tirones).isEqualTo(12)
        assertThat(m.todo.intervalos.p95).isAtMost(83.4)
    }

    @Test
    fun losCuadrosPerdidosEnElRestoSeContabilizanComoPerdidaConfirmada() {
        val m = medir(Escenario(perdidos = setOf(100, 101, 230)))
        assertThat(m.perdida.perdidosConfirmados).isEqualTo(3)
        assertThat(m.perdida.perdidosEnResto).isEqualTo(3)
        assertThat(m.perdida.perdidosEnVentanaCorte).isEqualTo(0)
        assertThat(m.perdida.mostrados).isEqualTo(447)
        assertThat(m.perdida.perdidaPct).isWithin(0.001).of(100.0 * 3 / 450)
        assertThat(m.perdida.perdidosPorCorte).containsExactly(0, 2, 0, 1, 0, 0, 0).inOrder()
        assertThat(m.resto.tirones).isEqualTo(2)
    }

    @Test
    fun unaPerdidaPegadaAlCorteCuentaEnLaVentanaDeCorte() {
        val m = medir(Escenario(perdidos = setOf(primero[3] + 1)))
        assertThat(m.perdida.perdidosConfirmados).isEqualTo(1)
        assertThat(m.perdida.perdidosEnVentanaCorte).isEqualTo(1)
        assertThat(m.perdida.perdidosEnResto).isEqualTo(0)
    }

    @Test
    fun losDescartesDeLaCadenciaNoSonPerdida() {
        val m = medir()
        assertThat(m.perdida.descartesIntencionales).isEqualTo(geometria.descartesIntencionales)
        assertThat(m.perdida.descartesIntencionales).isGreaterThan(1000)
        assertThat(m.perdida.perdidosConfirmados).isEqualTo(0)
    }

    @Test
    fun sinSenalDeSurfaceFlingerLaMismaPerdidaSaleDeLasLecturas() {
        val m = medir(Escenario(conS1 = false, perdidos = setOf(100, 230)))
        assertThat(m.cadencia).isEqualTo(FuenteCadencia.PIXELCOPY)
        assertThat(m.perdida.perdidosConfirmados).isEqualTo(2)
        assertThat(m.perdida.perdidosNoObservables).isEqualTo(0)
        // Los intervalos llevan la resolución del muestreo (8 ms) y se dice cuál es.
        assertThat(m.resolucionP90Ms).isWithin(0.5).of(8.0)
        assertThat(m.todo.intervalos.p95).isAtMost(33.4 + 8.1)
        assertThat(m.todo.intervalos.p50).isWithin(8.1).of(33.33)
    }

    @Test
    fun unHuecoDeLecturasNoSeConfundeConUnaPerdida() {
        // El muestreador no lee entre 3300 y 3420 ms: los cuadros de ese tramo no se pueden confirmar ni descartar.
        val m = medir(Escenario(conS1 = false, sinLecturas = listOf(3_300L..3_420L)))
        assertThat(m.perdida.perdidosConfirmados).isEqualTo(0)
        assertThat(m.perdida.perdidosNoObservables).isAtLeast(2)
        assertThat(m.perdida.perdidaMaximaPct).isGreaterThan(m.perdida.perdidaPct)
    }

    @Test
    fun siLaReproduccionNoLlegaAlFinSeInformaLaColaSinMostrarYNoComoPerdida() {
        val m = medir(Escenario(perdidos = (400..449).toSet()))
        assertThat(m.perdida.colaSinMostrar).isEqualTo(50)
        assertThat(m.perdida.perdidosConfirmados).isEqualTo(0)
        assertThat(m.perdida.completa).isFalse()
        assertThat(m.perdida.mostrados).isEqualTo(400)
    }

    @Test
    fun elArranqueMideDePlayAlPrimerCambioDeContenido() {
        val m = medir(Escenario(arranqueMs = 250))
        // Cuadro 1 presentado a 250 + 33 ms y visible 10 ms antes; el muestreo suma hasta 8 ms.
        assertThat(m.arranque.primerCambioMs).isWithin(10.0).of(273.0)
        assertThat(m.arranque.primeraPresentacionS1Ms).isWithin(0.5).of(250.0)
        assertThat(m.arranque.contenido500Ms!!).isGreaterThan(m.arranque.primerCambioMs!!)
        assertThat(m.arranque.contenido1000Ms!! - m.arranque.contenido500Ms).isWithin(40.0).of(500.0)
    }

    @Test
    fun unaParadaAlInicioNoEntraEnElRestoEstable() {
        val m = medir(Escenario(arranqueMs = 250, paradas = listOf(3 to 150L)))
        assertThat(m.resto.pausas).isEqualTo(1)
        assertThat(m.restoEstable.pausas).isEqualTo(0)
        assertThat(m.resto.intervalos.n).isGreaterThan(m.restoEstable.intervalos.n)
    }

    @Test
    fun elProgresoDetectaUnaReproduccionMasLentaQueElReloj() {
        val m = medir(Escenario(lentitud = 0.01))
        assertThat(m.progreso.velocidadRelativa).isWithin(0.0015).of(1.0 / 1.01)
        assertThat(m.progreso.retrasoFinalMs).isWithin(15.0).of(149.3)
        assertThat(m.progreso.retraso.p95).isGreaterThan(100.0)
        assertThat(m.progreso.duracionNominalMs).isWithin(40.0).of(14_933.0)
        // Los valores del lienzo siguen siendo 30 fps nominales, pero el reloj va más lento: 29,7 fps.
        assertThat(m.fpsEntregado).isWithin(0.05).of(30.0 / 1.01)
        assertThat(m.perdida.perdidosConfirmados).isEqualTo(0)
    }

    @Test
    fun cadaCorteAportaSuPropioRetrasoAlProgreso() {
        val m = medir(Escenario(paradas = listOf(primero[2] to 120L, primero[5] to 200L)))
        val inc = m.progreso.incrementoPorCorteMs
        assertThat(inc).hasSize(6)
        assertThat(inc[1]!!).isWithin(12.0).of(120.0)
        assertThat(inc[4]!!).isWithin(12.0).of(200.0)
        assertThat(inc[0]!!).isWithin(12.0).of(0.0)
        assertThat(m.progreso.retrasoFinalMs).isWithin(15.0).of(320.0)
        assertThat(m.progreso.curva).isNotEmpty()
        assertThat(m.progreso.curva.first().first).isEqualTo(1000.0)
    }

    @Test
    fun laSincroniaDelMotorSeparaElDesfaseConstanteDeLaOscilacion() {
        val adelantado = medir(Escenario(desfaseMotorUs = 40_000))
        assertThat(adelantado.sincronia!!.sesgoMs).isWithin(0.5).of(40.0)
        assertThat(adelantado.sincronia.variacionP95Ms).isWithin(0.5).of(0.0)
        val atrasado = medir(Escenario(desfaseMotorUs = -25_000), FluidezOpciones(conAudio = true))
        assertThat(atrasado.sincronia!!.sesgoMs).isWithin(0.5).of(-25.0)
        assertThat(atrasado.sincronia.conAudio).isTrue()
        assertThat(atrasado.sincronia.absMaxMs).isWithin(0.5).of(25.0)
    }

    @Test
    fun laFaseConstanteDeLaFuenteNoEsDesalineo() {
        val m = medir(Escenario(fase = 1))
        assertThat(m.fidelidad!!.alineadosPct).isEqualTo(100.0)
        assertThat(m.perdida.perdidosConfirmados).isEqualTo(0)
    }

    @Test
    fun losCuadrosFueraDeLaRejillaBajanLaFidelidadSinContarComoPerdida() {
        val m = medir(Escenario(desalineados = setOf(10, 11, 12)))
        val f = m.fidelidad!!
        assertThat(f.alineados).isEqualTo(f.cuadrosDistintos - 3)
        assertThat(f.alineadosPct).isLessThan(100.0)
        assertThat(m.perdida.perdidosConfirmados).isEqualTo(0)
    }

    @Test
    fun lasLecturasValidasSeInformanComoPorcentaje() {
        val e = entrada()
        val conFallos = FluidezEntrada(
            e.cortes, e.tPlayNs, e.tFinNs, e.presentaciones, e.muestras, e.muestras.size * 2, e.periodoNs, e.umbralPausaNs, e.pasoCuadros, e.usPorCuadroFuente, e.velocidad,
        )
        assertThat(FluidezEvaluacion.evaluar(conFallos).fidelidad!!.lecturasPct).isWithin(0.01).of(50.0)
    }

    @Test
    fun sinLecturasDeContenidoSoloSeCuentanLosCuadros() {
        val e = entrada()
        val sinContenido = FluidezEntrada(
            e.cortes, e.tPlayNs, e.tFinNs, e.presentaciones, emptyList(), 0, e.periodoNs, e.umbralPausaNs, e.pasoCuadros, e.usPorCuadroFuente, e.velocidad,
        )
        val m = FluidezEvaluacion.evaluar(sinContenido)
        assertThat(m.perdida.porCuadro).isFalse()
        assertThat(m.perdida.mostrados).isEqualTo(450)
        assertThat(m.perdida.perdidosConfirmados).isEqualTo(0)
        assertThat(m.fidelidad).isNull()
        assertThat(m.sincronia).isNull()
        assertThat(m.progreso.disponible).isFalse()
        assertThat(m.ventanas).hasSize(6)
        val faltan = FluidezSimulacion.entrada(geometria.cortes, 30, geometria.pasoCuadros, usPorCuadro, 2.5, Escenario(perdidos = setOf(5, 6, 7))).first
        val sin = FluidezEntrada(
            faltan.cortes, faltan.tPlayNs, faltan.tFinNs, faltan.presentaciones, emptyList(), 0, faltan.periodoNs, faltan.umbralPausaNs,
            faltan.pasoCuadros, faltan.usPorCuadroFuente, faltan.velocidad,
        )
        assertThat(FluidezEvaluacion.evaluar(sin).perdida.perdidosConfirmados).isEqualTo(3)
    }

    @Test
    fun elInformeJsonYElResumenSonCompletosYSinValoresInvalidos() {
        val m = medir(Escenario(paradas = listOf(primero[3] to 180L), perdidos = setOf(100)))
        val json = m.json()
        for (campo in listOf("corte", "resto", "restoEstable", "perdida", "arranque", "progreso", "sincroniaMotor", "fidelidadCodigo", "ventanas", "p95")) {
            assertThat(json).contains("\"$campo\"")
        }
        assertThat(json).doesNotContain("NaN")
        assertThat(json).doesNotContain("Infinity")
        assertThat(json.count { it == '{' }).isEqualTo(json.count { it == '}' })
        assertThat(json.count { it == '[' }).isEqualTo(json.count { it == ']' })
        assertThat(m.resumen()).contains("perdida[")
        assertThat(m.resumen()).contains("corte[")
        assertThat(m.escalares().keys).containsAtLeast("corte.p95", "resto.p95", "perdidos", "arranqueMs", "retraso.final", "sincronia.sesgo", "fidelidad.alineadosPct")
    }

    @Test
    fun lasMedicionesSonReproducibles() {
        val e = Escenario(paradas = listOf(primero[2] to 90L), perdidos = setOf(77, 300), lentitud = 0.003)
        assertWithMessage("misma entrada, mismo informe").that(medir(e).json()).isEqualTo(medir(e).json())
    }
}
