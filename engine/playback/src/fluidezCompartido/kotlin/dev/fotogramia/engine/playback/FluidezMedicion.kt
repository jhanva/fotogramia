package dev.fotogramia.engine.playback

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Medición ampliada de la fluidez (fase 3). Parte de la misma [FluidezEntrada] que [FluidezAnalisis]
 * (instantes de presentación y lecturas del código de cuadro) y responde a seis preguntas separadas:
 *
 *  1. Cadencia: intervalos entre cuadros nuevos con p50, p95, p99 y máximo, separados en los que rodean
 *     a un corte (+-250 ms del instante en que se ve el corte) y el resto.
 *  2. Pérdida: cuadros de salida del objetivo (30 por segundo) que nunca se mostraron. Cada cuadro de
 *     salida corresponde a un cuadro de la fuente de una rejilla conocida (5 de 60 a 2,5x); los demás
 *     cuadros de la fuente los descarta el control de cadencia a propósito y no cuentan como pérdida.
 *  3. Arranque: de play() al primer cambio de contenido.
 *  4. Progreso: si el contenido va al paso del reloj (retraso acumulado, lo que añade cada corte).
 *  5. Sincronía: signo y dispersión de la posición del motor (el reloj del audio cuando lo hay)
 *     frente al contenido que se ve.
 *  6. Fidelidad del contenido: lecturas válidas, cuadros en la rejilla esperada, orden y cortes.
 *
 * Todo es lógica pura: se verifica en JVM con líneas de tiempo simuladas ([FluidezSimulacion]).
 */

internal data class FluidezOpciones(
    /** Mitad de la ventana alrededor de cada corte: un intervalo que la toca es "de corte". */
    val ventanaCorteMs: Long = 250,
    /** Tras el primer cambio de contenido, los intervalos que terminan en esta ventana son de arranque. */
    val ventanaArranqueMs: Long = 500,
    /** Cuadros de la fuente de diferencia con la rejilla esperada que aún se consideran alineados. */
    val toleranciaCuadros: Int = 1,
    /** El audio del proyecto suena: la posición del motor sigue al reloj de audio (ver [FluidezSincroniaPreview]). */
    val conAudio: Boolean = false,
)

/** Intervalos entre cuadros nuevos de un grupo (cortes, resto, todo), en milisegundos. */
internal data class FluidezClase(
    val nombre: String,
    val intervalos: FluidezEstadistica,
    val tirones: Int,
    val pausas: Int,
    val perdidosEst: Int,
    /** Tiempo total que cubren los intervalos del grupo. */
    val tiempoMs: Double,
)

internal data class FluidezPerdida(
    /** Hay lecturas de contenido: se clasifica por cuadro de salida. Sin ellas solo se cuenta. */
    val porCuadro: Boolean,
    val objetivoFps: Double,
    /** Cuadros de salida que debía mostrar el proyecto a [objetivoFps]. */
    val esperados: Int,
    /** Cuadros de salida de los que se vio un cuadro de la fuente. */
    val mostrados: Int,
    /** Cuadros de salida que faltan entre el primero y el último que se vieron, con el muestreador mirando. */
    val perdidosConfirmados: Int,
    /** Cuadros que faltan pero en un tramo en que el muestreador estuvo ciego (hueco de lecturas de un cuadro o más). */
    val perdidosNoObservables: Int,
    /** Cuadros que faltan después del último que se vio: la reproducción no llegó al final. */
    val colaSinMostrar: Int,
    /** Cuadros de más: otro cuadro de la fuente en una casilla ya mostrada, o fuera de la rejilla. */
    val extras: Int,
    /** Cuadros de la fuente que el control de cadencia descarta por diseño (no son pérdida). */
    val descartesIntencionales: Int,
    val perdidosEnVentanaCorte: Int,
    val perdidosEnResto: Int,
    val perdidosPorCorte: List<Int>,
) {
    val perdidaPct: Double get() = if (esperados > 0) 100.0 * perdidosConfirmados / esperados else 0.0
    val perdidaMaximaPct: Double get() = if (esperados > 0) 100.0 * (perdidosConfirmados + perdidosNoObservables) / esperados else 0.0
    val completa: Boolean get() = colaSinMostrar == 0
}

