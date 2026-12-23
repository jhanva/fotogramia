package dev.fotogramia.engine.rendering

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.Karaoke
import dev.fotogramia.engine.model.KaraokeStyle
import dev.fotogramia.engine.model.KaraokeWord
import dev.fotogramia.engine.model.Keyframe
import dev.fotogramia.engine.model.TextAnimation
import dev.fotogramia.engine.model.TextAnimationType
import dev.fotogramia.engine.model.TextFrame
import dev.fotogramia.engine.model.TextLoopType
import dev.fotogramia.engine.model.TextSpec
import org.junit.Test

/**
 * El overlay de texto se salta los cuadros cuyo [TextLayerState] no cambió. Estas pruebas fijan
 * cuándo cambia y cuándo no: si el estado omitiera algo que altera el dibujo, el overlay dejaría
 * un cuadro desactualizado; si cambiara sin motivo, perdería el ahorro.
 */
class TextLayerStateTest {

    private val durationUs = 4_000_000L
    private val identity = ClipTransform.IDENTITY

    private fun state(spec: TextSpec, transform: ClipTransform = identity, timeUs: Long, duration: Long = durationUs) =
        TextLayerState.at(spec, transform, timeUs, duration)

    private fun frames(from: Long, to: Long, stepUs: Long = 33_333L) = generateSequence(from) { it + stepUs }.takeWhile { it <= to }.toList()

    @Test
    fun `un texto fijo tiene el mismo estado en todo el clip`() {
        val spec = TextSpec(content = "Hola mundo", strokeWidth = 0.05f, shadow = true, backgroundColor = 0x80000000.toInt())
        val first = state(spec, timeUs = 0)
        for (t in frames(0, durationUs - 1)) {
            assertWithMessage("t=$t").that(state(spec, timeUs = t)).isEqualTo(first)
        }
    }

    @Test
    fun `el fundido de entrada cambia cada cuadro y despues se queda quieto`() {
        val spec = TextSpec(content = "Hola", animationIn = TextAnimation(TextAnimationType.FADE, 600_000L))
        val during = frames(0, 599_999).map { state(spec, timeUs = it) }
        assertThat(during.toSet()).hasSize(during.size)
        val after = frames(600_000, durationUs - 1).map { state(spec, timeUs = it) }.toSet()
        assertThat(after).hasSize(1)
        assertThat(after.single().motion).isEqualTo(TextFrame.IDENTITY)
    }

    @Test
    fun `la salida solo cambia al final del clip`() {
        val spec = TextSpec(content = "Hola", animationOut = TextAnimation(TextAnimationType.RISE, 500_000L))
        val steady = frames(0, durationUs - 500_001).map { state(spec, timeUs = it) }.toSet()
        assertThat(steady).hasSize(1)
        val leaving = frames(durationUs - 499_000, durationUs - 1).map { state(spec, timeUs = it) }
        assertThat(leaving.toSet().size).isGreaterThan(1)
    }

    @Test
    fun `los bucles cambian el estado con el tiempo`() {
        for (loop in TextLoopType.entries) {
            val spec = TextSpec(content = "Hola", loop = loop)
            val seen = frames(0, durationUs - 1).map { state(spec, timeUs = it) }.toSet()
            assertWithMessage("$loop").that(seen.size).isGreaterThan(1)
        }
    }

    @Test
    fun `los keyframes cambian el estado solo entre el primero y el ultimo`() {
        val moving = identity.copy(
            offsetX = AnimatedValue(keyframes = listOf(Keyframe(1_000_000L, 0f), Keyframe(2_000_000L, 0.2f))),
            rotationDegrees = AnimatedValue(keyframes = listOf(Keyframe(1_000_000L, 0f), Keyframe(2_000_000L, 30f))),
        )
        val spec = TextSpec(content = "Hola")
        assertThat(frames(0, 1_000_000).map { state(spec, moving, it) }.toSet()).hasSize(1)
        assertThat(frames(1_033_333, 1_966_666).map { state(spec, moving, it) }.toSet().size).isGreaterThan(5)
        assertThat(frames(2_000_000, durationUs - 1).map { state(spec, moving, it) }.toSet()).hasSize(1)
    }

    @Test
    fun `la opacidad final combina la del clip y la de la animacion y se acota`() {
        val half = identity.copy(opacity = AnimatedValue.of(0.5f))
        val spec = TextSpec(content = "Hola", animationIn = TextAnimation(TextAnimationType.FADE, 1_000_000L))
        assertThat(state(spec, half, 500_000L).opacity).isWithin(1e-6f).of(0.25f)
        assertThat(state(spec, half, 2_000_000L).opacity).isWithin(1e-6f).of(0.5f)
        assertThat(state(spec, identity.copy(opacity = AnimatedValue.of(3f)), 2_000_000L).opacity).isEqualTo(1f)
        assertThat(state(spec, identity.copy(opacity = AnimatedValue.of(-1f)), 2_000_000L).opacity).isEqualTo(0f)
    }

    @Test
    fun `el karaoke cambia el estado al empezar cada palabra y no dentro de ella`() {
        val karaoke = Karaoke(
            words = listOf(
                KaraokeWord(0, 500_000, 0, 4),
                KaraokeWord(500_000, 1_000_000, 5, 10),
            ),
            style = KaraokeStyle.WORD,
        )
        val spec = TextSpec(content = "Hola mundo", karaoke = karaoke)
        val first = frames(0, 499_999).map { state(spec, timeUs = it) }.toSet()
        val second = frames(500_000, durationUs - 1).map { state(spec, timeUs = it) }.toSet()
        assertThat(first).hasSize(1)
        assertThat(second).hasSize(1)
        assertThat(first.single().highlighted).containsExactly(0 until 4)
        assertThat(second.single().highlighted).containsExactly(5 until 10)
    }

    @Test
    fun `el relleno karaoke acumula las palabras ya dichas`() {
        val karaoke = Karaoke(
            words = listOf(KaraokeWord(0, 500_000, 0, 4), KaraokeWord(500_000, 1_000_000, 5, 10)),
            style = KaraokeStyle.FILL,
        )
        val spec = TextSpec(content = "Hola mundo", karaoke = karaoke)
        assertThat(state(spec, timeUs = 700_000L).highlighted).containsExactly(0 until 4, 5 until 10).inOrder()
    }

    @Test
    fun `sin duracion no se aplica ninguna animacion`() {
        val spec = TextSpec(
            content = "Hola",
            animationIn = TextAnimation(TextAnimationType.FADE, 600_000L),
            loop = TextLoopType.PULSE,
        )
        val preview = frames(0, 2_000_000).map { state(spec, timeUs = it, duration = Long.MAX_VALUE) }.toSet()
        assertThat(preview).hasSize(1)
        assertThat(preview.single().motion).isEqualTo(TextFrame.IDENTITY)
    }

    @Test
    fun `el rango karaoke se recorta al largo del texto`() {
        val karaoke = Karaoke(words = listOf(KaraokeWord(0, 500_000, 0, 50)))
        val spec = TextSpec(content = "Hola", karaoke = karaoke)
        assertThat(state(spec, timeUs = 100_000L).highlighted).containsExactly(0 until 4)
    }
}
