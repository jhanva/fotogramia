package dev.fotogramia.feature.editor

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Interpolation
import dev.fotogramia.engine.model.Keyframe
import dev.fotogramia.engine.model.dbToGain
import org.junit.Test

/** Escala y edición de la curva de volumen (ADR-0026). */
class VolumeCurveTest {

    private val top = 0f
    private val bottom = 460f
    private val clip = Clip("a", "m", 0, 0, 10_000_000)

    @Test
    fun `la escala va de +6 dB arriba a silencio abajo`() {
        assertThat(VolumeCurve.yOf(Clip.MAX_VOLUME, top, bottom)).isWithin(0.01f).of(top)
        assertThat(VolumeCurve.yOf(0f, top, bottom)).isWithin(0.01f).of(bottom)
        assertThat(VolumeCurve.gainAt(bottom, top, bottom)).isEqualTo(0f)
        assertThat(VolumeCurve.gainAt(top, top, bottom)).isWithin(1e-4f).of(Clip.MAX_VOLUME)
        // Ida y vuelta: -12 dB.
        val gain = dbToGain(-12f)
        assertThat(VolumeCurve.gainAt(VolumeCurve.yOf(gain, top, bottom), top, bottom)).isWithin(1e-4f).of(gain)
        // Más altura es más volumen.
        assertThat(VolumeCurve.yOf(0.5f, top, bottom)).isGreaterThan(VolumeCurve.yOf(1f, top, bottom))
    }

    @Test
    fun `cerca de 0 dB se pega a la unidad`() {
        val unity = VolumeCurve.yOf(1f, top, bottom)
        val nearby = VolumeCurve.yOf(dbToGain(0.5f), top, bottom)
        assertThat(VolumeCurve.gainAt(nearby, top, bottom)).isEqualTo(1f)
        assertThat(VolumeCurve.gainAt(nearby, top, bottom, snap = false)).isGreaterThan(1f)
        assertThat(VolumeCurve.isUnity(VolumeCurve.gainAt(unity, top, bottom))).isTrue()
        val far = VolumeCurve.yOf(dbToGain(-3f), top, bottom)
        assertThat(VolumeCurve.gainAt(far, top, bottom)).isWithin(1e-3f).of(dbToGain(-3f))
    }

    @Test
    fun `la lectura muestra dB y porcentaje`() {
        assertThat(VolumeCurve.label(1f)).isEqualTo("0.0 dB · 100 %")
        assertThat(VolumeCurve.label(0.5f)).isEqualTo("-6.0 dB · 50 %")
        assertThat(VolumeCurve.label(2f)).isEqualTo("+6.0 dB · 200 %")
        assertThat(VolumeCurve.label(0f)).isEqualTo("Silencio")
    }

    @Test
    fun `añadir un punto no cambia el sonido`() {
        val ramp = AnimatedValue(keyframes = listOf(Keyframe(0, 1f), Keyframe(4_000_000, 0.2f)))
        val added = VolumeCurve.addPoint(ramp, 2_000_000)
        assertThat(added.keyframes).hasSize(3)
        for (t in listOf(0L, 1_000_000L, 2_000_000L, 3_000_000L, 4_000_000L)) {
            assertThat(added.valueAt(t)).isWithin(1e-5f).of(ramp.valueAt(t))
        }
        // Sobre un volumen constante, el primer punto conserva el valor.
        val first = VolumeCurve.addPoint(AnimatedValue.of(0.7f), 1_000_000)
        assertThat(first.keyframes).containsExactly(Keyframe(1_000_000, 0.7f))
    }

    @Test
    fun `mover un punto no pasa a sus vecinos ni sale del clip`() {
        val volume = AnimatedValue(
            keyframes = listOf(Keyframe(1_000_000, 1f), Keyframe(3_000_000, 0.5f, Interpolation.EaseInOut), Keyframe(5_000_000, 1f)),
        )
        val (moved, time) = VolumeCurve.movePoint(volume, 3_000_000, 3_500_000, 0.25f, clip.timelineDurationUs)
        assertThat(time).isEqualTo(3_500_000)
        assertThat(moved.keyframes[1]).isEqualTo(Keyframe(3_500_000, 0.25f, Interpolation.EaseInOut))

        val (blocked, blockedTime) = VolumeCurve.movePoint(volume, 3_000_000, 9_000_000, 0.5f, clip.timelineDurationUs)
        assertThat(blockedTime).isEqualTo(5_000_000 - VolumeCurve.MIN_GAP_US)
        assertThat(blocked.keyframes.map { it.timeUs }).isInOrder()

        val (_, edgeTime) = VolumeCurve.movePoint(volume, 5_000_000, 20_000_000, 1f, clip.timelineDurationUs)
        assertThat(edgeTime).isEqualTo(clip.timelineDurationUs)
        val (_, startTime) = VolumeCurve.movePoint(volume, 1_000_000, -5, 1f, clip.timelineDurationUs)
        assertThat(startTime).isEqualTo(0)
        // La ganancia no pasa del máximo.
        val (loud, _) = VolumeCurve.movePoint(volume, 1_000_000, 1_000_000, 9f, clip.timelineDurationUs)
        assertThat(loud.keyframes[0].value).isEqualTo(Clip.MAX_VOLUME)
    }

    @Test
    fun `quitar el ultimo punto deja el volumen constante`() {
        val one = AnimatedValue(keyframes = listOf(Keyframe(2_000_000, 0.3f)))
        val removed = VolumeCurve.removePoint(one, 2_000_000)
        assertThat(removed.isAnimated).isFalse()
        assertThat(removed.constant).isEqualTo(0.3f)
    }

    @Test
    fun `el toque encuentra el punto mas cercano`() {
        val volume = AnimatedValue(keyframes = listOf(Keyframe(1_000_000, 1f), Keyframe(2_000_000, 1f)))
        val xOf = { t: Long -> t / 10_000f }
        val yOf = { g: Float -> VolumeCurve.yOf(g, top, bottom) }
        val y = yOf(1f)
        assertThat(VolumeCurve.hitPoint(volume, 104f, y, 24f, xOf, yOf)).isEqualTo(1_000_000)
        assertThat(VolumeCurve.hitPoint(volume, 190f, y + 5f, 24f, xOf, yOf)).isEqualTo(2_000_000)
        assertThat(VolumeCurve.hitPoint(volume, 150f, y, 24f, xOf, yOf)).isNull()
    }

    @Test
    fun `los fundidos no se pisan`() {
        val faded = clip.copy(fadeOutUs = 3_000_000)
        assertThat(VolumeCurve.fadeIn(faded, 9_000_000)).isEqualTo(7_000_000)
        assertThat(VolumeCurve.fadeIn(faded, -1)).isEqualTo(0)
        assertThat(VolumeCurve.fadeIn(faded, 1_234_567)).isEqualTo(1_230_000)
        assertThat(VolumeCurve.fadeOut(clip.copy(fadeInUs = 8_000_000), 5_000_000)).isEqualTo(2_000_000)
    }
}
