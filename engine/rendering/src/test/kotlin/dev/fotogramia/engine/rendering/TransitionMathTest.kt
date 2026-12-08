package dev.fotogramia.engine.rendering

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.engine.model.TransitionType
import org.junit.Test

class TransitionMathTest {

    private val red = 0xFFFF0000.toInt()
    private val blue = 0xFF0000FF.toInt()
    private val aspect = 9f / 16f

    private fun at(type: TransitionType, p: Float, x: Float, y: Float) =
        TransitionMath.composite(type, p, x, y, aspect, { _, _ -> red }, { _, _ -> blue })

    /** Puntos en el centro de una rejilla, lejos de los bordes exactos. */
    private val grid = (0 until 9).flatMap { i -> (0 until 9).map { j -> (i + 0.5f) / 9f to (j + 0.5f) / 9f } }

    @Test
    fun `al empezar se ve el saliente y al terminar el entrante`() {
        for (type in TransitionType.entries) {
            for ((x, y) in grid) {
                assertWithMessage("$type inicio ($x, $y)").that(at(type, 0f, x, y)).isEqualTo(red)
                assertWithMessage("$type final ($x, $y)").that(at(type, 1f, x, y)).isEqualTo(blue)
            }
        }
    }

    @Test
    fun `el saliente queda opaco y solo el entrante decide lo que se ve`() {
        for (type in TransitionType.entries) {
            for (p in listOf(0.13f, 0.5f, 0.94f)) {
                for ((x, y) in grid) {
                    val out = TransitionMath.sample(type, false, p, x, y, aspect)
                    assertWithMessage("$type p=$p ($x, $y)").that(out.alpha).isEqualTo(1f)
                    assertWithMessage("$type p=$p ($x, $y) dentro").that(TransitionMath.inside(out.x, out.y)).isEqualTo(1f)
                }
            }
        }
    }

    @Test
    fun `direcciones de cortinillas, empujes y deslizamientos`() {
        // El nombre es el lado por el que entra el clip nuevo.
        assertThat(at(TransitionType.WIPE_LEFT, 0.5f, 0.25f, 0.5f)).isEqualTo(blue)
        assertThat(at(TransitionType.WIPE_LEFT, 0.5f, 0.75f, 0.5f)).isEqualTo(red)
        assertThat(at(TransitionType.WIPE_RIGHT, 0.5f, 0.75f, 0.5f)).isEqualTo(blue)
        assertThat(at(TransitionType.WIPE_UP, 0.5f, 0.5f, 0.25f)).isEqualTo(blue)
        assertThat(at(TransitionType.WIPE_DOWN, 0.5f, 0.5f, 0.75f)).isEqualTo(blue)
        assertThat(at(TransitionType.PUSH_LEFT, 0.5f, 0.25f, 0.5f)).isEqualTo(blue)
        assertThat(at(TransitionType.PUSH_RIGHT, 0.5f, 0.25f, 0.5f)).isEqualTo(red)
        assertThat(at(TransitionType.SLIDE_UP, 0.5f, 0.5f, 0.25f)).isEqualTo(blue)
        assertThat(at(TransitionType.SLIDE_DOWN, 0.5f, 0.5f, 0.25f)).isEqualTo(red)
    }

    @Test
    fun `el empuje mueve el saliente y el deslizamiento lo deja quieto`() {
        val pushed = TransitionMath.sample(TransitionType.PUSH_LEFT, false, 0.5f, 0.75f, 0.5f, aspect)
        assertThat(pushed.x).isWithin(1e-5f).of(0.25f)
        val covered = TransitionMath.sample(TransitionType.SLIDE_LEFT, false, 0.5f, 0.75f, 0.5f, aspect)
        assertThat(covered.x).isWithin(1e-5f).of(0.75f)
    }