internal data class FluidezArranque(
    /** De play() a que el visor muestre el cuadro siguiente al inicial (casilla 1 en adelante). */
    val primerCambioMs: Double?,
    /** De play() a la primera presentación de SurfaceFlinger, si hay señal. */
    val primeraPresentacionS1Ms: Double?,
    /** De play() a que el contenido llegue a 500 ms de proyecto. */
    val contenido500Ms: Double?,
    /** De play() a que el contenido llegue a 1000 ms de proyecto. */
    val contenido1000Ms: Double?,
)

internal data class FluidezProgreso(
    val disponible: Boolean,
    /** Retraso del contenido respecto al reloj desde el primer cambio (ms, positivo = tarde). */
    val retraso: FluidezEstadistica,
    val retrasoFinalMs: Double,
    /** Retraso que añade el paso de cada corte (del último cuadro del anterior al primero del siguiente), cortes 1 en adelante. */
    val incrementoPorCorteMs: List<Double?>,
    val duracionObservadaMs: Double,
    val duracionNominalMs: Double,
    /** Duración nominal entre la observada: 1 es al paso del reloj, menos de 1 es más lenta que el tiempo real. */
    val velocidadRelativa: Double,
    /** (milisegundos de reloj desde el primer cambio, milisegundos de proyecto del último cuadro visto), uno por segundo. */
    val curva: List<Pair<Double, Double>>,
)

/**
 * Posición del motor frente al contenido visible. No es una medición de audio: con audio el reproductor
 * toma como reloj el del audio, así que esta diferencia es la mejor aproximación sin captura de audio
 * (ver [FluidezAudio] para la medición sobre archivo), y no incluye la latencia de la salida de sonido.
 */
internal data class FluidezSincroniaPreview(
    val lecturas: Int,
    val conAudio: Boolean,
    /** Mediana de (posición del motor - posición del contenido) en ms: positivo es el motor por delante. */
    val sesgoMs: Double,
    /** Percentil 95 de la desviación respecto al sesgo: lo que oscila además del desfase constante. */
    val variacionP95Ms: Double,
    val absP95Ms: Double,
    val absMaxMs: Double,
)

internal data class FluidezFidelidadCodigo(
    val intentos: Int,
    val lecturasValidas: Int,
    val cuadrosDistintos: Int,
    val alineados: Int,
    val fueraDeCorte: Int,
    val retrocesos: Int,
    val cortesVistos: Int,
    val cortesTotales: Int,
    val cortesEnOrden: Boolean,
) {
    val lecturasPct: Double get() = if (intentos > 0) 100.0 * lecturasValidas / intentos else 0.0
    val alineadosPct: Double get() = if (cuadrosDistintos > 0) 100.0 * alineados / cuadrosDistintos else 0.0
}

