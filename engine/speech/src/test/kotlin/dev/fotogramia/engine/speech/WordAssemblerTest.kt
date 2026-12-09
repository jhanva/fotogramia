package dev.fotogramia.engine.speech

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class WordAssemblerTest {

    private fun tokens(vararg pieces: String) = pieces.map { it.encodeToByteArray() }

    @Test
    fun `los tokens sin espacio se pegan a la palabra anterior`() {
        val words = WordAssembler.assemble(
            tokens(" Hola", ",", " sub", "títulos", "."),
            longArrayOf(0, 300, 300, 320, 400, 600, 600, 900, 900, 950),
            0,
            950,
        )
        assertThat(words).containsExactly(
            WhisperWord(0, 320, "Hola,"),
            WhisperWord(400, 950, "subtítulos."),
        ).inOrder()
    }

    @Test
    fun `un caracter partido entre tokens se decodifica entero`() {
        val n = "ñ".encodeToByteArray()
        val pieces = listOf(" ni".encodeToByteArray() + n.copyOfRange(0, 1), n.copyOfRange(1, 2) + "o".encodeToByteArray())
        val words = WordAssembler.assemble(pieces, longArrayOf(0, 100, 100, 200), 0, 200)
        assertThat(words.single().text).isEqualTo("niño")
    }

    @Test
    fun `los tiempos se reparten dentro del segmento`() {
        // Con VAD los tokens vienen en tiempo procesado (0 a 1000) y el segmento real va de 5000 a 7000.
        val words = WordAssembler.assemble(tokens(" uno", " dos"), longArrayOf(0, 400, 500, 1000), 5000, 7000)
        assertThat(words).containsExactly(WhisperWord(5000, 5800, "uno"), WhisperWord(6000, 7000, "dos")).inOrder()
    }

    @Test
    fun `separa los tokens unidos con cero`() {
        val joined = " a".encodeToByteArray() + 0 + "b".encodeToByteArray() + 0
        assertThat(WordAssembler.split(joined).map { it.decodeToString() }).containsExactly(" a", "b").inOrder()
    }

    @Test
    fun `el remuestreo lineal baja de 48 a 16 kHz`() {
        val resampler = Resampler(16_000, 10)
        for (i in 0 until 48_000) resampler.push(i / 48_000f, i / 48_000.0)
        val out = resampler.result()
        assertThat(out.size).isEqualTo(16_000)
        assertThat(out[8_000]).isWithin(1e-3f).of(0.5f)
    }
}
