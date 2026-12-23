package dev.fotogramia.engine.rendering

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.engine.model.TextFrame
import org.junit.Test

/**
 * Coste medible del overlay de texto sin tocar `android.graphics`: se simula una línea de tiempo
 * cuadro a cuadro y se cuentan los cuadros que el planificador salta o rehace y los píxeles que
 * limpia y convierte, frente a lo que hacía el overlay anterior (limpiar y convertir el cuadro
 * entero en cada cuadro con texto activo).
 */
class TextRepaintPlannerTest {

    private val frameWidth = 1080
    private val frameHeight = 1920
    private val frameArea = frameWidth.toLong() * frameHeight

    private fun state(opacity: Float = 1f, dx: Float = 0f) = TextLayerState(
        motion = TextFrame(dx = dx),
        offsetX = 0f,
        offsetY = 0f,
        rotationDegrees = 0f,
        scale = 1f,
        opacity = opacity,
        highlighted = emptyList(),
    )

    private fun bounds(left: Int, top: Int, right: Int, bottom: Int) = PixelBounds(left, top, right, bottom)

    /** Simulación de un overlay: aplica el plan al planificador y lleva las cuentas. */
    private class Run(layerCount: Int) {
        val planner = TextRepaintPlanner(layerCount)
        val stats = TextOverlayStats()
        val plans = mutableListOf<RepaintPlan>()
        var boundsCalls = 0

        fun frame(states: Array<TextLayerState?>, boundsOf: (Int) -> PixelBounds?): RepaintPlan {
            val plan = planner.plan(states) { index -> boundsCalls++; boundsOf(index) }
            when (plan) {
                RepaintPlan.Unchanged -> stats.onUnchanged()
                is RepaintPlan.Redraw -> stats.onRedraw(plan.region, plan.layers.size)
            }
            plans += plan
            return plan
        }
    }

    @Test
    fun `un texto fijo de diez segundos se dibuja una vez y se borra una vez`() {
        val run = Run(1)
        val box = bounds(100, 1400, 980, 1600)
        val fps = 30
        val total = 14 * fps
        val startFrame = 2 * fps
        val endFrame = 12 * fps
        for (frame in 0 until total) {
            val active = frame in startFrame until endFrame
            run.frame(arrayOf(if (active) state() else null)) { box }
        }
        assertThat(run.stats.frames).isEqualTo(total)
        assertThat(run.stats.redrawnFrames).isEqualTo(2)
        assertThat(run.stats.unchangedFrames).isEqualTo(total - 2)
        // El overlay anterior procesaba el cuadro entero en cada uno de los 300 cuadros con texto.
        val legacyPixels = (endFrame - startFrame) * frameArea
        assertThat(run.stats.convertedPixels).isEqualTo(2 * box.area)
        assertThat(run.stats.convertedPixels.toDouble() / legacyPixels).isLessThan(0.001)
    }

    @Test
    fun `un fundido rehace un cuadro por paso y despues se queda quieto`() {
        val run = Run(1)
        val box = bounds(100, 1400, 980, 1600)
        val fadeFrames = 18
        for (frame in 0 until 90) {
            val opacity = if (frame < fadeFrames) frame / fadeFrames.toFloat() else 1f
            run.frame(arrayOf(state(opacity))) { box }
        }
        // 18 pasos del fundido (con límites fijos aquí) más el cuadro que llega a opacidad completa.
        assertThat(run.stats.redrawnFrames).isEqualTo(fadeFrames + 1)
        assertThat(run.stats.unchangedFrames).isEqualTo(90 - fadeFrames - 1)
    }

    @Test
    fun `una capa que sigue sin verse no obliga a rehacer nada`() {
        val run = Run(1)
        repeat(5) { assertThat(run.frame(arrayOf(state(opacity = 0f))) { null }).isEqualTo(RepaintPlan.Unchanged) }
        assertThat(run.plans).hasSize(5)
        // Cuando empieza a verse, hay que dibujarla; al dejar de verse, se borra su zona.
        val box = bounds(0, 0, 100, 50)
        val shown = run.frame(arrayOf(state(opacity = 1f))) { box } as RepaintPlan.Redraw
        assertThat(shown.region).isEqualTo(box)
        assertThat(shown.layers).containsExactly(0)
        val hidden = run.frame(arrayOf(null)) { null } as RepaintPlan.Redraw
        assertThat(hidden.region).isEqualTo(box)
        assertThat(hidden.layers).isEmpty()
    }

    @Test
    fun `dos capas separadas no se procesan entre si`() {
        val run = Run(2)
        val title = bounds(100, 100, 980, 300)
        val subtitle = bounds(100, 1500, 980, 1700)
        val boxes = listOf(title, subtitle)
        run.frame(arrayOf(state(), state(dx = 0f))) { boxes[it] }
        // Solo cambia el subtítulo: el título ni se limpia ni se vuelve a dibujar.
        val plan = run.frame(arrayOf(state(), state(dx = 0.1f))) { boxes[it] } as RepaintPlan.Redraw
        assertThat(plan.region).isEqualTo(subtitle)
        assertThat(plan.layers).containsExactly(1)
        assertThat(plan.region.area).isLessThan(frameArea / 10)
    }