internal class FluidezMedicion(
    val cadencia: FuenteCadencia,
    val opciones: FluidezOpciones,
    /** Instante (ms desde play) de cada ventana de corte: (corte, desde, hasta). */
    val ventanas: List<Triple<Int, Double, Double>>,
    /** Hueco p90 entre lecturas: lo que resuelve la medición de tiempos con PixelCopy (0 si no hubo lecturas). */
    val resolucionP90Ms: Double,
    val todo: FluidezClase,
    val corte: FluidezClase,
    val resto: FluidezClase,
    /** El resto sin los intervalos de arranque. */
    val restoEstable: FluidezClase,
    val fpsEntregado: Double,
    val perdida: FluidezPerdida,
    val arranque: FluidezArranque,
    val progreso: FluidezProgreso,
    val sincronia: FluidezSincroniaPreview?,
    val fidelidad: FluidezFidelidadCodigo?,
) {
    fun resumen(): String = buildString {
        fun c(x: FluidezClase) = String.format(
            Locale.ROOT, "%s[n=%d p50=%.1f p95=%.1f p99=%.1f max=%.1f tir=%d pau=%d]", x.nombre, x.intervalos.n, x.intervalos.p50,
            x.intervalos.p95, x.intervalos.p99, x.intervalos.max, x.tirones, x.pausas,
        )
        append(String.format(Locale.ROOT, "%s resol.p90=%.1fms fps=%.2f | ", cadencia.etiqueta, resolucionP90Ms, fpsEntregado))
        append(c(corte)).append(' ').append(c(resto)).append(' ').append(c(restoEstable)).append(' ').append(c(todo))
        val p = perdida
        append(
            String.format(
                Locale.ROOT, " | perdida[%s esperados=%d mostrados=%d perdidos=%d (%.2f%%) noObservables=%d cola=%d extras=%d descartesIntencionales=%d enCorte=%d enResto=%d]",
                if (p.porCuadro) "por cuadro" else "solo conteo", p.esperados, p.mostrados, p.perdidosConfirmados, p.perdidaPct,
                p.perdidosNoObservables, p.colaSinMostrar, p.extras, p.descartesIntencionales, p.perdidosEnVentanaCorte, p.perdidosEnResto,
            ),
        )
        fun f(v: Double?) = if (v == null) "n/d" else String.format(Locale.ROOT, "%.1f", v)
        append(" | arranque[cambio=%sms s1=%sms c500=%sms c1000=%sms]".format(Locale.ROOT, f(arranque.primerCambioMs), f(arranque.primeraPresentacionS1Ms), f(arranque.contenido500Ms), f(arranque.contenido1000Ms)))
        val g = progreso
        if (g.disponible) {
            append(
                String.format(
                    Locale.ROOT, " | progreso[retraso p50=%.1f p95=%.1f max=%.1f final=%.1fms velocidad=%.4f dur=%.0f/%.0fms incPorCorte=%s]",
                    g.retraso.p50, g.retraso.p95, g.retraso.max, g.retrasoFinalMs, g.velocidadRelativa, g.duracionObservadaMs, g.duracionNominalMs,
                    g.incrementoPorCorteMs.joinToString(",") { f(it) },
                ),
            )
        }
        sincronia?.let {
            append(
                String.format(
                    Locale.ROOT, " | sincroniaMotor[%s sesgo=%.1f var.p95=%.1f abs.p95=%.1f abs.max=%.1fms n=%d]",
                    if (it.conAudio) "reloj de audio" else "sin audio", it.sesgoMs, it.variacionP95Ms, it.absP95Ms, it.absMaxMs, it.lecturas,
                ),
            )
        }
        fidelidad?.let {
            append(
                String.format(
                    Locale.ROOT, " | fidelidadCodigo[lecturas=%.1f%% alineados=%.1f%% (%d/%d) fueraDeCorte=%d retrocesos=%d cortes=%d/%d%s]",
                    it.lecturasPct, it.alineadosPct, it.alineados, it.cuadrosDistintos, it.fueraDeCorte, it.retrocesos, it.cortesVistos, it.cortesTotales,
                    if (it.cortesEnOrden) "" else " DESORDENADOS",
                ),
            )
        }
    }

    /** Valores sueltos para comparar corridas (media y rango entre ciclos): ver [FluidezComparacion]. */
    fun escalares(): Map<String, Double> = buildMap {
        put("corte.p50", corte.intervalos.p50)
        put("corte.p95", corte.intervalos.p95)
        put("corte.p99", corte.intervalos.p99)
        put("corte.max", corte.intervalos.max)
        put("corte.pausas", corte.pausas.toDouble())
        put("corte.tirones", corte.tirones.toDouble())
        put("resto.p50", resto.intervalos.p50)
        put("resto.p95", resto.intervalos.p95)
        put("resto.p99", resto.intervalos.p99)
        put("resto.max", resto.intervalos.max)
        put("resto.pausas", resto.pausas.toDouble())
        put("resto.tirones", resto.tirones.toDouble())
        put("restoEstable.p95", restoEstable.intervalos.p95)
        put("restoEstable.max", restoEstable.intervalos.max)
        put("todo.p95", todo.intervalos.p95)
        put("todo.max", todo.intervalos.max)
        put("todo.pausas", todo.pausas.toDouble())
        put("fps", fpsEntregado)
        put("perdidos", perdida.perdidosConfirmados.toDouble())
        put("perdidaPct", perdida.perdidaPct)
        put("perdidosNoObservables", perdida.perdidosNoObservables.toDouble())
        put("colaSinMostrar", perdida.colaSinMostrar.toDouble())
        put("extras", perdida.extras.toDouble())
        arranque.primerCambioMs?.let { put("arranqueMs", it) }
        if (progreso.disponible) {
            put("retraso.p95", progreso.retraso.p95)
            put("retraso.final", progreso.retrasoFinalMs)
            put("velocidadRelativa", progreso.velocidadRelativa)
            progreso.incrementoPorCorteMs.filterNotNull().maxOrNull()?.let { put("incrementoMaxCorteMs", it) }
        }
        sincronia?.let {
            put("sincronia.sesgo", it.sesgoMs)
            put("sincronia.variacionP95", it.variacionP95Ms)
            put("sincronia.absMax", it.absMaxMs)
        }
        fidelidad?.let {
            put("fidelidad.lecturasPct", it.lecturasPct)
            put("fidelidad.alineadosPct", it.alineadosPct)
        }
    }

    fun json(): String = buildString {
        fun n(v: Double?) = if (v == null) "null" else String.format(Locale.ROOT, "%.2f", v)
        fun c(x: FluidezClase) = "{\"n\":${x.intervalos.n},\"p50\":${n(x.intervalos.p50)},\"p95\":${n(x.intervalos.p95)},\"p99\":${n(x.intervalos.p99)}," +
            "\"max\":${n(x.intervalos.max)},\"tirones\":${x.tirones},\"pausas\":${x.pausas},\"perdidosEst\":${x.perdidosEst},\"tiempoMs\":${n(x.tiempoMs)}}"
        append("{\"cadencia\":\"").append(cadencia.name).append("\",\"ventanaCorteMs\":").append(opciones.ventanaCorteMs)
        append(",\"resolucionP90Ms\":").append(n(resolucionP90Ms)).append(",\"fps\":").append(n(fpsEntregado))
        append(",\"ventanas\":[").append(ventanas.joinToString(",") { "{\"corte\":${it.first},\"desdeMs\":${n(it.second)},\"hastaMs\":${n(it.third)}}" }).append(']')
        append(",\"todo\":").append(c(todo)).append(",\"corte\":").append(c(corte)).append(",\"resto\":").append(c(resto))
        append(",\"restoEstable\":").append(c(restoEstable))
        val p = perdida
        append(",\"perdida\":{\"porCuadro\":").append(p.porCuadro).append(",\"objetivoFps\":").append(n(p.objetivoFps))
        append(",\"esperados\":").append(p.esperados).append(",\"mostrados\":").append(p.mostrados)
        append(",\"perdidos\":").append(p.perdidosConfirmados).append(",\"perdidaPct\":").append(n(p.perdidaPct))
        append(",\"noObservables\":").append(p.perdidosNoObservables).append(",\"cola\":").append(p.colaSinMostrar)
        append(",\"extras\":").append(p.extras).append(",\"descartesIntencionales\":").append(p.descartesIntencionales)
        append(",\"enCorte\":").append(p.perdidosEnVentanaCorte).append(",\"enResto\":").append(p.perdidosEnResto)
        append(",\"porCorte\":[").append(p.perdidosPorCorte.joinToString(",")).append("]}")
        val a = arranque
        append(",\"arranque\":{\"primerCambioMs\":").append(n(a.primerCambioMs)).append(",\"s1Ms\":").append(n(a.primeraPresentacionS1Ms))
        append(",\"contenido500Ms\":").append(n(a.contenido500Ms)).append(",\"contenido1000Ms\":").append(n(a.contenido1000Ms)).append('}')
        val g = progreso
        append(",\"progreso\":{\"disponible\":").append(g.disponible)
        if (g.disponible) {
            append(",\"retrasoP50\":").append(n(g.retraso.p50)).append(",\"retrasoP95\":").append(n(g.retraso.p95))
            append(",\"retrasoMax\":").append(n(g.retraso.max)).append(",\"retrasoFinal\":").append(n(g.retrasoFinalMs))
            append(",\"velocidadRelativa\":").append(String.format(Locale.ROOT, "%.5f", g.velocidadRelativa))
            append(",\"duracionObservadaMs\":").append(n(g.duracionObservadaMs)).append(",\"duracionNominalMs\":").append(n(g.duracionNominalMs))
            append(",\"incrementoPorCorteMs\":[").append(g.incrementoPorCorteMs.joinToString(",") { n(it) }).append(']')
            append(",\"curva\":[").append(g.curva.joinToString(",") { "[${n(it.first)},${n(it.second)}]" }).append(']')
        }
        append('}')
        sincronia?.let {
            append(",\"sincroniaMotor\":{\"lecturas\":").append(it.lecturas).append(",\"conAudio\":").append(it.conAudio)
            append(",\"sesgoMs\":").append(n(it.sesgoMs)).append(",\"variacionP95Ms\":").append(n(it.variacionP95Ms))
            append(",\"absP95Ms\":").append(n(it.absP95Ms)).append(",\"absMaxMs\":").append(n(it.absMaxMs)).append('}')
        }
        fidelidad?.let {
            append(",\"fidelidadCodigo\":{\"intentos\":").append(it.intentos).append(",\"validas\":").append(it.lecturasValidas)
            append(",\"cuadrosDistintos\":").append(it.cuadrosDistintos).append(",\"alineados\":").append(it.alineados)
            append(",\"fueraDeCorte\":").append(it.fueraDeCorte).append(",\"retrocesos\":").append(it.retrocesos)
            append(",\"cortesVistos\":").append(it.cortesVistos).append(",\"cortesEnOrden\":").append(it.cortesEnOrden).append('}')
        }
        append('}')
    }
}

