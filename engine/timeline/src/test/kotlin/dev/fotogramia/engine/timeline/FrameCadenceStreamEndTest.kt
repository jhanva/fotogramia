package dev.fotogramia.engine.timeline

import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.effect.GlShaderProgram
import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.FrameGrid
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.math.roundToLong

/**
 * Cierre de flujo del control de cadencia en la vista previa. El reproductor de Media3 da por
 * terminado un elemento de la secuencia cuando sale un cuadro con tiempo no menor que el del último
 * cuadro que le entró, y no libera el decodificador del elemento hasta entonces. Con la rejilla, el
 * último cuadro de entrada de un corte se descartaba y el último de salida quedaba unos 27 ms antes:
 * en el S23, `FluidezPlaybackTest` se detenía en 4335 ms, el final del segundo corte, que es la
 * primera vez que hay que reutilizar un decodificador.
 */
class FrameCadenceStreamEndTest {

    /** Un corte de la secuencia: tiempo de línea de tiempo de inicio y de fin, y los tiempos de entrada. */
    private class Cut(val startUs: Long, val endUs: Long, val input: List<Long>)

    /**
     * Cortes consecutivos como los de `FluidezPlan`: [cuts] de [outputFramesPerCut] cuadros del lienzo
     * a [canvasFps], de una fuente de [sourceFps] a [speed]; los tiempos de entrada son los de la
     * línea de tiempo, uno cada `1 / (sourceFps * speed)`.
     */
    private fun cuts(count: Int, outputFramesPerCut: List<Int>, canvasFps: Int, sourceFps: Double, speed: Double): List<Cut> {
        val spacing = 1_000_000.0 / (sourceFps * speed)
        var start = 0L
        return (0 until count).map { i ->
            val duration = outputFramesPerCut[i] * 1_000_000L / canvasFps
            val input = generateSequence(0) { it + 1 }.map { start + (it * spacing).roundToLong() }.takeWhile { it < start + duration }.toList()
            Cut(start, start + duration, input).also { start += duration }
        }
    }

    private val fluidez = cuts(7, listOf(65, 65, 64, 64, 64, 64, 64), 30, 60.0, 2.5)

    private class Result(val inputUs: Long, val outputUs: Long?)

    private fun run(filter: CadenceFilter, cuts: List<Cut>): List<List<Result>> =
        cuts.map { cut -> cut.input.map { Result(it, filter.admit(it)) } }

    private fun List<Result>.kept() = filter { it.outputUs != null }.map { it.outputUs!! }

    @Test
    fun `sin cierre de flujo el ultimo cuadro de salida de cada corte queda antes que el ultimo de entrada`() {
        // Es la causa de la detención: el reproductor nunca ve un cuadro de salida que cierre el flujo.
        val result = run(CadenceFilter(FrameGrid(30, 1)), fluidez)
        result.forEach { cut ->
            assertThat(cut.kept().last()).isLessThan(cut.last().inputUs)
            assertThat(cut.last().outputUs).isNull()
        }
    }

    @Test
    fun `con cierre de flujo cada corte termina con una salida no anterior a la ultima entrada`() {
        val grid = FrameGrid(30, 1)
        val result = run(CadenceFilter(grid, fluidez.map { it.endUs }), fluidez)
        result.forEachIndexed { index, cut ->
            assertThat(cut.kept().last()).isAtLeast(cut.last().inputUs)
            // El cuadro que cierra el flujo sale siempre: nada de la salida llega después del final del corte.
            assertThat(cut.last().outputUs).isNotNull()
            assertThat(cut.kept().last()).isLessThan(fluidez[index].endUs)
        }
        val all = result.flatten().mapNotNull { it.outputUs }
        assertThat(all).isInStrictOrder()
    }

    @Test
    fun `el cierre solo añade un cuadro por flujo y el resto sigue la rejilla`() {
        val grid = FrameGrid(30, 1)
        val withEnds = run(CadenceFilter(grid, fluidez.map { it.endUs }), fluidez)
        val without = run(CadenceFilter(grid), fluidez)
        withEnds.indices.forEach { cut ->
            val expected = without[cut].kept()
            val actual = withEnds[cut].kept()
            // Salvo el cuadro de cierre, la salida es la misma que sin él: mismos cuadros y mismos tiempos.
            assertThat(actual.size).isIn(com.google.common.collect.Range.closed(expected.size, expected.size + 1))
            assertThat(actual.take(expected.size - 1)).isEqualTo(expected.take(expected.size - 1))
            // Los tiempos que no son el cierre están en la rejilla.
            actual.dropLast(1).forEach { t -> assertThat(t).isEqualTo(grid.timeUs(grid.slotAt(t, 1))) }
        }
        // Nunca más de un cuadro de más por segundo de línea de tiempo y nunca dos del mismo corte fuera de rejilla.
        val times = withEnds.flatten().mapNotNull { it.outputUs }
        assertThat(maxFramesInAnyWindow(times, 1_000_000)).isAtMost(31)
    }

    @Test
    fun `el primer cuadro del corte siguiente conserva su casilla despues del cierre`() {
        val grid = FrameGrid(30, 1)
        val result = run(CadenceFilter(grid, fluidez.map { it.endUs }), fluidez)
        for (index in 1 until result.size) {
            val first = result[index].first { it.outputUs != null }.outputUs!!
            assertThat(first).isEqualTo(grid.timeUs(grid.slotAt(first, 1)))
            assertThat(first).isGreaterThan(result[index - 1].kept().last())
            // Está a menos de un cuadro de la rejilla del inicio del corte.
            assertThat(first - fluidez[index].startUs).isAtMost(grid.frameDurationUs)
        }
    }

