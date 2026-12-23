package dev.fotogramia.engine.playback

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * Análisis de la medición de fluidez (fase 3, ver FluidezPlaybackTest). Este archivo no usa Android:
 * recibe marcas de tiempo ya medidas y las clasifica, de modo que la lógica se puede revisar sin
 * dispositivo (pruebas JVM en src/test). Todas las marcas están en nanosegundos de System.nanoTime()
 * (CLOCK_MONOTONIC), que es el mismo reloj en que SurfaceFlinger informa los instantes de presentación.
 * La medición ampliada (ventanas de corte, pérdida, progreso, sincronía, fidelidad) está en
 * FluidezMedicion.kt y parte de la misma entrada.
 */

/** Un corte del proyecto: tramo de la fuente y lugar que ocupa en la timeline. */
internal data class FluidezCorte(
    val indice: Int,
    /** Índice del primer cuadro de la fuente (el que lleva el código) usado por el corte. */
    val cuadroInicio: Int,
    /** Cuadros de la fuente que cubre el corte. */
    val cuadros: Int,
    val inicioProyectoUs: Long,
    val duracionProyectoUs: Long,
    /** Cuadros de salida (a la frecuencia del lienzo) que ocupa el corte; 0 si se calculan con el periodo. */
    val salidas: Int = 0,
) {
    /** El cuadro de la fuente pertenece al corte (con un cuadro de holgura por los bordes). */
    operator fun contains(cuadro: Int): Boolean = cuadro >= cuadroInicio - 1 && cuadro < cuadroInicio + cuadros + 1

    /** Cuadros de salida del corte a un periodo de [periodoNs]. */
    fun salidasA(periodoNs: Long): Int = if (salidas > 0) salidas else (duracionProyectoUs * 1000.0 / periodoNs).roundToInt()
}

/** Cuadro de la fuente que se vio en el visor, leído de su código, y el reloj de la posición del motor. */
internal class MuestraContenido(val tNs: Long, val cuadro: Int, val posicionMotorUs: Long)

/**
 * Código de cuadro pintado en la banda superior de cada cuadro de la fuente: 21 celdas
 * (blanco, negro, 16 bits, paridad, negro, blanco). Sobrevive al escalado y a la compresión porque
 * cada celda ocupa 1/21 del ancho; la paridad y los marcadores descartan lecturas corruptas.
 */
internal object FluidezCodigo {
    const val CELDAS = 21
    const val BITS = 16

    fun celdas(cuadro: Int): BooleanArray {
        require(cuadro in 0..0xFFFF) { "El cuadro $cuadro no cabe en 16 bits" }
        val celdas = BooleanArray(CELDAS)
        celdas[0] = true
        celdas[1] = false
        for (b in 0 until BITS) celdas[2 + b] = (cuadro shr (BITS - 1 - b)) and 1 == 1
        celdas[18] = Integer.bitCount(cuadro) % 2 == 1
        celdas[19] = false
        celdas[20] = true
        return celdas
    }

    /** Cuadro codificado en las [luminancias] (0 a 255) del centro de cada celda, o `null` si no es válido. */
    fun decodificar(luminancias: IntArray): Int? {
        if (luminancias.size != CELDAS) return null
        val blanco = luminancias[0]
        val negro = luminancias[1]
        if (blanco - negro < MIN_CONTRASTE) return null
        val umbral = (blanco + negro) / 2
        fun bit(i: Int) = luminancias[i] > umbral
        if (!bit(0) || bit(1) || bit(19) || !bit(20)) return null
        var valor = 0
        for (b in 0 until BITS) valor = (valor shl 1) or (if (bit(2 + b)) 1 else 0)
        if (bit(18) != (Integer.bitCount(valor) % 2 == 1)) return null
        return valor
    }

    fun luminancia(argb: Int): Int = (((argb shr 16) and 255) * 299 + ((argb shr 8) and 255) * 587 + (argb and 255) * 114) / 1000

    /** Lee el código de una fila de píxeles ARGB que abarca todo el ancho de la banda. */
    fun decodificarFila(pixeles: IntArray): Int? {
        if (pixeles.isEmpty()) return null
        val ancho = pixeles.size
        val luminancias = IntArray(CELDAS) { i -> luminancia(pixeles[((i + 0.5) * ancho / CELDAS).toInt().coerceIn(0, ancho - 1)]) }
        return decodificar(luminancias)
    }

