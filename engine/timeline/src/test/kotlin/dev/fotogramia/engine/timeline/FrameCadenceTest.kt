package dev.fotogramia.engine.timeline

import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.effect.GlShaderProgram
import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.FrameGrid
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Control de cadencia sobre los tiempos que Media3 entregaría. Cada caso genera los tiempos de
 * presentación de los cuadros de entrada (fuente por velocidad), los pasa por el filtro y comprueba
 * la rejilla de salida: tiempos exactos, sin cuadros más densos que la rejilla, sin deriva y con la
 * duración conservada.
 */
class FrameCadenceTest {

    /** Tiempos de entrada de un tramo: [sourceFps] por [speed] durante [durationUs] desde [startUs]. */
    private fun segment(startUs: Long, durationUs: Long, sourceFps: Double, speed: Double): List<Long> {
        val spacing = 1_000_000.0 / (sourceFps * speed)
        return generateSequence(0) { it + 1 }.map { startUs + (it * spacing).roundToLong() }.takeWhile { it < startUs + durationUs }.toList()
    }

    private fun run(grid: FrameGrid, input: List<Long>): List<Pair<Long, Long>> {
        val filter = CadenceFilter(grid)
        return input.mapNotNull { p -> filter.admit(p)?.let { p to it } }
    }

    private fun assertOnGrid(grid: FrameGrid, output: List<Long>) {
        output.forEach { t ->
            val slot = grid.slotAt(t, toleranceUs = 1)
            assertThat(t).isEqualTo(grid.timeUs(slot))
        }
        assertThat(output).isInStrictOrder()
    }

    /** Los siete recortes del caso medido: separados 3 s entre sí, 2 s cada uno a 2,5x sobre 59,65. */
    private val sevenCuts: List<Long> = (0 until 7).flatMap { cut -> segment(cut * 3_000_000L, 2_000_000L, 59.65, 2.5) }

    @Test
    fun `siete cortes de 59,65 a 2,5x se limitan a 30 sin pasar de la rejilla`() {
        val grid = FrameGrid(30, 1)
        assertThat(sevenCuts.size).isGreaterThan(2000) // 149 por segundo durante 14 s
        val result = run(grid, sevenCuts)
        val output = result.map { it.second }
        assertOnGrid(grid, output)
        // Cada tramo de 2 s aporta 60 cuadros de salida: nunca los 298 que entran.
        assertThat(output.size).isIn(com.google.common.collect.Range.closed(7 * 60 - 7, 7 * 60 + 7))
        // Dentro de un tramo, la separación entre salidas es un cuadro de la rejilla exacto.
        val gaps = output.zipWithNext { a, b -> b - a }
        gaps.filter { it < 1_000_000 }.forEach { assertThat(it).isIn(com.google.common.collect.Range.closed(33_333L, 33_334L)) }
        // El cuadro elegido está a menos de la mitad de una separación de entrada del instante de rejilla.
        result.forEach { (input, out) -> assertThat(abs(out - input)).isAtMost(7_000L) }
        // La velocidad real de salida nunca supera los 30 por segundo en ninguna ventana de un segundo.
        assertThat(maxFramesInAnyWindow(output, 1_000_000)).isAtMost(30)
    }

    @Test
    fun `los mismos siete cortes en una rejilla de 60 salen a 60`() {
        val grid = FrameGrid(60, 1)
        val output = run(grid, sevenCuts).map { it.second }
        assertOnGrid(grid, output)
        assertThat(output.size).isIn(com.google.common.collect.Range.closed(7 * 120 - 10, 7 * 120 + 10))
        output.zipWithNext { a, b -> b - a }.filter { it < 1_000_000 }
            .forEach { assertThat(it).isIn(com.google.common.collect.Range.closed(16_666L, 16_667L)) }
        assertThat(maxFramesInAnyWindow(output, 1_000_000)).isAtMost(60)
    }