internal object FluidezEvaluacion {

    private const val NS_POR_MS = 1_000_000.0

    fun evaluar(e: FluidezEntrada, o: FluidezOpciones = FluidezOpciones()): FluidezMedicion {
        val b = FluidezBase.de(e)
        val cortes = e.cortes
        val periodoMs = e.periodoNs / NS_POR_MS
        val periodoUs = e.periodoNs / 1000.0
        val umbralMs = e.umbralPausaNs / NS_POR_MS
        val pres = b.presentaciones
        val rejilla = Rejilla.de(b, o)

        // Primer cambio de contenido: el primer cuadro de salida distinto del inicial que se ve tras play().
        val tAvance = rejilla.tObservado.entries.filter { it.key >= 1 && it.value >= e.tPlayNs }.minByOrNull { it.value }
        val tPrimerCambio = tAvance?.value

        // 1. Intervalos y su clasificación.
        val ventanaNs = o.ventanaCorteMs * 1_000_000L
        val ventanas = ArrayList<LongRange>()
        val ventanasInfo = ArrayList<Triple<Int, Double, Double>>()
        for (j in 1 until cortes.size) {
            if (b.tCorte[j] <= 0) continue
            ventanas += (b.tCorte[j] - ventanaNs)..(b.tCorte[j] + ventanaNs)
            ventanasInfo += Triple(j, (b.tCorte[j] - ventanaNs - e.tPlayNs) / NS_POR_MS, (b.tCorte[j] + ventanaNs - e.tPlayNs) / NS_POR_MS)
        }
        val limiteArranque = (tPrimerCambio ?: pres.firstOrNull() ?: e.tPlayNs) + o.ventanaArranqueMs * 1_000_000L
        val nIntervalos = (pres.size - 1).coerceAtLeast(0)
        fun enCorte(i: Int) = ventanas.any { pres[i] <= it.last && pres[i + 1] >= it.first }
        fun enArranque(i: Int) = pres[i + 1] <= limiteArranque
        fun clase(nombre: String, filtro: (Int) -> Boolean): FluidezClase {
            val valores = ArrayList<Double>()
            var tirones = 0
            var pausas = 0
            var perdidos = 0
            for (i in 0 until nIntervalos) {
                if (!filtro(i)) continue
                val d = (pres[i + 1] - pres[i]) / NS_POR_MS
                valores += d
                if (d > periodoMs * FluidezAnalisis.FACTOR_TIRON) {
                    if (d < umbralMs) tirones++
                    perdidos += (d / periodoMs).roundToInt() - 1
                }
                if (d >= umbralMs) pausas++
            }
            return FluidezClase(nombre, FluidezEstadistica.de(valores), tirones, pausas, perdidos, valores.sum())
        }
        val todo = clase("todo") { true }
        val corte = clase("corte") { enCorte(it) }
        val resto = clase("resto") { !enCorte(it) }
        val restoEstable = clase("restoEstable") { !enCorte(it) && !enArranque(it) }
        val spanS = if (pres.size >= 2) (pres.last() - pres.first()) / 1e9 else 0.0
        val fps = if (spanS > 0) (pres.size - 1) / spanS else 0.0

        // 2. Pérdida, 3. arranque, 4. progreso.
        val perdida = perdida(b, rejilla, ventanas, o)
        val arranque = FluidezArranque(
            primerCambioMs = tPrimerCambio?.let { (it - e.tPlayNs) / NS_POR_MS },
            primeraPresentacionS1Ms = if (b.usaS1) pres.firstOrNull()?.let { (it - e.tPlayNs) / NS_POR_MS } else null,
            contenido500Ms = rejilla.primeroConProyectoUs(500_000, periodoUs)?.let { (it - e.tPlayNs) / NS_POR_MS },
            contenido1000Ms = rejilla.primeroConProyectoUs(1_000_000, periodoUs)?.let { (it - e.tPlayNs) / NS_POR_MS },
        )
        val progreso = progreso(rejilla, tAvance?.key, tAvance?.value, periodoUs)

        // 5. Sincronía del motor con el contenido y 6. fidelidad del código.
        val sincronia = sincronia(b, o)
        val fidelidad = if (e.intentosMuestreo > 0) fidelidad(b, rejilla, o) else null
        val huecos = b.validas.zipWithNext { x, y -> (y.tNs - x.tNs) / NS_POR_MS }.sorted()
        return FluidezMedicion(
            cadencia = if (b.usaS1) FuenteCadencia.SURFACEFLINGER else FuenteCadencia.PIXELCOPY,
            opciones = o,
            ventanas = ventanasInfo,
            resolucionP90Ms = FluidezEstadistica.percentil(huecos, 0.9),
            todo = todo, corte = corte, resto = resto, restoEstable = restoEstable,
            fpsEntregado = fps,
            perdida = perdida, arranque = arranque, progreso = progreso, sincronia = sincronia, fidelidad = fidelidad,
        )
    }