    private const val MIN_CONTRASTE = 80
}

internal data class FluidezEstadistica(
    val n: Int,
    val media: Double,
    val p50: Double,
    val p90: Double,
    val p95: Double,
    val p99: Double,
    val max: Double,
    val desviacion: Double,
) {
    companion object {
        val VACIA = FluidezEstadistica(0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)

        fun de(valores: List<Double>): FluidezEstadistica {
            if (valores.isEmpty()) return VACIA
            val orden = valores.sorted()
            val media = orden.average()
            val varianza = orden.sumOf { (it - media) * (it - media) } / orden.size
            return FluidezEstadistica(
                orden.size, media, percentil(orden, 0.5), percentil(orden, 0.9), percentil(orden, 0.95), percentil(orden, 0.99),
                orden.last(), sqrt(varianza),
            )
        }

        /** Percentil por rango más cercano de una lista ya ordenada. */
        fun percentil(orden: List<Double>, p: Double): Double =
            if (orden.isEmpty()) 0.0 else orden[((orden.size - 1) * p).roundToInt().coerceIn(0, orden.size - 1)]
    }
}

internal enum class FuenteCadencia(val etiqueta: String) {
    /** Instantes en que SurfaceFlinger presentó cada cuadro de la capa del SurfaceView. */
    SURFACEFLINGER("S1 SurfaceFlinger"),

    /** Primer instante en que PixelCopy vio cada cuadro: resolución limitada por el muestreo. */
    PIXELCOPY("S2 PixelCopy"),
}

internal class FluidezEntrada(
    val cortes: List<FluidezCorte>,
    /** Instante en que se llamó a `play()`. */
    val tPlayNs: Long,
    /** Instante en que se dio por terminada la reproducción. */
    val tFinNs: Long,
    /** Instantes de presentación de SurfaceFlinger (S1), vacío si la señal no está disponible. */
    val presentaciones: LongArray,
    /** Lecturas válidas del código de cuadro (S2), vacío si no se muestreó. */
    val muestras: List<MuestraContenido>,
    /** Peticiones de PixelCopy hechas, válidas o no. */
    val intentosMuestreo: Int,
    val periodoNs: Long,
    val umbralPausaNs: Long,
    /** Cuadros de la fuente que avanza la reproducción por cuadro de salida (velocidad por fps de la fuente entre fps del lienzo). */
    val pasoCuadros: Double,
    val usPorCuadroFuente: Double,
    val velocidad: Double,
)

internal data class FluidezPausa(val inicioMs: Double, val duracionMs: Double, val zona: String)

/** Lo que ocurre alrededor del cambio entre el corte anterior y [corte]. */
internal data class FluidezLimite(val corte: Int, val maxIntervaloMs: Double, val pausa: Boolean)

internal data class FluidezTramo(val corte: Int, val presentados: Int, val p50Ms: Double, val maxMs: Double)

internal data class FluidezContenido(
    val lecturasValidas: Int,
    val intentos: Int,
    val tasaMuestreoHz: Double,
    val p90HuecoMs: Double,
    val cuadrosDistintos: Int,
    val cortesVistos: Int,
    /** Avances mayores que el esperado dentro de un corte: posibles cuadros perdidos (confirmar con S1). */
    val saltosAdelante: Int,
    val cuadrosSaltadosEstimados: Int,
    val retrocesos: Int,
    val fueraDeRango: Int,
    val derivaPosicionP50Ms: Double,
    val derivaPosicionP90Ms: Double,
)