    @Test
    fun `una fuente de 59,65 y rejillas de 30 y 60 tambien cierran cada corte`() {
        for (canvasFps in listOf(30, 60)) {
            val grid = FrameGrid(canvasFps, 1)
            val cutList = cuts(5, listOf(canvasFps, canvasFps, canvasFps, canvasFps, canvasFps), canvasFps, 59.65, 2.5)
            val result = run(CadenceFilter(grid, cutList.map { it.endUs }), cutList)
            result.forEach { cut -> assertThat(cut.kept().last()).isAtLeast(cut.last().inputUs) }
            assertThat(result.flatten().mapNotNull { it.outputUs }).isInStrictOrder()
        }
    }

    @Test
    fun `una fuente mas lenta que la rejilla tambien cierra el flujo`() {
        val grid = FrameGrid(30, 1)
        val cutList = cuts(4, listOf(45, 45, 45, 45), 30, 24.0, 1.0)
        val result = run(CadenceFilter(grid, cutList.map { it.endUs }), cutList)
        result.forEach { cut ->
            assertThat(cut.kept().last()).isAtLeast(cut.last().inputUs)
            // Sin cuadros de más: cada entrada sale una sola vez.
            assertThat(cut.kept().size).isEqualTo(cut.size)
        }
    }

    @Test
    fun `una rampa que frena al final del corte tambien cierra el flujo`() {
        val grid = FrameGrid(30, 1)
        // Separación de entrada que crece un 8 % por cuadro hasta el final: el último hueco es mayor que los anteriores.
        val end = 2_000_000L
        val input = ArrayList<Long>()
        var t = 0.0
        var gap = 3_000.0
        while (t < end) {
            input += t.roundToLong()
            t += gap
            gap *= 1.08
        }
        val filter = CadenceFilter(grid, listOf(end))
        val results = input.map { Result(it, filter.admit(it)) }
        assertThat(results.kept().last()).isAtLeast(input.last())
    }

    @Test
    fun `un vaciado olvida tambien el ultimo tiempo de salida`() {
        val grid = FrameGrid(30, 1)
        val filter = CadenceFilter(grid, listOf(100_000L))
        assertThat(filter.admit(95_000)).isEqualTo(95_000) // cierra el flujo: sale con su propio tiempo
        filter.reset()
        // Tras un salto el primer cuadro sale aunque su tiempo sea anterior a la última salida.
        assertThat(filter.admit(0)).isEqualTo(0)
    }

    @Test
    fun `sin finales de flujo el filtro es el de siempre`() {
        val grid = FrameGrid(30, 1)
        val a = CadenceFilter(grid)
        val b = CadenceFilter(grid, emptyList())
        fluidez.flatMap { it.input }.forEach { assertThat(a.admit(it)).isEqualTo(b.admit(it)) }
    }

    @Test
    fun `los finales de la compilacion son los de las partes de video del carril`() {
        fun clip(id: String, start: Long, duration: Long) = Clip(id, "m", start, 0, duration)
        val segments = listOf(
            LaneSegment.Gap(0, 500_000),
            LaneSegment.Part(clip("a", 500_000, 1_000_000), 500_000, 1_500_000),
            LaneSegment.Part(clip("b", 1_500_000, 2_000_000), 1_500_000, 3_500_000),
        )
        assertThat(CompositionCompiler.partEnds(segments)).containsExactly(1_500_000L, 3_500_000L).inOrder()
    }

    // --- El programa de Media3 ---

    private class Recorder : GlShaderProgram.InputListener, GlShaderProgram.OutputListener {
        val outputs = ArrayList<Long>()
        var processed = 0
        var ended = 0
        override fun onReadyToAcceptInputFrame() = Unit
        override fun onInputFrameProcessed(textureInfo: GlTextureInfo) { processed++ }
        override fun onFlush() = Unit
        override fun onOutputFrameAvailable(textureInfo: GlTextureInfo, presentationTimeUs: Long) { outputs += presentationTimeUs }
        override fun onCurrentOutputStreamEnded() { ended++ }
    }

    private val provider: GlObjectsProvider = Proxy.newProxyInstance(
        GlObjectsProvider::class.java.classLoader, arrayOf(GlObjectsProvider::class.java),
    ) { _, method, _ -> error("El programa de cadencia no debe usar GL: ${method.name}") } as GlObjectsProvider

    @Test
    fun `el programa entrega a cada flujo un cuadro de cierre antes de avisar su final`() {
        val effect = CadenceEffect(FrameGrid(30, 1), fluidez.map { it.endUs })
        var texture = 0
        // Media3 crea un programa por elemento sobre el mismo estado del efecto.
        fluidez.forEach { cut ->
            val recorder = Recorder()
            val program = effect.newProgram()
            program.setInputListener(recorder)
            program.setOutputListener(recorder)
            cut.input.forEach { pts ->
                val info = GlTextureInfo(++texture, 0, 0, 1080, 1920)
                val before = recorder.outputs.size
                program.queueInputFrame(provider, info, pts)
                // Media3 libera la salida cuando termina de usarla; los descartados ya se avisaron al descartarlos.
                if (recorder.outputs.size > before) program.releaseOutputFrame(info)
            }
            program.signalEndOfCurrentInputStream()
            assertThat(recorder.outputs.last()).isAtLeast(cut.input.last())
            assertThat(recorder.ended).isEqualTo(1)
            // Todo cuadro de entrada queda procesado, el de cierre incluido.
            assertThat(recorder.processed).isEqualTo(cut.input.size)
        }
    }

    private fun maxFramesInAnyWindow(times: List<Long>, windowUs: Long): Int {
        var best = 0
        var start = 0
        for (end in times.indices) {
            while (times[end] - times[start] >= windowUs) start++
            best = maxOf(best, end - start + 1)
        }
        return best
    }
}
