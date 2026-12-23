package dev.fotogramia.engine.timeline

import dev.fotogramia.engine.model.FrameGrid
import kotlin.math.roundToLong

/**
 * Modelo de la comparación A/B de la cadencia de la vista previa, sin dispositivo. Reproduce, con los
 * tiempos que ve Media3, qué cuadros cruzan la cadena de efectos de cada clip y qué sale al final en
 * cada variante de [CadenceStrategy]. No sustituye la medición en el S23: valida la lógica que sí se
 * conoce (el bytecode de Media3 1.11.1 y [CadenceFilter]) y deja explícito lo que solo el dispositivo
 * puede confirmar (ver `docs` de la comparación).
 */

/**
 * Copia del limitador de `SequenceRenderersFactory$TargetFrameRateHelper` (Media3 1.11.1, leído del
 * bytecode del AAR, no de su fuente):
 * - entrada del decodificador: un cuadro con tiempo menor que el esperado se marca "solo decodificar"
 *   (no llega al efecto), salvo que sea el último de la muestra; al aceptarlo, lo esperado avanza una
 *   duración de cuadro desde lo esperado (no desde el cuadro): el primero fija la rejilla;
 * - salida del decodificador: un cuadro con tiempo menor que el esperado de salida se omite; el
 *   primero que se presenta fija esa rejilla, que avanza solo con los presentados;
 * - `onPositionReset` olvida las dos rejillas; cambiar de elemento no.
 * La duración es `1_000_000 / frameRate` entera, como en Media3.
 */
class Media3EarlyLimiterModel(frameRate: Int) {

    private val deltaUs = 1_000_000L / frameRate
    private var nextInputUs = UNSET
    private var nextOutputUs = UNSET

    fun onPositionReset() {
        nextInputUs = UNSET
        nextOutputUs = UNSET
    }

    /** `true` si el cuadro entra al decodificador para presentarse; `false` si queda "solo decodificar". */
    fun admitInput(timeUs: Long, isLastSample: Boolean = false): Boolean {
        val early = nextInputUs != UNSET && timeUs < nextInputUs
        if (early && !isLastSample) return false
        nextInputUs = (if (nextInputUs == UNSET) timeUs else nextInputUs) + deltaUs
        return true
    }

    /** `true` si el cuadro decodificado se presenta; `false` si se omite a la salida. */
    fun admitOutput(timeUs: Long): Boolean {
        if (nextOutputUs != UNSET && timeUs < nextOutputUs) return false
        nextOutputUs = (if (nextOutputUs == UNSET) timeUs else nextOutputUs) + deltaUs
        return true
    }

    private companion object {
        const val UNSET = Long.MIN_VALUE
    }
}

/** Qué hace Media3 con el limitador al pasar de un elemento al siguiente. */
enum class ItemAnchor {
    /** El mismo renderizador sigue con el elemento siguiente: la rejilla del limitador continúa. */
    CONTINUOUS,

    /** Otro renderizador (con la precarga) o uno vuelto a habilitar: cada elemento fija su propia rejilla. */
    PER_ITEM,
}

/** Un corte de la secuencia: de [startUs] a [endUs] en la línea de tiempo y los tiempos de sus cuadros. */
class SimCut(val startUs: Long, val endUs: Long, val preroll: List<Long>, val visible: List<Long>)

/** Resultado de una variante sobre una lista de cortes. */
class SimResult(
    val strategy: CadenceStrategy,
    /** Cuadros que cruzaron la cadena de efectos de los clips (los que pagan escala y color). */
    val clipChainFrames: Int,
    /** Cuadros que perdió el limitador a la salida del decodificador tras aceptarlos a la entrada. */
    val lostAtDecoderOutput: Int,
    /** Tiempos de salida de cada corte, tal como los ve el reproductor. */
    val outputsByCut: List<List<Long>>,
    /** Tiempo del último cuadro que entró al reproductor de cada corte (el que debe cerrar el flujo). */
    val lastEnteredByCut: List<Long>,
    val cuts: List<SimCut>,
) {
    val outputs: List<Long> get() = outputsByCut.flatten()

    /** Todo flujo termina con una salida no anterior al último cuadro que entró. */
    val everyStreamCloses: Boolean
        get() = outputsByCut.indices.all { outputsByCut[it].isNotEmpty() && outputsByCut[it].max() >= lastEnteredByCut[it] }

    /** Distancias entre salidas consecutivas, en milisegundos. */
    val gapsMs: List<Double> get() = outputs.zipWithNext { a, b -> (b - a) / 1000.0 }

    val maxGapMs: Double get() = gapsMs.maxOrNull() ?: 0.0

    /** Huecos de más de 1,5 cuadros del lienzo: lo que el ojo ve como una pausa. */
    fun holes(frameUs: Long): Int = gapsMs.count { it * 1000 > frameUs * 3 / 2 }

    /** Salidas por segundo de línea de tiempo en la ventana de un segundo más llena. */
    fun peakFps(): Int {
        var best = 0
        var start = 0
        val times = outputs
        for (end in times.indices) {
            while (times[end] - times[start] >= 1_000_000) start++
            best = maxOf(best, end - start + 1)
        }
        return best
    }
}