internal data class FluidezInforme(
    val cadencia: FuenteCadencia,
    /** Los límites de corte se estimaron con la hora nominal porque no hubo lecturas de contenido. */
    val zonasNominales: Boolean,
    /** De `play()` al primer cuadro presentado (S1). */
    val arranqueS1Ms: Double?,
    /** De `play()` al primer cuadro con contenido distinto del inicial (S2). */
    val arranqueS2Ms: Double?,
    val presentados: Int,
    val esperados: Int,
    val fpsEfectivo: Double,
    val intervalos: FluidezEstadistica,
    val tirones: Int,
    val pausas: List<FluidezPausa>,
    val cuadrosPerdidosEstimados: Int,
    val limites: List<FluidezLimite>,
    val tramos: List<FluidezTramo>,
    val contenido: FluidezContenido?,
) {
    val pausasEnLimites: Int get() = pausas.count { it.zona.startsWith("corte") }
    val maxIntervaloEnLimitesMs: Double get() = limites.maxOfOrNull { it.maxIntervaloMs } ?: 0.0

    fun resumen(): String = buildString {
        fun f(v: Double?) = if (v == null) "n/d" else String.format(Locale.ROOT, "%.1f", v)
        append(String.format(Locale.ROOT, "cadencia=%s%s arranque[S1=%sms S2=%sms] ", cadencia.etiqueta, if (zonasNominales) "(zonas nominales)" else "", f(arranqueS1Ms), f(arranqueS2Ms)))
        append(String.format(Locale.ROOT, "presentados=%d/%d fps=%.2f ", presentados, esperados, fpsEfectivo))
        append(String.format(Locale.ROOT, "intervalo[p50=%.1f p90=%.1f p95=%.1f p99=%.1f max=%.1f desv=%.1f]ms ", intervalos.p50, intervalos.p90, intervalos.p95, intervalos.p99, intervalos.max, intervalos.desviacion))
        append(String.format(Locale.ROOT, "tirones=%d perdidosEst=%d pausas>=umbral=%d (en cortes=%d) ", tirones, cuadrosPerdidosEstimados, pausas.size, pausasEnLimites))
        append(String.format(Locale.ROOT, "maxEnLimites=%.1fms", maxIntervaloEnLimitesMs))
        contenido?.let {
            append(
                String.format(
                    Locale.ROOT,
                    " | contenido[lecturas=%d/%d %.0fHz huecoP90=%.1fms cortesVistos=%d saltos=%d(~%d cuadros) retrocesos=%d fuera=%d derivaUI p50=%.1f p90=%.1fms]",
                    it.lecturasValidas, it.intentos, it.tasaMuestreoHz, it.p90HuecoMs, it.cortesVistos, it.saltosAdelante,
                    it.cuadrosSaltadosEstimados, it.retrocesos, it.fueraDeRango, it.derivaPosicionP50Ms, it.derivaPosicionP90Ms,
                ),
            )
        }
    }

    fun detallePausas(): List<String> = pausas.map { String.format(Locale.ROOT, "pausa %.0fms a los %.0fms de play (%s)", it.duracionMs, it.inicioMs, it.zona) }

    fun detalleLimites(): List<String> = limites.map {
        String.format(Locale.ROOT, "límite al corte %d: intervalo máximo %.1fms%s", it.corte, it.maxIntervaloMs, if (it.pausa) " PAUSA" else "")
    }

    fun json(): String = buildString {
        fun n(v: Double?) = if (v == null) "null" else String.format(Locale.ROOT, "%.2f", v)
        append("{\"cadencia\":\"").append(cadencia.name).append("\",\"zonasNominales\":").append(zonasNominales)
        append(",\"arranqueS1Ms\":").append(n(arranqueS1Ms)).append(",\"arranqueS2Ms\":").append(n(arranqueS2Ms))
        append(",\"presentados\":").append(presentados).append(",\"esperados\":").append(esperados).append(",\"fps\":").append(n(fpsEfectivo))
        append(",\"intervaloMs\":{\"p50\":").append(n(intervalos.p50)).append(",\"p90\":").append(n(intervalos.p90))
        append(",\"p95\":").append(n(intervalos.p95))
        append(",\"p99\":").append(n(intervalos.p99)).append(",\"max\":").append(n(intervalos.max)).append(",\"desv\":").append(n(intervalos.desviacion)).append('}')
        append(",\"tirones\":").append(tirones).append(",\"perdidosEst\":").append(cuadrosPerdidosEstimados)
        append(",\"pausas\":[")
        append(pausas.joinToString(",") { "{\"inicioMs\":${n(it.inicioMs)},\"duracionMs\":${n(it.duracionMs)},\"zona\":\"${it.zona}\"}" })
        append("],\"limites\":[")
        append(limites.joinToString(",") { "{\"corte\":${it.corte},\"maxMs\":${n(it.maxIntervaloMs)},\"pausa\":${it.pausa}}" })
        append("],\"tramos\":[")
        append(tramos.joinToString(",") { "{\"corte\":${it.corte},\"n\":${it.presentados},\"p50Ms\":${n(it.p50Ms)},\"maxMs\":${n(it.maxMs)}}" })
        append(']')
        contenido?.let {
            append(",\"contenido\":{\"lecturas\":").append(it.lecturasValidas).append(",\"intentos\":").append(it.intentos)
            append(",\"hz\":").append(n(it.tasaMuestreoHz)).append(",\"huecoP90Ms\":").append(n(it.p90HuecoMs))
            append(",\"cortesVistos\":").append(it.cortesVistos).append(",\"saltos\":").append(it.saltosAdelante)
            append(",\"saltadosEst\":").append(it.cuadrosSaltadosEstimados).append(",\"retrocesos\":").append(it.retrocesos)
            append(",\"fuera\":").append(it.fueraDeRango).append(",\"derivaUiP50Ms\":").append(n(it.derivaPosicionP50Ms))
            append(",\"derivaUiP90Ms\":").append(n(it.derivaPosicionP90Ms)).append('}')
        }
        append('}')
    }
}