    @Test
    fun `iris, reloj, zoom y persianas`() {
        assertThat(at(TransitionType.IRIS, 0.3f, 0.5f, 0.5f)).isEqualTo(blue)
        assertThat(at(TransitionType.IRIS, 0.3f, 0.05f, 0.05f)).isEqualTo(red)
        // A un cuarto de vuelta el reloj ha barrido el cuadrante superior derecho.
        assertThat(at(TransitionType.CLOCK, 0.3f, 0.7f, 0.2f)).isEqualTo(blue)
        assertThat(at(TransitionType.CLOCK, 0.3f, 0.3f, 0.2f)).isEqualTo(red)
        assertThat(at(TransitionType.ZOOM_IN, 0.5f, 0.5f, 0.5f)).isEqualTo(blue)
        assertThat(at(TransitionType.ZOOM_IN, 0.5f, 0.1f, 0.1f)).isEqualTo(red)
        // Alejar: el entrante empieza ampliado y aparece con un fundido.
        val zoomOut = TransitionMath.sample(TransitionType.ZOOM_OUT, true, 0f, 0.9f, 0.5f, aspect)
        assertThat(zoomOut.x).isWithin(1e-5f).of(0.5f + 0.4f / TransitionMath.ZOOM_OUT_START)
        assertThat(zoomOut.alpha).isEqualTo(0f)
        assertThat(TransitionMath.sample(TransitionType.ZOOM_OUT, true, 0.5f, 0.5f, 0.5f, aspect).alpha).isEqualTo(0.5f)
        val bar = 1f / TransitionMath.BLINDS
        assertThat(at(TransitionType.BLINDS, 0.5f, 0.5f, bar * 3 + bar * 0.25f)).isEqualTo(blue)
        assertThat(at(TransitionType.BLINDS, 0.5f, 0.5f, bar * 3 + bar * 0.75f)).isEqualTo(red)
    }

    @Test
    fun `fundido a color pasa por el color a mitad`() {
        assertThat(at(TransitionType.DIP_BLACK, 0.5f, 0.5f, 0.5f)).isEqualTo(0xFF000000.toInt())
        assertThat(at(TransitionType.DIP_WHITE, 0.5f, 0.5f, 0.5f)).isEqualTo(0xFFFFFFFF.toInt())
        val quarter = at(TransitionType.DIP_BLACK, 0.25f, 0.5f, 0.5f)
        assertThat((quarter shr 16) and 0xFF).isIn(120..135)
    }

    @Test
    fun `el pixelado agrupa muestras en bloques a mitad`() {
        val a = TransitionMath.sample(TransitionType.PIXELATE, true, 0.5f, 0.501f, 0.5f, aspect)
        val b = TransitionMath.sample(TransitionType.PIXELATE, true, 0.5f, 0.502f, 0.5f, aspect)
        assertThat(a.x).isEqualTo(b.x)
        val none = TransitionMath.sample(TransitionType.PIXELATE, true, 1f, 0.501f, 0.5f, aspect)
        assertThat(none.x).isEqualTo(0.501f)
    }

    @Test
    fun `el shader depende del orden del catalogo`() {
        // TransitionEffect agrupa los tipos por rangos de código: este orden no puede cambiar.
        val order = TransitionType.entries
        assertThat(order.indexOf(TransitionType.DIP_WHITE)).isLessThan(order.indexOf(TransitionType.WIPE_LEFT))
        assertThat(order.subList(order.indexOf(TransitionType.WIPE_LEFT), order.indexOf(TransitionType.PUSH_LEFT)))
            .containsExactly(
                TransitionType.WIPE_LEFT, TransitionType.WIPE_RIGHT, TransitionType.WIPE_UP, TransitionType.WIPE_DOWN,
                TransitionType.IRIS, TransitionType.CLOCK, TransitionType.BLINDS,
            ).inOrder()
        assertThat(order.indexOf(TransitionType.SLIDE_LEFT)).isEqualTo(order.indexOf(TransitionType.PUSH_LEFT) + 4)
        assertThat(order.indexOf(TransitionType.ZOOM_IN)).isEqualTo(order.indexOf(TransitionType.SLIDE_LEFT) + 4)
        assertThat(order.last()).isEqualTo(TransitionType.PIXELATE)
        assertThat(TransitionMath.affectsOutgoing(TransitionType.PUSH_UP)).isTrue()
        assertThat(TransitionMath.affectsOutgoing(TransitionType.SLIDE_UP)).isFalse()
    }
}