object EarlyLimiterAb {

    /**
     * Cortes consecutivos como los de `FluidezPlan`: [count] cortes de la misma fuente de [sourceFps]
     * separados [separationS] segundos de fuente, acelerados [speed] veces, que juntos duran
     * [seconds] segundos en un lienzo de [canvasFps]. Los tiempos de cada cuadro son los de la fuente
     * redondeados a microsegundos, y luego los de la línea de tiempo (la división entre la velocidad),
     * como los entrega `SpeedChangingMediaSource`. Cada corte empieza a mitad de un GOP de [gopS]
     * segundos: los cuadros desde el anterior de referencia entran al decodificador como "solo
     * decodificar" (el preámbulo), con tiempo anterior al inicio.
     */
    fun cuts(
        count: Int = 7,
        seconds: Int = 15,
        canvasFps: Int = 30,
        sourceFps: Double = 60.0,
        speed: Double = 2.5,
        separationS: Double = 4.0,
        startS: Double = 1.5,
        gopS: Int = 1,
    ): List<SimCut> {
        val totalFrames = seconds * canvasFps
        val base = totalFrames / count
        val extra = totalFrames % count
        var sourceFrame = (startS * sourceFps).roundToLong()
        var cursorUs = 0L
        val cuts = ArrayList<SimCut>()
        for (i in 0 until count) {
            val outFrames = base + if (i < extra) 1 else 0
            val durationUs = outFrames * 1_000_000L / canvasFps
            val sourceDurationUs = (durationUs * speed).roundToLong()
            val sourceStartUs = sourceTime(sourceFrame, sourceFps)
            fun timeline(sourceFrameIndex: Long): Long =
                cursorUs + ((sourceTime(sourceFrameIndex, sourceFps) - sourceStartUs) / speed).roundToLong()
            val keyFrame = sourceFrame / (gopS * sourceFps.roundToLong()) * (gopS * sourceFps.roundToLong())
            val preroll = (keyFrame until sourceFrame).map(::timeline)
            val visible = generateSequence(sourceFrame) { it + 1 }
                .takeWhile { sourceTime(it, sourceFps) - sourceStartUs < sourceDurationUs }
                .map(::timeline).toList()
            cuts += SimCut(cursorUs, cursorUs + durationUs, preroll, visible)
            cursorUs += durationUs
            sourceFrame += (sourceDurationUs * sourceFps / 1_000_000.0).toLong() + (separationS * sourceFps).roundToLong()
        }
        return cuts
    }

    private fun sourceTime(frame: Long, fps: Double): Long = (frame * 1_000_000.0 / fps).roundToLong()

    /**
     * Pasa [cuts] por la variante [strategy] con la rejilla [grid] y, si lleva limitador temprano, el
     * [anchor] de Media3 entre elementos. [CadenceStrategy.EFFECT] no usa limitador: todo cuadro visible
     * cruza la cadena de efectos y lo decide [CadenceFilter].
     */
    fun run(cuts: List<SimCut>, strategy: CadenceStrategy, grid: FrameGrid, anchor: ItemAnchor = ItemAnchor.PER_ITEM): SimResult {
        val effect = if (strategy == CadenceStrategy.EARLY_ONLY) null else CadenceFilter(grid, cuts.map { it.endUs })
        val limiter = if (strategy.usesEarlyLimiter) Media3EarlyLimiterModel(grid.roundedFps) else null
        var chain = 0
        var lost = 0
        val outputsByCut = ArrayList<List<Long>>()
        val lastEntered = ArrayList<Long>()
        for (cut in cuts) {
            if (limiter != null && anchor == ItemAnchor.PER_ITEM) limiter.onPositionReset()
            // El preámbulo pasa por la entrada del limitador (fija o mueve la rejilla) pero nunca se presenta.
            if (limiter != null) cut.preroll.forEach { limiter.admitInput(it) }
            val outputs = ArrayList<Long>()
            var lastTime = Long.MIN_VALUE
            for (pts in cut.visible) {
                if (limiter != null) {
                    if (!limiter.admitInput(pts)) continue
                    if (!limiter.admitOutput(pts)) {
                        lost++
                        continue
                    }
                }
                chain++
                lastTime = pts
                val out = if (effect == null) pts else effect.admit(pts)
                if (out != null) outputs += out
            }
            outputsByCut += outputs
            lastEntered += lastTime
        }
        return SimResult(strategy, chain, lost, outputsByCut, lastEntered, cuts)
    }
}
