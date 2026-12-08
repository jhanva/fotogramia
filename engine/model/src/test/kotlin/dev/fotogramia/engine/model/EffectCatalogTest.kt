package dev.fotogramia.engine.model

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.edit.EditCommand
import dev.fotogramia.engine.model.edit.EditException
import dev.fotogramia.engine.model.edit.SetBlendMode
import dev.fotogramia.engine.model.edit.SetEffects
import org.junit.Assert.assertThrows
import org.junit.Test

/** Catálogo de efectos, su validación y las tablas `.cube` (ADR-0017). */
class EffectCatalogTest {

    private val video = MediaRef("v", "content://v", MediaKind.VIDEO, durationUs = 10_000_000)

    private fun project(clip: Clip = Clip("a", "v", 0, 0, 10_000_000)) = Project(
        id = "p",
        name = "p",
        canvas = Canvas(1080, 1920),
        media = listOf(video),
        tracks = listOf(
            Track("main", TrackKind.VIDEO, listOf(clip)),
            Track("text", TrackKind.TEXT, listOf(Clip("t", "", 0, 0, 1_000_000, text = TextSpec("hola")))),
        ),
    )

    private fun Project.clip(id: String): Clip = tracks.flatMap { it.clips }.first { it.id == id }

    @Test
    fun `el catalogo tiene identificadores unicos y valores por defecto en rango`() {
        val ids = EffectCatalog.all.map { it.id }
        assertThat(ids).containsNoDuplicates()
        assertThat(ids).contains(EffectCatalog.BRIGHTNESS)
        EffectCatalog.all.forEach { manifest ->
            val instance = manifest.instance()
            assertThat(instance.params.keys).containsExactlyElementsIn(manifest.params.map { it.id })
        }
    }

    @Test
    fun `aplicar efectos valida el clip y el efecto`() {
        val contrast = EffectCatalog.manifest(EffectCatalog.CONTRAST)!!.instance()
        val withEffect = SetEffects("a", listOf(contrast)).apply(project())
        assertThat(withEffect.clip("a").effects).containsExactly(contrast)

        assertThrows(EditException::class.java) { SetEffects("t", listOf(contrast)).apply(project()) }
        assertThrows(EditException::class.java) { SetEffects("a", listOf(EffectInstance("desconocido"))).apply(project()) }
        val lut = EffectCatalog.manifest(EffectCatalog.LUT)!!
        assertThrows(EditException::class.java) { SetEffects("a", listOf(lut.instance())).apply(project()) }
        assertThat(SetEffects("a", listOf(lut.instance("file:///luts/a.cube"))).apply(project()).clip("a").effects).hasSize(1)
        // El radio del desenfoque no se anima.
        val blur = EffectCatalog.manifest(EffectCatalog.BLUR)!!.instance()
        val animatedBlur = blur.copy(params = mapOf("sigma" to AnimatedValue.of(6f).withKeyframeAt(0)))
        assertThrows(EditException::class.java) { SetEffects("a", listOf(animatedBlur)).apply(project()) }
    }

    @Test
    fun `la animacion de los efectos sigue al contenido al dividir y unir`() {
        val amount = AnimatedValue(keyframes = listOf(Keyframe(1_000_000, -1f), Keyframe(5_000_000, 1f)))
        val effect = EffectInstance(EffectCatalog.SATURATION, mapOf(EffectCatalog.AMOUNT to amount))
        val before = project(Clip("a", "v", 0, 0, 10_000_000, effects = listOf(effect)))
        val split = EditCommand.Split("a", 3_000_000, "b").apply(before)
        val second = split.clip("b").effects.single().params.getValue(EffectCatalog.AMOUNT)
        assertThat(second.valueAt(1_000_000)).isWithin(1e-5f).of(amount.valueAt(4_000_000))
        assertThat(split.clip("b").keyframeTimes).containsExactly(-2_000_000L, 2_000_000L).inOrder()
        val joined = EditCommand.Join("a", "b").apply(split)
        assertThat(joined.clip("a").effects).containsExactly(effect)
    }