    /**
     * Correspondencia entre los cuadros de la fuente que se vieron y los cuadros de salida que debía
     * mostrar el proyecto. El cuadro de salida k del corte j muestra el cuadro de la fuente
     * `cuadroInicio + fase + k * paso` (la fase es la que mide cada corte: la mediana del residuo de los
     * cuadros vistos respecto a la rejilla de paso), y los demás cuadros de la fuente son descartes del
     * control de cadencia.
     */
    internal class Rejilla(
        val entrada: FluidezEntrada,
        /** Cuadros de salida de cada corte. */
        val salidas: IntArray,
        /** Casilla global del primer cuadro de salida de cada corte. */
        val inicioGlobal: IntArray,
        /** Instante de la primera lectura de cada casilla global en que se vio, solo las de la rejilla (0 a total - 1). */
        val tObservado: Map<Int, Long>,
        /** Observaciones de cuadros distintos, con su casilla (puede estar fuera de rango) y si están alineadas. */
        val observaciones: List<Observacion>,
        val total: Int,
    ) {
        class Observacion(val tNs: Long, val cuadro: Int, val corte: Int, val k: Int, val casilla: Int, val alineada: Boolean)

        /** Instante en que se vio el primer cuadro de salida cuyo tiempo de proyecto es al menos [proyectoUs]. */
        fun primeroConProyectoUs(proyectoUs: Long, periodoUs: Double): Long? {
            val minimo = Math.ceil(proyectoUs / periodoUs).toInt()
            return tObservado.entries.filter { it.key >= minimo && it.value >= entrada.tPlayNs }.minByOrNull { it.key }?.value
        }

        /** Tiempo de proyecto (us) del cuadro de salida con la casilla global [g]. */
        fun proyectoUs(g: Int, periodoUs: Double): Double {
            val j = inicioGlobal.indexOfLast { it <= g }.coerceAtLeast(0)
            return entrada.cortes[j].inicioProyectoUs + (g - inicioGlobal[j]) * periodoUs
        }

        companion object {
            fun de(b: FluidezBase, o: FluidezOpciones): Rejilla {
                val e = b.entrada
                val cortes = e.cortes
                val salidas = IntArray(cortes.size) { cortes[it].salidasA(e.periodoNs) }
                val inicioGlobal = IntArray(cortes.size)
                for (j in 1 until cortes.size) inicioGlobal[j] = inicioGlobal[j - 1] + salidas[j - 1]
                val total = salidas.sum()
                val observaciones = ArrayList<Observacion>()
                val primeras = HashMap<Int, Long>()
                for (j in cortes.indices) {
                    val c = cortes[j]
                    val vistos = b.nuevas.filter { b.corteDe(it.cuadro) == j }
                    if (vistos.isEmpty()) continue
                    fun residuo(cuadro: Int): Double {
                        val d = cuadro - c.cuadroInicio
                        return d - e.pasoCuadros * Math.round(d / e.pasoCuadros)
                    }
                    val fase = vistos.map { residuo(it.cuadro) }.sorted().let { it[it.size / 2] }
                    for (m in vistos) {
                        val k = Math.round((m.cuadro - c.cuadroInicio - fase) / e.pasoCuadros).toInt()
                        val alineada = abs(residuo(m.cuadro) - fase) <= o.toleranciaCuadros + 1e-9
                        observaciones += Observacion(m.tNs, m.cuadro, j, k, inicioGlobal[j] + k, alineada)
                        val g = inicioGlobal[j] + k
                        if (k in 0 until salidas[j] && g !in primeras) primeras[g] = m.tNs
                    }
                }
                // El primer cuadro del primer corte es el que el visor ya muestra antes de play().
                if (cortes.isNotEmpty() && 0 !in primeras && total > 0) primeras[0] = e.tPlayNs
                return Rejilla(e, salidas, inicioGlobal, primeras, observaciones, total)
            }
        }
    }