/**
 * Lo que sale de la entrada antes de clasificarla: las lecturas ordenadas, la primera lectura de cada
 * cuadro distinto, los instantes de presentación y el instante en que se vio por primera vez cada corte.
 * Lo comparten [FluidezAnalisis] y [FluidezEvaluacion].
 */
internal class FluidezBase(
    val entrada: FluidezEntrada,
    val validas: List<MuestraContenido>,
    /** Primera lectura de cada cuadro distinto, en orden de tiempo (la primera lectura siempre cuenta). */
    val nuevas: List<MuestraContenido>,
    /** La cadencia sale de S1; si no hay señal, de la primera lectura de cada cuadro (S2). */
    val usaS1: Boolean,
    /** Instantes de presentación dentro de [play, fin], ordenados. */
    val presentaciones: List<Long>,
    /** No hubo lecturas de contenido: [tCorte] son horas nominales. */
    val nominales: Boolean,
    /** Instante en que se vio por primera vez cada corte; -1 si no se vio. */
    val tCorte: LongArray,
    /** Instante en que se vio por última vez el último corte; Long.MAX_VALUE si no se llegó a ver. */
    val tFinContenido: Long,
    val totalUs: Long,
    val esperados: Int,
) {
    fun corteDe(cuadro: Int): Int = entrada.cortes.indexOfFirst { cuadro in it }

    companion object {
        fun de(e: FluidezEntrada): FluidezBase {
            val cortes = e.cortes
            val validas = e.muestras.sortedBy { it.tNs }
            val nuevas = ArrayList<MuestraContenido>()
            var anterior = -1
            for (m in validas) {
                if (m.cuadro != anterior) nuevas += m
                anterior = m.cuadro
            }
            val usaS1 = e.presentaciones.isNotEmpty()
            val bruto = if (usaS1) e.presentaciones.toList() else nuevas.map { it.tNs }
            val pres = bruto.filter { it >= e.tPlayNs && it <= e.tFinNs }.sorted()
            val totalUs = cortes.sumOf { it.duracionProyectoUs }
            val esperados = (totalUs * 1000.0 / e.periodoNs).roundToInt()
            fun corteDe(cuadro: Int): Int = cortes.indexOfFirst { cuadro in it }
            // Instante en que se vio por primera vez cada corte; si no hubo lecturas, el nominal.
            val nominales = nuevas.isEmpty()
            val tCorte = LongArray(cortes.size) { -1L }
            if (nominales) {
                val base = pres.firstOrNull() ?: e.tPlayNs
                cortes.forEachIndexed { i, c -> tCorte[i] = base + c.inicioProyectoUs * 1000 }
            } else {
                for (m in nuevas) {
                    val j = corteDe(m.cuadro)
                    if (j >= 0 && tCorte[j] < 0) tCorte[j] = m.tNs
                }
            }
            val tFinContenido = if (nominales) {
                (pres.firstOrNull() ?: e.tPlayNs) + totalUs * 1000
            } else {
                nuevas.lastOrNull { corteDe(it.cuadro) == cortes.lastIndex }?.tNs ?: Long.MAX_VALUE
            }
            return FluidezBase(e, validas, nuevas, usaS1, pres, nominales, tCorte, tFinContenido, totalUs, esperados)
        }
    }
}

internal object FluidezAnalisis {

    private const val NS_POR_MS = 1_000_000.0

    /** Un intervalo entre presentaciones mayor que esto sobre el periodo nominal ya es un tirón (cuadro repetido o perdido). */
    internal const val FACTOR_TIRON = 1.5

    /** Ventana inicial en que una pausa se atribuye al arranque. */
    private const val VENTANA_ARRANQUE_NS = 500_000_000L