    @Test
    fun `una fuente de 60 en una rejilla de 30 a velocidad normal pasa un cuadro de cada dos`() {
        val grid = FrameGrid(30, 1)
        val input = segment(0, 10_000_000, 60.0, 1.0)
        val result = run(grid, input)
        assertThat(result.size).isEqualTo(300)
        assertOnGrid(grid, result.map { it.second })
        // Los cuadros pares, sin desplazamiento: la salida coincide con el tiempo de entrada.
        result.forEach { (input, out) -> assertThat(abs(out - input)).isAtMost(1L) }
    }

    @Test
    fun `una fuente de 59,65 en una rejilla de 60 solo deja un hueco cada tres segundos`() {
        val grid = FrameGrid(60, 1)
        val input = segment(0, 30_000_000, 59.65, 1.0)
        val output = run(grid, input).map { it.second }
        assertOnGrid(grid, output)
        assertThat(output.size).isEqualTo(input.size) // nada se descarta: la fuente es más lenta que la rejilla
        val holes = output.zipWithNext { a, b -> b - a }.filter { it > 20_000 }
        assertThat(holes.size).isIn(com.google.common.collect.Range.closed(8, 11)) // 0,35 cuadros por segundo de desvío
        holes.forEach { assertThat(it).isIn(com.google.common.collect.Range.closed(33_332L, 33_335L)) }
    }

    @Test
    fun `las fracciones 60000 sobre 1001 a 30000 sobre 1001 mantienen la rejilla exacta`() {
        val grid = FrameGrid(30000, 1001)
        val input = segment(0, 60_000_000, 60000.0 / 1001, 1.0)
        val result = run(grid, input)
        assertThat(result.size).isIn(com.google.common.collect.Range.closed(1796, 1799)) // 60 s a 29,97
        assertOnGrid(grid, result.map { it.second })
        result.forEach { (input, out) -> assertThat(abs(out - input)).isAtMost(2L) }
        // El último tiempo es el cuadro exacto, sin deriva: ni un microsegundo de diferencia con n * 1001 / 30000.
        val last = result.last().second
        val slot = grid.slotAt(last, 1)
        assertThat(last).isEqualTo(grid.timeUs(slot))
        assertThat(abs(last - slot * 1_001_000.0 / 30).toLong()).isAtMost(1L)
    }

    @Test
    fun `una hora de 59,65 a 30 no acumula deriva`() {
        val grid = FrameGrid(30, 1)
        val filter = CadenceFilter(grid)
        val spacing = 1_000_000.0 / 59.65
        var count = 0L
        var lastOut = -1L
        var worst = 0L
        var index = 0L
        while (true) {
            val p = (index * spacing).roundToLong()
            if (p >= 3_600_000_000L) break
            filter.admit(p)?.let { out ->
                count++
                lastOut = out
                worst = maxOf(worst, abs(out - p))
            }
            index++
        }
        // 108 000 cuadros de rejilla en una hora: los de salida son los mismos que los de la rejilla.
        assertThat(count).isIn(com.google.common.collect.Range.closed(107_990L, 108_000L))
        assertThat(lastOut).isAtLeast(3_599_900_000L)
        assertThat(worst).isAtMost(17_000L) // media separación de entrada más media de rejilla en el peor caso
    }