    private fun perdida(b: FluidezBase, r: Rejilla, ventanas: List<LongRange>, o: FluidezOpciones): FluidezPerdida {
        val e = b.entrada
        val objetivo = 1e9 / e.periodoNs
        val descartes = e.cortes.sumOf { it.cuadros - it.salidasA(e.periodoNs) }.coerceAtLeast(0)
        if (b.nominales) {
            val mostrados = b.presentaciones.size.coerceAtMost(r.total)
            val faltan = (r.total - mostrados).coerceAtLeast(0)
            return FluidezPerdida(
                porCuadro = false, objetivoFps = objetivo, esperados = r.total, mostrados = mostrados, perdidosConfirmados = faltan,
                perdidosNoObservables = 0, colaSinMostrar = 0, extras = (b.presentaciones.size - r.total).coerceAtLeast(0),
                descartesIntencionales = descartes, perdidosEnVentanaCorte = 0, perdidosEnResto = faltan, perdidosPorCorte = emptyList(),
            )
        }
        val vistos = r.tObservado.keys.sorted()
        val ultimo = vistos.lastOrNull() ?: -1
        val lecturas = b.validas.map { it.tNs }
        var confirmados = 0
        var ciegos = 0
        var enVentana = 0
        val porCorte = IntArray(e.cortes.size)
        val extras = r.observaciones.count { it.k !in 0 until r.salidas[it.corte] } +
            r.observaciones.filter { it.k in 0 until r.salidas[it.corte] }.groupBy { it.casilla }.values.sumOf { it.size - 1 }
        for (g in 0..ultimo) {
            if (g in r.tObservado) continue
            val anterior = vistos.lastOrNull { it < g }
            val siguiente = vistos.first { it > g }
            val desde = anterior?.let { r.tObservado.getValue(it) } ?: e.tPlayNs
            val hasta = r.tObservado.getValue(siguiente)
            if (huecoMaximo(lecturas, desde, hasta) >= e.periodoNs) {
                ciegos++
            } else {
                confirmados++
                val j = r.inicioGlobal.indexOfLast { it <= g }.coerceAtLeast(0)
                porCorte[j]++
                if (ventanas.any { hasta >= it.first && desde <= it.last }) enVentana++
            }
        }
        return FluidezPerdida(
            porCuadro = true, objetivoFps = objetivo, esperados = r.total, mostrados = r.tObservado.size,
            perdidosConfirmados = confirmados, perdidosNoObservables = ciegos, colaSinMostrar = (r.total - 1 - ultimo).coerceAtLeast(0),
            extras = extras, descartesIntencionales = descartes, perdidosEnVentanaCorte = enVentana,
            perdidosEnResto = confirmados - enVentana, perdidosPorCorte = porCorte.toList(),
        )
    }