    /** Margen entre la lectura de PixelCopy de un cuadro nuevo y su presentación. */
    private const val MARGEN_LIMITE_NS = 40_000_000L

    /**
     * Salida de `dumpsys SurfaceFlinger --latency <capa>`: la primera línea es el periodo de refresco
     * y cada una de las siguientes trae tres instantes (deseado, real y listo) de un cuadro. Se
     * devuelven el periodo y los instantes reales de presentación; los cuadros aún pendientes
     * (Long.MAX_VALUE) o sin presentar (0) se descartan. `null` si el texto no tiene ese formato.
     */
    fun parsearLatencia(texto: String): Pair<Long, List<Long>>? {
        val lineas = texto.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val periodo = lineas.firstOrNull()?.toLongOrNull() ?: return null
        val reales = lineas.drop(1).mapNotNull { linea ->
            val partes = linea.split(ESPACIOS)
            if (partes.size >= 3) partes[1].toLongOrNull() else null
        }.filter { it > 0 && it < Long.MAX_VALUE / 2 }
        return periodo to reales
    }

    private val ESPACIOS = Regex("\\s+")

    fun analizar(e: FluidezEntrada): FluidezInforme {
        val cortes = e.cortes
        val base = FluidezBase.de(e)
        val validas = base.validas
        val nuevas = base.nuevas
        val usaS1 = base.usaS1
        val pres = base.presentaciones
        val esperados = base.esperados
        val arranqueS1 = pres.firstOrNull()?.let { (it - e.tPlayNs) / NS_POR_MS }
        val primerAvance = cortes.firstOrNull()?.cuadroInicio
        val arranqueS2 = nuevas.firstOrNull { it.tNs >= e.tPlayNs && primerAvance != null && it.cuadro > primerAvance }
            ?.let { (it.tNs - e.tPlayNs) / NS_POR_MS }

        fun corteDe(cuadro: Int): Int = base.corteDe(cuadro)

        val nominales = base.nominales
        val tCorte = base.tCorte
        val tFinContenido = base.tFinContenido

        if (pres.size < 2) {
            return FluidezInforme(
                if (usaS1) FuenteCadencia.SURFACEFLINGER else FuenteCadencia.PIXELCOPY, nominales, arranqueS1, arranqueS2,
                pres.size, esperados, 0.0, FluidezEstadistica.VACIA, 0, emptyList(), 0, emptyList(), emptyList(), resumenContenido(e, nuevas, validas, cortes, ::corteDe),
            )
        }

        val intervalos = DoubleArray(pres.size - 1) { (pres[it + 1] - pres[it]) / NS_POR_MS }
        val periodoMs = e.periodoNs / NS_POR_MS
        val umbralMs = e.umbralPausaNs / NS_POR_MS
        val spanS = (pres.last() - pres.first()) / 1e9
        var tirones = 0
        var perdidos = 0
        intervalos.forEach { d ->
            if (d > periodoMs * FACTOR_TIRON) {
                if (d < umbralMs) tirones++
                perdidos += (d / periodoMs).roundToInt() - 1
            }
        }

        // Índice de la primera presentación de cada corte (el límite con el anterior).
        val inicioTramo = IntArray(cortes.size) { -1 }
        inicioTramo[0] = 0
        for (j in 1 until cortes.size) {
            if (tCorte[j] > 0) inicioTramo[j] = pres.indexOfFirst { it >= tCorte[j] - MARGEN_LIMITE_NS }.takeIf { it >= 0 } ?: -1
        }
        // Intervalos que rodean cada límite: dos antes y el que sigue a la primera presentación del corte.
        val limiteDe = IntArray(intervalos.size) { -1 }
        val limites = ArrayList<FluidezLimite>()
        for (j in 1 until cortes.size) {
            val k = inicioTramo[j]
            if (k < 0) continue
            val rango = (k - 2).coerceAtLeast(0)..k.coerceAtMost(intervalos.size - 1)
            var maximo = 0.0
            for (i in rango) {
                maximo = maxOf(maximo, intervalos[i])
                if (limiteDe[i] < 0) limiteDe[i] = j
            }
            limites += FluidezLimite(j, maximo, maximo >= umbralMs)
        }

        fun corteEn(t: Long): Int {
            var elegido = 0
            for (j in cortes.indices) if (tCorte[j] in 1..t) elegido = j
            return elegido
        }

        val pausas = ArrayList<FluidezPausa>()
        intervalos.forEachIndexed { i, d ->
            if (d < umbralMs) return@forEachIndexed
            val zona = when {
                limiteDe[i] >= 0 -> "corte ${limiteDe[i]}"
                pres[i] - pres.first() < VENTANA_ARRANQUE_NS -> "arranque"
                pres[i] >= tFinContenido -> "fin"
                else -> "intra corte ${corteEn(pres[i])}"
            }
            pausas += FluidezPausa((pres[i] - e.tPlayNs) / NS_POR_MS, d, zona)
        }

        val tramos = cortes.indices.mapNotNull { j ->
            val desde = inicioTramo[j]
            if (desde < 0) return@mapNotNull null
            val siguiente = (j + 1 until cortes.size).map { inicioTramo[it] }.firstOrNull { it >= 0 } ?: pres.size
            val hasta = minOf(siguiente, intervalos.size)
            if (hasta <= desde) return@mapNotNull null
            val dentro = intervalos.slice(desde until hasta).sorted()
            FluidezTramo(j, siguiente - desde, FluidezEstadistica.percentil(dentro, 0.5), dentro.last())
        }

        return FluidezInforme(
            cadencia = if (usaS1) FuenteCadencia.SURFACEFLINGER else FuenteCadencia.PIXELCOPY,
            zonasNominales = nominales,
            arranqueS1Ms = arranqueS1,
            arranqueS2Ms = arranqueS2,
            presentados = pres.size,
            esperados = esperados,
            fpsEfectivo = if (spanS > 0) (pres.size - 1) / spanS else 0.0,
            intervalos = FluidezEstadistica.de(intervalos.toList()),
            tirones = tirones,
            pausas = pausas,
            cuadrosPerdidosEstimados = perdidos,
            limites = limites,
            tramos = tramos,
            contenido = resumenContenido(e, nuevas, validas, cortes, ::corteDe),
        )
    }