    @Test
    fun `lee un cube con titulo, comentarios y dominio`() {
        val text = buildString {
            appendLine("# tabla de prueba")
            appendLine("TITLE \"Invertir\"")
            appendLine("LUT_3D_SIZE 2")
            appendLine("DOMAIN_MIN 0 0 0")
            appendLine("DOMAIN_MAX 2 2 2")
            for (b in 0..1) for (g in 0..1) for (r in 0..1) appendLine("${2 - 2 * r} ${2 - 2 * g} ${2 - 2 * b}")
        }
        val lut = CubeLut.parse(text)
        assertThat(lut.title).isEqualTo("Invertir")
        assertThat(lut.size).isEqualTo(2)
        assertThat(lut.entry(0, 0, 0).toList()).containsExactly(1f, 1f, 1f).inOrder()
        assertThat(lut.entry(1, 0, 0).toList()).containsExactly(0f, 1f, 1f).inOrder()
        // Interpolación trilineal: invertir es lineal, así que es exacta.
        assertThat(lut.apply(0.25f, 0.5f, 0.8f)[0]).isWithin(1e-5f).of(0.75f)
        assertThat(lut.apply(0.25f, 0.5f, 0.8f)[2]).isWithin(1e-5f).of(0.2f)
    }

    @Test
    fun `rechaza cubes incompletos o de una dimension`() {
        assertThrows(CubeLutException::class.java) { CubeLut.parse("LUT_3D_SIZE 2\n0 0 0\n") }
        assertThrows(CubeLutException::class.java) { CubeLut.parse("LUT_1D_SIZE 16\n") }
        assertThrows(CubeLutException::class.java) { CubeLut.parse("0 0 0\n") }
    }

    @Test
    fun `la fusion solo se admite en imagenes de pistas libres sin efectos`() {
        val image = MediaRef("i", "file://i.png", MediaKind.IMAGE, durationUs = 0, width = 100, height = 100)
        val base = project().copy(
            media = listOf(video, image),
            tracks = project().tracks + Track("capa", TrackKind.VIDEO, listOf(Clip("img", "i", 0, 0, 2_000_000))),
        )
        val blended = SetBlendMode("img", BlendMode.SCREEN).apply(base)
        assertThat(blended.clip("img").blendMode).isEqualTo(BlendMode.SCREEN)
        assertThat(ProjectCodec.decode(ProjectCodec.encode(blended))).isEqualTo(blended)
        // Ni videos ni la pista principal.
        assertThrows(EditException::class.java) { SetBlendMode("a", BlendMode.MULTIPLY).apply(base) }
        // Una imagen fusionada no admite efectos.
        val sepia = EffectCatalog.manifest(EffectCatalog.SEPIA)!!.instance()
        assertThrows(EditException::class.java) { SetEffects("img", listOf(sepia)).apply(blended) }
    }

    @Test
    fun `las formulas de fusion dan los casos conocidos`() {
        assertThat(BlendMode.MULTIPLY.blend(0.5f, 0.5f)).isWithin(1e-6f).of(0.25f)
        assertThat(BlendMode.SCREEN.blend(0.5f, 0.5f)).isWithin(1e-6f).of(0.75f)
        assertThat(BlendMode.OVERLAY.blend(0.25f, 0.5f)).isWithin(1e-6f).of(0.25f)
        assertThat(BlendMode.SOFT_LIGHT.blend(0.3f, 0.5f)).isWithin(1e-6f).of(0.3f)
        assertThat(BlendMode.ADD.blend(0.7f, 0.6f)).isEqualTo(1f)
        assertThat(BlendMode.DIFFERENCE.blend(0.2f, 0.7f)).isWithin(1e-6f).of(0.5f)
    }
}