    /** Mayor separación entre dos lecturas consecutivas de [lecturas] (ordenadas) en [desde, hasta], contando los extremos. */
    private fun huecoMaximo(lecturas: List<Long>, desde: Long, hasta: Long): Long {
        var inicio = lecturas.binarySearch(desde).let { if (it >= 0) it else -it - 1 }
        var anterior = desde
        var maximo = 0L
        while (inicio < lecturas.size && lecturas[inicio] <= hasta) {
            maximo = maxOf(maximo, lecturas[inicio] - anterior)
            anterior = lecturas[inicio]
            inicio++
        }
        return maxOf(maximo, hasta - anterior)
    }

    private fun progreso(r: Rejilla, gAvance: Int?, tAvance: Long?, periodoUs: Double): FluidezProgreso {
        val vacio = FluidezProgreso(false, FluidezEstadistica.VACIA, 0.0, emptyList(), 0.0, 0.0, 0.0, emptyList())
        if (gAvance == null || tAvance == null) return vacio
        val visibles = r.tObservado.entries.filter { it.key >= gAvance && it.key >= 1 }.sortedBy { it.key }
        if (visibles.size < 2) return vacio
        val tRef = tAvance - (r.proyectoUs(gAvance, periodoUs) * 1000).toLong()
        fun retrasoMs(g: Int, t: Long) = (t - tRef - (r.proyectoUs(g, periodoUs) * 1000).toLong()) / NS_POR_MS
        val retrasos = visibles.map { retrasoMs(it.key, it.value) }
        val ultimo = visibles.last()
        val incrementos = (1 until r.entrada.cortes.size).map { j ->
            val primero = visibles.firstOrNull { it.key >= r.inicioGlobal[j] && it.key < r.inicioGlobal[j] + r.salidas[j] }
            val previo = visibles.lastOrNull { it.key < r.inicioGlobal[j] }
            if (primero == null || previo == null) null else retrasoMs(primero.key, primero.value) - retrasoMs(previo.key, previo.value)
        }
        val nominalMs = (r.proyectoUs(ultimo.key, periodoUs) - r.proyectoUs(gAvance, periodoUs)) / 1000.0
        val observadoMs = (ultimo.value - tAvance) / NS_POR_MS
        val curva = ArrayList<Pair<Double, Double>>()
        var s = 1000.0
        while (s <= observadoMs + 1.0) {
            val corte = visibles.lastOrNull { (it.value - tAvance) / NS_POR_MS <= s }
            if (corte != null) curva += s to r.proyectoUs(corte.key, periodoUs) / 1000.0
            s += 1000.0
        }
        return FluidezProgreso(
            disponible = true,
            retraso = FluidezEstadistica.de(retrasos),
            retrasoFinalMs = retrasos.last(),
            incrementoPorCorteMs = incrementos,
            duracionObservadaMs = observadoMs,
            duracionNominalMs = nominalMs,
            velocidadRelativa = if (observadoMs > 0) nominalMs / observadoMs else 0.0,
            curva = curva,
        )
    }

