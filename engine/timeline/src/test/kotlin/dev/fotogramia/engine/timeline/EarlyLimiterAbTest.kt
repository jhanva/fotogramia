package dev.fotogramia.engine.timeline

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.FrameGrid
import org.junit.Test

/**
 * Comparación A/B de la cadencia de la vista previa, sin dispositivo: A (`effect`, actual), B
 * (`early+effect`) y C (`early`) con el caso de la fase 3: 7 cortes de una fuente de 60 cuadros a 2,5x en
 * un lienzo de 30, 15 s. Es un modelo (ver [Media3EarlyLimiterModel]); lo que decide la variante es la
 * medición en el S23.
 */
class EarlyLimiterAbTest {

    private val grid = FrameGrid(30, 1)
    private val frameUs = grid.frameDurationUs

    private fun run(strategy: CadenceStrategy, anchor: ItemAnchor = ItemAnchor.PER_ITEM, cuts: List<SimCut> = EarlyLimiterAb.cuts()) =
        EarlyLimiterAb.run(cuts, strategy, grid, anchor)

    @Test
    fun `el limitador temprano deja pasar un cuadro de cada cinco por la cadena de efectos de los clips`() {
        val a = run(CadenceStrategy.EFFECT)
        val b = run(CadenceStrategy.EARLY_AND_EFFECT)
        val c = run(CadenceStrategy.EARLY_ONLY)
        // 150 cuadros por segundo de entrada durante 15 s, frente a los 30 que el lienzo puede mostrar.
        assertThat(a.clipChainFrames).isEqualTo(2250)
        assertThat(b.clipChainFrames).isEqualTo(450)
        assertThat(c.clipChainFrames).isEqualTo(450)
        assertThat(a.clipChainFrames / b.clipChainFrames).isEqualTo(5)
    }

    @Test
    fun `cada variante entrega los cuadros del lienzo y ninguno de mas`() {
        for (anchor in ItemAnchor.values()) {
            for (strategy in CadenceStrategy.values()) {
                val r = run(strategy, anchor)
                // 450 cuadros del lienzo en 15 s; la variante actual suma el cuadro de cierre de cada corte.
                val extra = if (strategy == CadenceStrategy.EFFECT) 7 else 0
                assertThat(r.outputs.size).isAtMost(450 + extra)
                assertThat(r.outputs.size).isAtLeast(450 - 2)
                assertThat(r.peakFps()).isAtMost(31)
                assertThat(r.lostAtDecoderOutput).isEqualTo(0)
            }
        }
    }

    @Test
    fun `todas las variantes cierran el flujo de cada corte y los tiempos de salida crecen`() {
        // Es el defecto de los 4335 ms: sin una salida no anterior al ultimo cuadro que entro, Media3 no libera el decodificador.
        for (anchor in ItemAnchor.values()) {
            for (strategy in CadenceStrategy.values()) {
                val r = run(strategy, anchor)
                assertThat(r.everyStreamCloses).isTrue()
                assertThat(r.outputs).isInStrictOrder()
            }
        }
    }

    @Test
    fun `la variante de solo limitador no deja pausas visibles en el caso de referencia`() {
        for (anchor in ItemAnchor.values()) {
            val c = run(CadenceStrategy.EARLY_ONLY, anchor)
            assertThat(c.holes(frameUs)).isEqualTo(0)
            // Con la rejilla propia de cada elemento, el cambio de fase en un corte es de a lo sumo un cuadro de la fuente (1/5 de un cuadro del lienzo).
            assertThat(c.maxGapMs).isAtMost(frameUs * 6 / 5 / 1000.0 + 0.01)
        }
    }

