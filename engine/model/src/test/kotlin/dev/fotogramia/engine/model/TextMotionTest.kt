package dev.fotogramia.engine.model

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.edit.EditCommand
import org.junit.Test

class TextMotionTest {

    private val second = 1_000_000L

    private fun spec(
        animationIn: TextAnimationType? = null,
        animationOut: TextAnimationType? = null,
        loop: TextLoopType? = null,
        content: String = "Hola mundo feliz",
    ) = TextSpec(
        content,
        animationIn = animationIn?.let { TextAnimation(it, second) },
        animationOut = animationOut?.let { TextAnimation(it, second) },
        loop = loop,
    )

    @Test
    fun `sin animacion el texto queda quieto`() {
        assertThat(TextMotion.at(spec(), 0, 4 * second)).isEqualTo(TextFrame.IDENTITY)
    }

    @Test
    fun `la entrada termina en reposo y la salida es la entrada al reves`() {
        val s = spec(TextAnimationType.RISE, TextAnimationType.RISE)
        val start = TextMotion.at(s, 0, 4 * second)
        assertThat(start.alpha).isEqualTo(0f)
        assertThat(start.dy).isWithin(1e-6f).of(-TextMotion.TRAVEL)
        assertThat(TextMotion.at(s, 2 * second, 4 * second)).isEqualTo(TextFrame.IDENTITY)
        // A 0,5 s del final está igual que a 0,5 s del principio.
        assertThat(TextMotion.at(s, 3_500_000, 4 * second)).isEqualTo(TextMotion.at(s, 500_000, 4 * second))
        assertThat(TextMotion.at(s, 4 * second, 4 * second).alpha).isEqualTo(0f)
    }

    @Test
    fun `entrada y salida se acortan a la mitad de un clip corto`() {
        val s = spec(TextAnimationType.FADE, TextAnimationType.FADE)
        // Clip de 1 s con animaciones de 1 s: cada una dura 0,5 s.
        assertThat(TextMotion.at(s, 250_000, second).alpha).isWithin(1e-6f).of(0.5f)
        assertThat(TextMotion.at(s, 500_000, second).alpha).isEqualTo(1f)
        assertThat(TextMotion.at(s, 750_000, second).alpha).isWithin(1e-6f).of(0.5f)
    }

    @Test
    fun `el rebote se pasa del tamaño final y vuelve`() {
        val peak = (1..99).maxOf { TextMotion.phase(TextAnimationType.POP, it / 100f).scale }
        assertThat(peak).isGreaterThan(1.05f)
        assertThat(TextMotion.phase(TextAnimationType.POP, 0f).scale).isEqualTo(0f)
        assertThat(TextMotion.phase(TextAnimationType.POP, 1f).scale).isWithin(1e-5f).of(1f)
    }

    @Test
    fun `la maquina de escribir revela caracteres y palabras completas`() {
        val text = "Hola mundo feliz"
        assertThat(TextMotion.visibleChars(text, 0.5f, byWords = false)).isEqualTo(8)
        // Tres palabras: con 0,7 se ven dos, hasta el final de "mundo".
        assertThat(TextMotion.visibleChars(text, 0.7f, byWords = true)).isEqualTo(10)
        assertThat(TextMotion.visibleChars(text, 0.2f, byWords = true)).isEqualTo(0)
        val words = TextMotion.at(spec(TextAnimationType.WORDS), 700_000, 4 * second)
        assertThat(words.byWords).isTrue()
        assertThat(words.reveal).isWithin(1e-6f).of(0.7f)
    }

    @Test
    fun `los bucles se combinan con la entrada`() {
        val s = spec(TextAnimationType.FADE, loop = TextLoopType.BLINK)
        // A 0,6 s el parpadeo está en su fase tenue (0,25) y el fundido en 0,6.
        assertThat(TextMotion.at(s, 600_000, 4 * second).alpha).isWithin(1e-5f).of(0.6f * 0.25f)
    }

    @Test
    fun `al dividir un texto la entrada queda en la primera parte y la salida en la segunda`() {
        val project = Project(
            id = "p", name = "p", canvas = Canvas(1920, 1080),
            tracks = listOf(
                Track("main", TrackKind.VIDEO),
                Track("t", TrackKind.TEXT, listOf(Clip("t1", "", 0, 0, 4 * second, text = spec(TextAnimationType.POP, TextAnimationType.FADE)))),
            ),
        )
        val split = EditCommand.Split("t1", 2 * second, "t2").apply(project).tracks[1].clips
        assertThat(split[0].text!!.animationIn?.type).isEqualTo(TextAnimationType.POP)
        assertThat(split[0].text!!.animationOut).isNull()
        assertThat(split[1].text!!.animationIn).isNull()
        assertThat(split[1].text!!.animationOut?.type).isEqualTo(TextAnimationType.FADE)
    }

    @Test
    fun `una plantilla de proyecto no guarda medios`() {
        val media = MediaRef("m", "content://media/foto", MediaKind.IMAGE, 0, 100, 100)
        val project = Project(
            id = "p", name = "Viaje", canvas = Canvas(1080, 1920), media = listOf(media),
            background = Background.Blur(),
            tracks = listOf(
                Track("main", TrackKind.VIDEO, listOf(Clip("c", "m", 0, 0, 3 * second))),
                Track("t", TrackKind.TEXT, listOf(Clip("t1", "", 0, 0, 2 * second, text = TextTemplates.byId("titulo")!!.applyTo("Hola")))),
                Track("vacia", TrackKind.TEXT),
            ),
        )
        val template = ProjectTemplates.fromProject(project, "tpl", "Mi plantilla")
        assertThat(template.media).isEmpty()
        assertThat(template.tracks.map { it.id }).containsExactly("main", "t").inOrder()
        assertThat(template.tracks.first().clips).isEmpty()
        assertThat(template.background).isEqualTo(Background.DEFAULT)
        assertThat(ProjectValidator.validate(template)).isEmpty()
        assertThat(ProjectCodec.encode(template)).doesNotContain("content://")
        val fresh = ProjectTemplates.instantiate(template, "nuevo", "")
        assertThat(fresh.id).isEqualTo("nuevo")
        assertThat(fresh.name).isEqualTo("Mi plantilla")
        assertThat(fresh.tracks[1].clips.single().text!!.content).isEqualTo("Hola")
    }

    @Test
    fun `las plantillas de texto son validas y conservan el contenido`() {
        assertThat(TextTemplates.all.map { it.id }.toSet()).hasSize(TextTemplates.all.size)
        for (template in TextTemplates.all) {
            assertThat(template.applyTo("Texto").content).isEqualTo("Texto")
            assertThat(template.place(ClipTransform.IDENTITY).offsetY.constant).isEqualTo(template.offsetY)
        }
    }
}
