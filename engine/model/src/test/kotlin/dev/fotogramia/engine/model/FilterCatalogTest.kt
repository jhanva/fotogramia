package dev.fotogramia.engine.model

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.edit.ApplyFilterToAll
import dev.fotogramia.engine.model.edit.EditException
import dev.fotogramia.engine.model.edit.SetEffects
import org.junit.Assert.assertThrows
import org.junit.Test

/** Filtros de un toque: recetas, expansión con intensidad, validación y comandos (ADR-0025). */
class FilterCatalogTest {

    private val video = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 10_000_000)
    private val image = MediaRef("i", "content://i", MediaKind.IMAGE, durationUs = 0)

    private fun project(main: List<Clip> = listOf(Clip("a", "v", 0, 0, 10_000_000))) = Project(
        id = "p",
        name = "p",
        canvas = Canvas(1080, 1920),
        media = listOf(video, image),
        tracks = listOf(
            Track("main", TrackKind.VIDEO, main),
            Track("capas", TrackKind.VIDEO, listOf(Clip("img", "i", 0, 0, 2_000_000))),
            Track("text", TrackKind.TEXT, listOf(Clip("t", "", 0, 0, 1_000_000, text = TextSpec("hola")))),
        ),
    )

    private fun Project.clip(id: String): Clip = tracks.flatMap { it.clips }.first { it.id == id }

    private fun EffectInstance.value(param: String, atUs: Long = 0): Float = params.getValue(param).valueAt(atUs)

    @Test
    fun `las recetas usan efectos admitidos con valores en rango`() {
        assertThat(FilterCatalog.all.map { it.id }).containsNoDuplicates()
        assertThat(FilterCatalog.all.map { it.name }).containsNoDuplicates()
        for (preset in FilterCatalog.all) {
            assertThat(preset.steps).isNotEmpty()
            for (step in preset.steps) {
                val manifest = EffectCatalog.manifest(step.effectId)!!
                // Solo efectos con un parámetro neutro: la intensidad debe poder escalarlos.
                assertThat(manifest.params.any { FilterCatalog.neutral(step.effectId, it.id) != null }).isTrue()
                for ((param, value) in step.values) {
                    val spec = manifest.param(param)
                    assertThat(spec).isNotNull()
                    assertThat(value).isIn(com.google.common.collect.Range.closed(spec!!.min, spec.max))
                }
            }
        }
        // Todos los grupos tienen al menos un filtro.
        assertThat(FilterCatalog.all.map { it.group }.toSet()).containsExactlyElementsIn(FilterGroup.entries)
    }

    @Test
    fun `la intensidad va del neutro al valor de la receta`() {
        val noir = FilterCatalog.preset("noir")!!
        val full = noir.expand(AnimatedValue.of(1f))
        assertThat(full.map { it.effectId }).containsExactly(
            EffectCatalog.GRAYSCALE, EffectCatalog.CONTRAST, EffectCatalog.EXPOSURE, EffectCatalog.VIGNETTE,
        ).inOrder()
        assertThat(full[1].value(EffectCatalog.AMOUNT)).isWithin(1e-6f).of(0.4f)

        val half = noir.expand(AnimatedValue.of(0.5f))
        assertThat(half[0].value(EffectCatalog.INTENSITY)).isWithin(1e-6f).of(0.5f)
        assertThat(half[1].value(EffectCatalog.AMOUNT)).isWithin(1e-6f).of(0.2f)
        assertThat(half[3].value(EffectCatalog.AMOUNT)).isWithin(1e-6f).of(0.2f)
        // La suavidad de la viñeta es de forma: no se escala.
        assertThat(half[3].value("softness")).isWithin(1e-6f).of(0.6f)

        val none = noir.expand(AnimatedValue.of(0f))
        for (effect in none) {
            for ((param, value) in effect.params) {
                val neutral = FilterCatalog.neutral(effect.effectId, param) ?: continue
                assertThat(value.constant).isWithin(1e-6f).of(neutral)
            }
        }
    }

    @Test
    fun `la intensidad animada conserva keyframes y curvas`() {
        val intensity = AnimatedValue(
            keyframes = listOf(Keyframe(0, 0f, Interpolation.EaseInOut), Keyframe(2_000_000, 1f)),
        )
        val warm = FilterCatalog.preset("warm")!!.expand(intensity)
        val temperature = warm.first { it.effectId == EffectCatalog.TEMPERATURE }.params.getValue(EffectCatalog.AMOUNT)
        assertThat(temperature.keyframes.map { it.timeUs }).containsExactly(0L, 2_000_000L).inOrder()
        assertThat(temperature.keyframes[0].interpolation).isEqualTo(Interpolation.EaseInOut)
        for (t in listOf(0L, 500_000L, 1_000_000L, 1_700_000L, 2_000_000L)) {
            assertThat(temperature.valueAt(t)).isWithin(1e-5f).of(0.4f * intensity.valueAt(t))
        }
    }

    @Test
    fun `el clip renderiza el filtro expandido antes de sus efectos`() {
        val contrast = EffectCatalog.manifest(EffectCatalog.CONTRAST)!!.instance()
        val clip = Clip("a", "v", 0, 0, 10_000_000, effects = listOf(contrast).withFilter(FilterCatalog.preset("faded")!!.instance()))
        assertThat(clip.effects.first().isFilter).isTrue()
        assertThat(clip.renderEffects.map { it.effectId }).containsExactly(
            EffectCatalog.CONTRAST, EffectCatalog.BRIGHTNESS, EffectCatalog.SATURATION, EffectCatalog.CONTRAST,
        ).inOrder()
        assertThat(clip.renderEffects.none { it.isFilter }).isTrue()
        // Sin filtro, la lista es la misma.
        val plain = clip.copy(effects = listOf(contrast))
        assertThat(plain.renderEffects).isSameInstanceAs(plain.effects)
    }

    @Test
    fun `aplicar otro filtro reemplaza al anterior`() {
        val vintage = FilterCatalog.preset("vintage")!!.instance()
        val film = FilterCatalog.preset("film")!!.instance(0.4f)
        val effects = listOf(vintage).withFilter(film)
        assertThat(effects).containsExactly(film)
        assertThat(effects.withFilter(null)).isEmpty()
    }

    @Test
    fun `el validador rechaza filtros mal formados`() {
        val ok = FilterCatalog.preset("cool")!!.instance()
        assertThat(SetEffects("a", listOf(ok)).apply(project()).clip("a").filter).isEqualTo(ok)
        val unknown = ok.copy(resource = "inexistente")
        assertThrows(EditException::class.java) { SetEffects("a", listOf(unknown)).apply(project()) }
        val tooStrong = ok.copy(params = mapOf(FilterCatalog.INTENSITY to AnimatedValue.of(1.5f)))
        assertThrows(EditException::class.java) { SetEffects("a", listOf(tooStrong)).apply(project()) }
        val extraParam = ok.copy(params = ok.params + (EffectCatalog.AMOUNT to AnimatedValue.of(0f)))
        assertThrows(EditException::class.java) { SetEffects("a", listOf(extraParam)).apply(project()) }
        assertThrows(EditException::class.java) { SetEffects("a", listOf(ok, ok)).apply(project()) }
        assertThrows(EditException::class.java) { SetEffects("t", listOf(ok)).apply(project()) }
    }

    @Test
    fun `el filtro sobrevive a guardar y abrir el proyecto`() {
        val intensity = AnimatedValue(keyframes = listOf(Keyframe(0, 0.2f), Keyframe(1_000_000, 0.9f)))
        val filter = FilterCatalog.preset("silver")!!.instance().copy(params = mapOf(FilterCatalog.INTENSITY to intensity))
        val saved = SetEffects("a", listOf(filter)).apply(project())
        val reopened = ProjectCodec.decode(ProjectCodec.encode(saved))
        assertThat(reopened.clip("a").filter).isEqualTo(filter)
        assertThat(ProjectSanity.problems(reopened)).isEmpty()
    }

    @Test
    fun `aplicar a todos llega a videos e imagenes y no a textos ni fusiones`() {
        val withBlend = project().let { p ->
            p.copy(tracks = p.tracks + Track("fusion", TrackKind.VIDEO, listOf(Clip("blend", "i", 3_000_000, 0, 1_000_000, blendMode = BlendMode.MULTIPLY))))
        }
        val filter = FilterCatalog.preset("sunset")!!.instance(0.7f)
        val applied = ApplyFilterToAll(filter).apply(withBlend)
        assertThat(applied.clip("a").filter).isEqualTo(filter)
        assertThat(applied.clip("img").filter).isEqualTo(filter)
        assertThat(applied.clip("t").effects).isEmpty()
        assertThat(applied.clip("blend").effects).isEmpty()

        val removed = ApplyFilterToAll(null).apply(applied)
        assertThat(removed.clip("a").effects).isEmpty()
        assertThat(removed.clip("img").effects).isEmpty()
    }
}