    private fun resumenContenido(
        e: FluidezEntrada,
        nuevas: List<MuestraContenido>,
        validas: List<MuestraContenido>,
        cortes: List<FluidezCorte>,
        corteDe: (Int) -> Int,
    ): FluidezContenido? {
        if (e.intentosMuestreo == 0) return null
        val huecos = validas.zipWithNext { a, b -> (b.tNs - a.tNs) / NS_POR_MS }.sorted()
        val duracionS = if (validas.size >= 2) (validas.last().tNs - validas.first().tNs) / 1e9 else 0.0
        var saltos = 0
        var saltados = 0
        var retrocesos = 0
        var fuera = 0
        nuevas.zipWithNext().forEach { (a, b) ->
            val ca = corteDe(a.cuadro)
            val cb = corteDe(b.cuadro)
            when {
                ca < 0 || cb < 0 -> fuera++
                cb != ca -> if (cb != ca + 1) fuera++
                else -> {
                    val d = b.cuadro - a.cuadro
                    when {
                        d <= 0 -> retrocesos++
                        d > e.pasoCuadros + 1.0 -> {
                            saltos++
                            saltados += (d / e.pasoCuadros).roundToInt() - 1
                        }
                    }
                }
            }
        }
        val deriva = validas.mapNotNull { m ->
            val j = corteDe(m.cuadro)
            if (j < 0) return@mapNotNull null
            val c = cortes[j]
            val esperadoUs = c.inicioProyectoUs + (m.cuadro - c.cuadroInicio) * e.usPorCuadroFuente / e.velocidad
            abs(m.posicionMotorUs - esperadoUs) / 1000.0
        }.sorted()
        return FluidezContenido(
            lecturasValidas = validas.size,
            intentos = e.intentosMuestreo,
            tasaMuestreoHz = if (duracionS > 0) validas.size / duracionS else 0.0,
            p90HuecoMs = FluidezEstadistica.percentil(huecos, 0.9),
            cuadrosDistintos = nuevas.size,
            cortesVistos = nuevas.map { corteDe(it.cuadro) }.filter { it >= 0 }.distinct().size,
            saltosAdelante = saltos,
            cuadrosSaltadosEstimados = saltados,
            retrocesos = retrocesos,
            fueraDeRango = fuera,
            derivaPosicionP50Ms = FluidezEstadistica.percentil(deriva, 0.5),
            derivaPosicionP90Ms = FluidezEstadistica.percentil(deriva, 0.9),
        )
    }
}
