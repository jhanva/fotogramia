package dev.fotogramia.engine.playback

import kotlin.math.roundToInt

/**
 * Línea de tiempo simulada para comprobar [FluidezAnalisis] y [FluidezEvaluacion] sin reproducir nada:
 * presentaciones a la cadencia nominal con un retraso inicial, paradas en cuadros concretos, cuadros
 * que no se presentan, lentitud sostenida y lecturas de contenido cada 8 ms. Cada corte empieza en el
 * cuadro de salida que sigue a los cuadros de los anteriores.
 */
internal object FluidezSimulacion {

    private const val DESALINEO_CUADROS = 2

    /** Qué le pasa a la reproducción simulada; todo en cero es una reproducción perfecta. */
    data class Escenario(
        /** (cuadro de salida, milisegundos de retraso antes de presentarlo). */
        val paradas: List<Pair<Int, Long>> = emptyList(),
        /** Cuadros de salida que no se presentan (el visor sigue mostrando el anterior). */
        val perdidos: Set<Int> = emptySet(),
        /** Cada periodo dura (1 + lentitud) veces lo nominal: 0,01 es un 1 % más lenta que el tiempo real. */
        val lentitud: Double = 0.0,
        /** La posición que publica el motor va este tiempo por delante del contenido visible (negativo, por detrás). */
        val desfaseMotorUs: Long = 0,
        /** Con `false` no hay señal de SurfaceFlinger: la cadencia sale de las lecturas. */
        val conS1: Boolean = true,
        /** Intervalos de tiempo desde `play()`, en ms, en que el muestreador no lee nada (para probar la ceguera). */
        val sinLecturas: List<LongRange> = emptyList(),
        /** Cuadros de la fuente que se suman al contenido que corresponde a cada cuadro de salida. */
        val fase: Int = 0,
        /** Cuadros de salida que muestran un cuadro de la fuente dos cuadros más allá de la rejilla (fuera de la tolerancia, sin cambiar de casilla). */
        val desalineados: Set<Int> = emptySet(),
        val lecturaCadaMs: Long = 8,
        val arranqueMs: Long = 0,
    )

    /**
     * [paradas]: (cuadro de salida, milisegundos de retraso antes de presentarlo). Devuelve la
     * entrada y el primer cuadro de salida de cada corte.
     */
    fun entrada(
        cortes: List<FluidezCorte>,
        fpsSalida: Int,
        arranqueMs: Long,
        paradas: List<Pair<Int, Long>>,
        pasoCuadros: Double,
        usPorCuadroFuente: Double,
        velocidad: Double,
    ): Pair<FluidezEntrada, IntArray> =
        entrada(cortes, fpsSalida, pasoCuadros, usPorCuadroFuente, velocidad, Escenario(paradas = paradas, arranqueMs = arranqueMs))

    fun entrada(
        cortes: List<FluidezCorte>,
        fpsSalida: Int,
        pasoCuadros: Double,
        usPorCuadroFuente: Double,
        velocidad: Double,
        escenario: Escenario,
    ): Pair<FluidezEntrada, IntArray> {
        val periodoNs = 1_000_000_000L / fpsSalida
        val tPlay = 1_000_000_000_000L
        val cuadrosPorCorte = cortes.map { it.salidasA(periodoNs) }
        val primerCuadro = IntArray(cortes.size)
        for (j in 1 until cortes.size) primerCuadro[j] = primerCuadro[j - 1] + cuadrosPorCorte[j - 1]
        val total = cuadrosPorCorte.sum()
        val presentacion = LongArray(total)
        val periodoSimulado = (periodoNs * (1.0 + escenario.lentitud)).toLong()
        var t = tPlay + escenario.arranqueMs * 1_000_000
        for (k in 0 until total) {
            escenario.paradas.filter { it.first == k }.forEach { t += it.second * 1_000_000 }
            presentacion[k] = t
            t += periodoSimulado
        }
        val visibles = (0 until total).filter { it !in escenario.perdidos }
        val muestras = ArrayList<MuestraContenido>()
        var s = tPlay
        val fin = presentacion.last() + 300_000_000L
        var cursor = -1
        while (s < fin) {
            // El cuadro está en el SurfaceView 10 ms antes de que SurfaceFlinger lo presente.
            while (cursor + 1 < visibles.size && presentacion[visibles[cursor + 1]] - 10_000_000L <= s) cursor++
            val msDesdePlay = (s - tPlay) / 1_000_000
            val ciega = escenario.sinLecturas.any { msDesdePlay in it }
            if (cursor >= 0 && !ciega) {
                val k = visibles[cursor]
                val j = cortes.indices.last { primerCuadro[it] <= k }
                var cuadro = cortes[j].cuadroInicio + ((k - primerCuadro[j]) * pasoCuadros).roundToInt() + escenario.fase
                if (k in escenario.desalineados) cuadro += DESALINEO_CUADROS
                val posicionUs = cortes[j].inicioProyectoUs + (cuadro - cortes[j].cuadroInicio) * usPorCuadroFuente / velocidad
                muestras += MuestraContenido(s, cuadro, posicionUs.toLong() + escenario.desfaseMotorUs)
            }
            s += escenario.lecturaCadaMs * 1_000_000L
        }
        val presentaciones = if (escenario.conS1) visibles.map { presentacion[it] }.toLongArray() else LongArray(0)
        val entrada = FluidezEntrada(
            cortes = cortes, tPlayNs = tPlay, tFinNs = fin, presentaciones = presentaciones, muestras = muestras,
            intentosMuestreo = muestras.size, periodoNs = periodoNs, umbralPausaNs = 100_000_000L,
            pasoCuadros = pasoCuadros, usPorCuadroFuente = usPorCuadroFuente, velocidad = velocidad,
        )
        return entrada to primerCuadro
    }
}