    private fun sincronia(b: FluidezBase, o: FluidezOpciones): FluidezSincroniaPreview? {
        val e = b.entrada
        val desvios = b.validas.mapNotNull { m ->
            val j = b.corteDe(m.cuadro)
            if (j < 0) return@mapNotNull null
            val c = e.cortes[j]
            val contenidoUs = c.inicioProyectoUs + (m.cuadro - c.cuadroInicio) * e.usPorCuadroFuente / e.velocidad
            (m.posicionMotorUs - contenidoUs) / 1000.0
        }
        if (desvios.isEmpty()) return null
        val orden = desvios.sorted()
        val sesgo = FluidezEstadistica.percentil(orden, 0.5)
        val variacion = desvios.map { abs(it - sesgo) }.sorted()
        val absolutos = desvios.map { abs(it) }.sorted()
        return FluidezSincroniaPreview(
            lecturas = desvios.size,
            conAudio = o.conAudio,
            sesgoMs = sesgo,
            variacionP95Ms = FluidezEstadistica.percentil(variacion, 0.95),
            absP95Ms = FluidezEstadistica.percentil(absolutos, 0.95),
            absMaxMs = absolutos.last(),
        )
    }

    private fun fidelidad(b: FluidezBase, r: Rejilla, o: FluidezOpciones): FluidezFidelidadCodigo {
        val e = b.entrada
        val cortes = e.cortes
        var retrocesos = 0
        var fuera = 0
        b.nuevas.zipWithNext().forEach { (x, y) ->
            val cx = b.corteDe(x.cuadro)
            val cy = b.corteDe(y.cuadro)
            when {
                cx < 0 || cy < 0 -> fuera++
                cy == cx && y.cuadro <= x.cuadro -> retrocesos++
                cy < cx -> retrocesos++
            }
        }
        if (b.nuevas.isNotEmpty() && b.corteDe(b.nuevas.first().cuadro) < 0) fuera++
        val vistos = b.nuevas.map { b.corteDe(it.cuadro) }.filter { it >= 0 }
        val orden = vistos.distinct()
        return FluidezFidelidadCodigo(
            intentos = e.intentosMuestreo,
            lecturasValidas = b.validas.size,
            cuadrosDistintos = r.observaciones.size,
            alineados = r.observaciones.count { it.alineada && it.k in 0 until r.salidas[it.corte] },
            fueraDeCorte = fuera,
            retrocesos = retrocesos,
            cortesVistos = orden.size,
            cortesTotales = cortes.size,
            cortesEnOrden = orden == orden.sorted(),
        )
    }
}