    @Test
    fun `la variante de solo limitador no pierde cuadros ni pausa con cualquier fase de inicio en decimacion exacta`() {
        data class Case(val sourceFps: Double, val speed: Double, val canvasFps: Int, val ratio: Int)
        val cases = listOf(
            Case(60.0, 2.5, 30, 5), Case(59.94, 2.5, 30, 5), Case(60.0, 2.0, 24, 5), Case(120.0, 2.5, 60, 5),
            Case(60.0, 1.0, 30, 2), Case(60.0, 4.0, 30, 8),
        )
        val worst = HashMap<Pair<Case, ItemAnchor>, Double>()
        for (case in cases) {
            val g = FrameGrid(case.canvasFps, 1)
            for (anchor in ItemAnchor.values()) {
                var startS = 1.0
                while (startS < 3.0) {
                    val cuts = EarlyLimiterAb.cuts(canvasFps = case.canvasFps, sourceFps = case.sourceFps, speed = case.speed, startS = startS)
                    val r = EarlyLimiterAb.run(cuts, CadenceStrategy.EARLY_ONLY, g, anchor)
                    val label = "$case $anchor inicio=$startS"
                    assertWithLabel(label, r.lostAtDecoderOutput == 0)
                    assertWithLabel(label, r.everyStreamCloses)
                    worst[case to anchor] = maxOf(worst[case to anchor] ?: 0.0, r.maxGapMs)
                    // El cambio de fase de la rejilla del limitador en un corte retrasa su primer cuadro hasta (N-1)/N de un cuadro del lienzo.
                    assertWithLabel(label + " pausa=${r.maxGapMs}", r.maxGapMs * 1000 < 2 * g.frameDurationUs)
                    assertWithLabel(label, r.outputs.size == r.cuts.sumOf { it.visible.size / case.ratio + if (it.visible.size % case.ratio != 0) 1 else 0 })
                    startS += 0.0291
                }
            }
        }
        worst.forEach { (key, ms) -> println("INFORME_AB barrido ${key.first} ${key.second} pausaMaximaMs=${"%.1f".format(ms)}") }
    }

    @Test
    fun `la variante con efecto y limitador cierra y no pasa de dos cuadros entre salidas con cualquier fase`() {
        // Documenta el limite de B: el efecto vuelve a cuantificar cuadros que ya llegan a la frecuencia de la rejilla y,
        // según la fase, uno de cada tantos cambia de casilla: pausas de dos cuadros que C no tiene.
        var worstMs = 0.0
        var startS = 1.0
        while (startS < 3.0) {
            val r = EarlyLimiterAb.run(EarlyLimiterAb.cuts(startS = startS), CadenceStrategy.EARLY_AND_EFFECT, grid, ItemAnchor.CONTINUOUS)
            assertThat(r.everyStreamCloses).isTrue()
            assertThat(r.outputs).isInStrictOrder()
            worstMs = maxOf(worstMs, r.maxGapMs)
            startS += 0.0291
        }
        assertThat(worstMs).isAtMost(frameUs * 2 / 1000.0 + 0.01)
    }

    @Test
    fun `la variante actual no tiene pausas en ninguna fase y es la referencia de suavidad`() {
        var startS = 1.0
        while (startS < 3.0) {
            for (anchor in ItemAnchor.values()) {
                val r = EarlyLimiterAb.run(EarlyLimiterAb.cuts(startS = startS), CadenceStrategy.EFFECT, grid, anchor)
                assertThat(r.holes(frameUs)).isEqualTo(0)
                assertThat(r.everyStreamCloses).isTrue()
            }
            startS += 0.0291
        }
    }

    @Test
    fun `informe de la comparacion`() {
        // Lo que lee quien mide en el S23: el modelo, antes de tocar el dispositivo.
        println("INFORME_AB caso: 7 cortes, fuente 60 cuadros, 2,5x, lienzo 30, 15 s (modelo, no medición)")
        for (anchor in ItemAnchor.values()) {
            for (strategy in CadenceStrategy.values()) {
                val r = run(strategy, anchor)
                println(
                    "INFORME_AB ancla=$anchor variante=${strategy.id} cuadrosPorLaCadena=${r.clipChainFrames} " +
                        "salidas=${r.outputs.size} picoPorSegundo=${r.peakFps()} pausaMaximaMs=${"%.1f".format(r.maxGapMs)} " +
                        "pausasDeMasDeUnCuadroYMedio=${r.holes(frameUs)} cierraTodosLosFlujos=${r.everyStreamCloses}",
                )
            }
        }
    }

    private fun assertWithLabel(label: String, condition: Boolean) {
        if (!condition) throw AssertionError(label)
    }
}