    @Test
    fun `una capa fija que se solapa con la que cambia se redibuja en su orden`() {
        val run = Run(3)
        val back = bounds(0, 0, 500, 500)
        val front = bounds(400, 400, 900, 900)
        val far = bounds(1000, 1500, 1080, 1900)
        val boxes = listOf(back, front, far)
        run.frame(arrayOf(state(), state(), state())) { boxes[it] }
        // Cambia la del frente: la de atrás se solapa y debe volver a pintarse debajo; la lejana no.
        val plan = run.frame(arrayOf(state(), state(opacity = 0.5f), state())) { boxes[it] } as RepaintPlan.Redraw
        assertThat(plan.layers).containsExactly(0, 1).inOrder()
        assertThat(plan.region).isEqualTo(back.union(front))
    }

    @Test
    fun `la zona crece hasta incluir las capas que se tocan en cadena`() {
        val run = Run(3)
        val a = bounds(0, 0, 100, 100)
        val b = bounds(90, 0, 200, 100)
        val c = bounds(190, 0, 300, 100)
        val boxes = listOf(a, b, c)
        run.frame(arrayOf(state(), state(), state())) { boxes[it] }
        // Cambia c; b la toca, y a toca a b, así que las tres se rehacen en orden.
        val plan = run.frame(arrayOf(state(), state(), state(opacity = 0.5f))) { boxes[it] } as RepaintPlan.Redraw
        assertThat(plan.layers).containsExactly(0, 1, 2).inOrder()
        assertThat(plan.region).isEqualTo(bounds(0, 0, 300, 100))
    }

    @Test
    fun `al moverse una capa se limpia donde estaba y donde queda`() {
        val run = Run(1)
        val before = bounds(100, 100, 300, 200)
        val after = bounds(150, 120, 350, 220)
        run.frame(arrayOf(state(dx = 0f))) { before }
        val plan = run.frame(arrayOf(state(dx = 0.05f))) { after } as RepaintPlan.Redraw
        assertThat(plan.region).isEqualTo(before.union(after))
    }

    @Test
    fun `cuando una capa termina se limpia su zona y no se tocan las demas`() {
        val run = Run(2)
        val one = bounds(0, 0, 200, 100)
        val two = bounds(0, 1000, 200, 1100)
        val boxes = listOf(one, two)
        run.frame(arrayOf(state(), state())) { boxes[it] }
        val plan = run.frame(arrayOf(null, state())) { boxes[it] } as RepaintPlan.Redraw
        assertThat(plan.region).isEqualTo(one)
        assertThat(plan.layers).isEmpty()
    }

    @Test
    fun `solo se miden los limites de las capas que cambian`() {
        val run = Run(3)
        val boxes = listOf(bounds(0, 0, 10, 10), bounds(20, 0, 30, 10), bounds(40, 0, 50, 10))
        run.frame(arrayOf(state(), state(), state())) { boxes[it] }
        assertThat(run.boundsCalls).isEqualTo(3)
        run.frame(arrayOf(state(), state(), state())) { boxes[it] }
        assertThat(run.boundsCalls).isEqualTo(3)
        run.frame(arrayOf(state(), state(opacity = 0.5f), state())) { boxes[it] }
        assertThat(run.boundsCalls).isEqualTo(4)
    }

    @Test
    fun `tras reset todo se dibuja de nuevo`() {
        val run = Run(2)
        val boxes = listOf(bounds(0, 0, 100, 100), bounds(500, 500, 600, 600))
        run.frame(arrayOf(state(), state())) { boxes[it] }
        assertThat(run.frame(arrayOf(state(), state())) { boxes[it] }).isEqualTo(RepaintPlan.Unchanged)
        run.planner.reset()
        val plan = run.frame(arrayOf(state(), state())) { boxes[it] } as RepaintPlan.Redraw
        assertThat(plan.layers).containsExactly(0, 1).inOrder()
    }

    @Test
    fun `un subtitulo karaoke de diez segundos procesa una fraccion minima del cuadro`() {
        // Una palabra nueva cada 400 ms a 30 fps: el estado cambia en 1 de cada 12 cuadros.
        val run = Run(2)
        val title = bounds(100, 150, 980, 350)
        val subtitle = bounds(60, 1450, 1020, 1650)
        val boxes = listOf(title, subtitle)
        val frames = 300
        for (frame in 0 until frames) {
            val word = frame / 12
            run.frame(arrayOf(state(), state(dx = word * 0.001f))) { boxes[it] }
        }
        val legacy = frames * frameArea
        assertThat(run.stats.redrawnFrames).isEqualTo(1 + 24)
        assertWithMessage("fracción de píxeles convertidos frente al cuadro entero por cuadro")
            .that(run.stats.convertedPixels.toDouble() / legacy)
            .isLessThan(0.02)
    }

    @Test
    fun `los limites recortados al lienzo descartan lo que cae fuera`() {
        assertThat(bounds(-50, -20, 100, 80).clippedTo(1080, 1920)).isEqualTo(bounds(0, 0, 100, 80))
        assertThat(bounds(1000, 1900, 1200, 2100).clippedTo(1080, 1920)).isEqualTo(bounds(1000, 1900, 1080, 1920))
        assertThat(bounds(1100, 0, 1200, 100).clippedTo(1080, 1920)).isNull()
        assertThat(bounds(0, -100, 50, -1).clippedTo(1080, 1920)).isNull()
    }

    @Test
    fun `las cajas que solo se tocan por el borde no se solapan`() {
        assertThat(bounds(0, 0, 100, 100).intersects(bounds(100, 0, 200, 100))).isFalse()
        assertThat(bounds(0, 0, 100, 100).intersects(bounds(99, 99, 200, 200))).isTrue()
    }
}