    @Test
    fun `una rampa de velocidad nunca supera la rejilla y sigue el tiempo del clip`() {
        val grid = FrameGrid(30, 1)
        // 60 cuadros por segundo: 1x un segundo, sube a 3x, 3x un segundo, baja a 0,5x. Los tiempos siguen la curva.
        val input = ArrayList<Long>()
        var sourceUs = 0.0
        var clipUs = 0.0
        val stepUs = 200.0 // paso fino para integrar la velocidad
        fun speedAt(t: Double): Double = when {
            t < 1_000_000 -> 1.0
            t < 1_500_000 -> 1.0 + 2.0 * (t - 1_000_000) / 500_000
            t < 2_500_000 -> 3.0
            t < 3_000_000 -> 3.0 - 2.5 * (t - 2_500_000) / 500_000
            else -> 0.5
        }
        var nextFrameSource = 0.0
        val sourceFrameUs = 1_000_000.0 / 60
        while (clipUs < 5_000_000) {
            sourceUs += speedAt(clipUs) * stepUs
            clipUs += stepUs
            while (sourceUs >= nextFrameSource) {
                input += clipUs.roundToLong()
                nextFrameSource += sourceFrameUs
            }
        }
        val output = run(grid, input).map { it.second }
        assertOnGrid(grid, output)
        assertThat(maxFramesInAnyWindow(output, 1_000_000)).isAtMost(30)
        // Con la fuente más lenta que la rejilla (0,5x son 30 por segundo, justo la rejilla) no se pierden cuadros del tramo lento.
        val slow = input.filter { it >= 3_100_000 }
        val slowOut = output.filter { it >= 3_100_000 }
        assertThat(slowOut.size).isAtLeast(slow.size - 2)
        // Y en el tramo rápido cada salida es un cuadro de rejilla consecutivo, sin huecos.
        val fast = output.filter { it in 1_600_000..2_400_000 }
        fast.zipWithNext { a, b -> b - a }.forEach { assertThat(it).isIn(com.google.common.collect.Range.closed(33_333L, 33_334L)) }
    }

    @Test
    fun `una fuente mas lenta que la rejilla sale entera, sin duplicar ni perder cuadros`() {
        val grid = FrameGrid(30, 1)
        val input = segment(0, 10_000_000, 24.0, 1.0)
        val result = run(grid, input)
        assertThat(result.size).isEqualTo(input.size)
        assertOnGrid(grid, result.map { it.second })
        result.forEach { (input, out) -> assertThat(abs(out - input)).isAtMost(grid.frameDurationUs / 2 + 1) }
    }

    @Test
    fun `una fuente a la frecuencia de la rejilla y fuera de fase por medio cuadro no pierde cuadros`() {
        val grid = FrameGrid(30, 1)
        val noise = java.util.Random(7)
        // Ruido de un microsegundo en cada tiempo: el redondeo de cualquier fuente real.
        val same = (0 until 900).map { 16_667L + (it * 1_000_000.0 / 30).roundToLong() + noise.nextInt(3) - 1 }
        assertThat(run(grid, same)).hasSize(900)
        val double = (0 until 1800).map { 8_333L + (it * 1_000_000.0 / 60).roundToLong() + noise.nextInt(3) - 1 }
        assertThat(run(grid, double).size).isIn(com.google.common.collect.Range.closed(900, 901))
        val third = (0 until 1800).map { 5_555L + (it * 1_000_000.0 / 60).roundToLong() + noise.nextInt(3) - 1 }
        assertThat(run(grid, third).size).isIn(com.google.common.collect.Range.closed(900, 901))
    }

    @Test
    fun `tras un salto el primer cuadro siempre sale aunque su tiempo sea anterior`() {
        val grid = FrameGrid(30, 1)
        val filter = CadenceFilter(grid)
        assertThat(filter.admit(5_000_000)).isEqualTo(grid.timeUs(150))
        assertThat(filter.admit(2_000_000)).isNull() // sin reinicio, un tiempo que retrocede se descarta
        filter.reset()
        assertThat(filter.admit(2_000_000)).isEqualTo(grid.timeUs(60))
    }

    @Test
    fun `dos cuadros con el mismo tiempo dejan pasar solo uno`() {
        val filter = CadenceFilter(FrameGrid(30, 1))
        assertThat(filter.admit(0)).isEqualTo(0L)
        assertThat(filter.admit(0)).isNull()
        assertThat(filter.admit(33_333)).isEqualTo(33_333L)
        assertThat(filter.admit(33_333)).isNull()
    }

