package dev.fotogramia.engine.model.edit

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.Interpolation
import dev.fotogramia.engine.model.Keyframe
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectCodec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import org.junit.Test

/** Keyframes de la transformación al editar (ADR-0016). */
class KeyframeCommandsTest {

    private val video = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 10_000_000, hasAudio = true)
    private val frame = MediaRef("f", "file://frames/f.png", MediaKind.IMAGE, durationUs = 0, width = 1080, height = 1920)

    /** Opacidad de 0 a 1 entre 1 s y 5 s, y escala constante. */
    private val animated = ClipTransform(
        opacity = AnimatedValue(keyframes = listOf(Keyframe(1_000_000, 0f), Keyframe(5_000_000, 1f))),
        scale = AnimatedValue.of(1.5f),
    )

    private fun project(clip: Clip = Clip("a", "v", 0, 0, 10_000_000, transform = animated)) = Project(
        id = "p",
        name = "p",
        canvas = Canvas(1080, 1920),
        media = listOf(video),
        tracks = listOf(Track("main", TrackKind.VIDEO, listOf(clip))),
    )

    private fun Project.clip(id: String): Clip = tracks.flatMap { it.clips }.first { it.id == id }

    /** Opacidad que se ve en el instante de proyecto [projectUs]. */
    private fun Project.opacityAt(projectUs: Long): Float {
        val clip = tracks.flatMap { it.clips }.first { it.containsProjectTime(projectUs) }
        return clip.transform.opacity.valueAt(clip.toClipTime(projectUs))
    }

    @Test
    fun `editar un valor animado crea o actualiza el keyframe del cabezal`() {
        val value = animated.opacity
        val edited = value.withValueAt(3_000_000, 0.9f)
        assertThat(edited.keyframes.map { it.timeUs }).containsExactly(1_000_000L, 3_000_000L, 5_000_000L).inOrder()
        assertThat(edited.valueAt(3_000_000)).isEqualTo(0.9f)
        // A menos de medio cuadro se actualiza el existente en lugar de crear otro.
        val updated = edited.withValueAt(3_010_000, 0.2f)
        assertThat(updated.keyframes).hasSize(3)
        assertThat(updated.valueAt(3_000_000)).isEqualTo(0.2f)
        // Sin keyframes cambia la constante.
        assertThat(AnimatedValue.of(1f).withValueAt(3_000_000, 0.5f)).isEqualTo(AnimatedValue.of(0.5f))
    }

    @Test
    fun `quitar el ultimo keyframe deja el valor constante`() {
        val single = AnimatedValue.of(0.4f).withKeyframeAt(2_000_000)
        assertThat(single.keyframes).containsExactly(Keyframe(2_000_000, 0.4f))
        assertThat(single.withoutKeyframeAt(2_000_000)).isEqualTo(AnimatedValue.of(0.4f))
    }

    @Test
    fun `el keyframe insertado hereda la curva del tramo`() {
        val eased = animated.opacity.withInterpolationAt(1_000_000, Interpolation.EaseInOut)
        val inserted = eased.withKeyframeAt(3_000_000)
        assertThat(inserted.keyframeAt(3_000_000)!!.interpolation).isEqualTo(Interpolation.EaseInOut)
    }

    @Test
    fun `keyframe en la transformacion marca todas las propiedades`() {
        val keyed = ClipTransform.IDENTITY.withKeyframeAt(2_000_000)
        assertThat(keyed.isAnimated).isTrue()
        assertThat(keyed.keyframeTimes).containsExactly(2_000_000L)
        assertThat(keyed.scale.valueAt(0)).isEqualTo(1f)
        assertThat(keyed.withoutKeyframeAt(2_000_000)).isEqualTo(ClipTransform.IDENTITY)
    }

    @Test
    fun `dividir conserva la animacion visible en ambas partes y unir la restaura`() {
        val before = project()
        val split = EditCommand.Split("a", 3_000_000, "b").apply(before)
        for (t in listOf(500_000L, 2_000_000L, 2_900_000L, 3_100_000L, 4_000_000L, 6_000_000L)) {
            assertThat(split.opacityAt(t)).isWithin(1e-5f).of(before.opacityAt(t))
        }
        val joined = EditCommand.Join("a", "b").apply(split)
        assertThat(joined.clip("a").transform).isEqualTo(animated)
    }

    @Test
    fun `recortar el inicio deja la animacion pegada al contenido`() {
        val before = project()
        val trimmed = EditCommand.Trim("a", 2_000_000, 8_000_000).apply(before)
        // El cuadro de fuente 3 s estaba en el proyecto en 3 s y ahora en 1 s.
        assertThat(trimmed.opacityAt(1_000_000)).isWithin(1e-5f).of(before.opacityAt(3_000_000))
        // Recortar el final no mueve nada.
        val end = EditCommand.Trim("a", 0, 6_000_000).apply(before)
        assertThat(end.clip("a").transform).isEqualTo(animated)
    }

    @Test
    fun `cambiar la velocidad estira la animacion con el contenido`() {
        val before = project()
        val fast = SetSpeed("a", 2.0, null, true).apply(before)
        assertThat(fast.clip("a").transform.opacity.keyframes.map { it.timeUs }).containsExactly(500_000L, 2_500_000L).inOrder()
        assertThat(fast.opacityAt(1_500_000)).isWithin(1e-5f).of(before.opacityAt(3_000_000))
    }

    @Test
    fun `congelar usa el valor del instante congelado`() {
        val frozen = FreezeFrame("a", 3_000_000, frame, "z", "b").apply(project().copy(media = listOf(video)))
        val freeze = frozen.clip("z").transform
        assertThat(freeze.isAnimated).isFalse()
        assertThat(freeze.opacity.constant).isWithin(1e-5f).of(0.5f)
        assertThat(freeze.scale.constant).isEqualTo(1.5f)
    }

    @Test
    fun `los keyframes y sus curvas sobreviven al guardado`() {
        val keyed = animated.opacity.withInterpolationAt(1_000_000, Interpolation.CubicBezier(0.2f, 0.8f, 0.4f, 1.3f))
        val original = project(Clip("a", "v", 0, 0, 10_000_000, transform = animated.copy(opacity = keyed)))
        assertThat(ProjectCodec.decode(ProjectCodec.encode(original))).isEqualTo(original)
    }
}