    @Test
    fun `el primer cuadro de un clip tras un hueco largo se coloca en su cuadro mas cercano`() {
        val filter = CadenceFilter(FrameGrid(30, 1))
        filter.admit(0)
        filter.admit(6_700)
        // 3 s después, en pleno cuadro 90 (tiempo 3 000 000 us) con un desfase de 5 ms.
        assertThat(filter.admit(3_005_000)).isEqualTo(3_000_000L)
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

    // --- El programa de Media3 ---

    private class Recorder : GlShaderProgram.InputListener, GlShaderProgram.OutputListener {
        val outputs = ArrayList<Pair<Int, Long>>()
        var processed = 0
        var ready = 0
        var ended = 0
        var flushed = 0

        override fun onReadyToAcceptInputFrame() { ready++ }
        override fun onInputFrameProcessed(textureInfo: GlTextureInfo) { processed++ }
        override fun onFlush() { flushed++ }
        override fun onOutputFrameAvailable(textureInfo: GlTextureInfo, presentationTimeUs: Long) {
            outputs += textureInfo.texId to presentationTimeUs
        }
        override fun onCurrentOutputStreamEnded() { ended++ }
    }

    private val provider: GlObjectsProvider = Proxy.newProxyInstance(
        GlObjectsProvider::class.java.classLoader, arrayOf(GlObjectsProvider::class.java),
    ) { _, method, _ -> error("El programa de cadencia no debe usar GL: ${method.name}") } as GlObjectsProvider

    private fun texture(id: Int) = GlTextureInfo(id, 0, 0, 1080, 1920)

    @Test
    fun `el programa descarta y reescribe tiempos sin tocar las texturas`() {
        val recorder = Recorder()
        val program = CadenceShaderProgram(CadenceFilter(FrameGrid(30, 1)))
        program.setInputListener(recorder)
        program.setOutputListener(recorder)
        // 149 por segundo durante un segundo: salen 30.
        val input = segment(0, 1_000_000, 59.65, 2.5)
        input.forEachIndexed { index, pts ->
            program.queueInputFrame(provider, texture(index), pts)
            // Media3 libera cada textura de salida cuando termina de usarla; las descartadas ya se avisaron.
            recorder.outputs.lastOrNull()?.let { (id, _) -> if (id == index) program.releaseOutputFrame(texture(id)) }
        }
        program.signalEndOfCurrentInputStream()
        assertThat(recorder.outputs.size).isIn(com.google.common.collect.Range.closed(29, 31))
        assertThat(recorder.outputs.map { it.second }).isInStrictOrder()
        recorder.outputs.forEach { (_, t) -> assertThat(t % 1 == 0L).isTrue() }
        assertThat(recorder.processed).isEqualTo(input.size) // todo cuadro de entrada queda procesado: descartado o liberado
        assertThat(recorder.ended).isEqualTo(1)
    }

    @Test
    fun `el programa reinicia la cadencia al vaciarse y el efecto comparte el estado entre programas`() {
        val effect = CadenceEffect(FrameGrid(30, 1))
        val first = Recorder()
        val a = effect.newProgram()
        a.setInputListener(first)
        a.setOutputListener(first)
        a.queueInputFrame(provider, texture(1), 0)
        a.queueInputFrame(provider, texture(2), 10_000) // misma casilla: se descarta
        assertThat(first.outputs.map { it.second }).containsExactly(0L)
        // Otro programa del mismo efecto (el siguiente elemento de la secuencia) continúa la rejilla.
        val second = Recorder()
        val b = effect.newProgram()
        b.setInputListener(second)
        b.setOutputListener(second)
        b.queueInputFrame(provider, texture(3), 20_000) // todavía la casilla 0: se descarta
        b.queueInputFrame(provider, texture(4), 33_333)
        assertThat(second.outputs.map { it.second }).containsExactly(33_333L)
        // Un salto vacía el estado: el cuadro anterior en el tiempo vuelve a salir.
        b.flush()
        assertThat(second.flushed).isEqualTo(1)
        b.queueInputFrame(provider, texture(5), 0)
        assertThat(second.outputs.map { it.second }).containsExactly(33_333L, 0L).inOrder()
    }
}
