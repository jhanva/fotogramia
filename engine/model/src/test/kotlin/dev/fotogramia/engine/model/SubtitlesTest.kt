package dev.fotogramia.engine.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SubtitlesTest {

    private fun words(vararg pairs: Pair<String, Long>, lengthUs: Long = 300_000): List<SpokenWord> =
        pairs.map { (text, start) -> SpokenWord(start, start + lengthUs, text) }

    @Test
    fun `una frase corta queda en un subtitulo con sus rangos`() {
        val cues = SubtitleBuilder.cues(words("Hola" to 0L, "mundo" to 400_000L))
        assertThat(cues).hasSize(1)
        val cue = cues.single()
        assertThat(cue.text).isEqualTo("Hola mundo")
        assertThat(cue.startUs).isEqualTo(0)
        assertThat(cue.endUs).isEqualTo(700_000)
        assertThat(cue.words.map { cue.text.substring(it.start, it.end) }).containsExactly("Hola", "mundo").inOrder()
    }

    @Test
    fun `una pausa larga o el fin de frase separan subtitulos`() {
        val byPause = SubtitleBuilder.cues(words("uno" to 0L, "dos" to 2_000_000L))
        assertThat(byPause.map { it.text }).containsExactly("uno", "dos").inOrder()
        val bySentence = SubtitleBuilder.cues(words("Listo." to 0L, "Sigue" to 400_000L))
        assertThat(bySentence.map { it.text }).containsExactly("Listo.", "Sigue").inOrder()
    }

    @Test
    fun `las lineas no pasan del limite y se equilibran`() {
        val text = "esta frase es bastante larga para una sola linea de subtitulo".split(" ")
        val cues = SubtitleBuilder.cues(text.mapIndexed { i, w -> SpokenWord(i * 300_000L, i * 300_000L + 250_000, w) })
        cues.forEach { cue ->
            val lines = cue.text.lines()
            assertThat(lines.size).isAtMost(SubtitleBuilder.MAX_LINES)
            lines.forEach { assertThat(it.length).isAtMost(SubtitleBuilder.MAX_LINE_CHARS) }
        }
        assertThat(cues.joinToString(" ") { it.text.replace('\n', ' ') }).isEqualTo(text.joinToString(" "))
        val wrapped = SubtitleBuilder.wrap("aaaa bbbb cccc dddd eeee ffff g".split(" "), 26)
        assertThat(wrapped.map { it.joinToString(" ") }).containsExactly("aaaa bbbb cccc", "dddd eeee ffff g").inOrder()
    }

    @Test
    fun `un subtitulo dura un minimo sin pisar al siguiente`() {
        val cues = SubtitleBuilder.cues(listOf(SpokenWord(0, 100_000, "Sí."), SpokenWord(500_000, 900_000, "Vale")))
        assertThat(cues[0].endUs).isEqualTo(500_000)
        assertThat(cues[1].endUs).isEqualTo(500_000 + SubtitleBuilder.MIN_CUE_US)
    }

    @Test
    fun `srt y vtt con su formato de tiempo`() {
        val cues = listOf(TimedText(1_234_000, 3_600_000_000L + 61_005_000, "Hola\nmundo"))
        assertThat(SubtitleFormats.srt(cues)).isEqualTo("1\n00:00:01,234 --> 01:01:01,005\nHola\nmundo\n\n")
        assertThat(SubtitleFormats.vtt(cues)).isEqualTo("WEBVTT\n\n00:00:01.234 --> 01:01:01.005\nHola\nmundo\n\n")
    }

    @Test
    fun `el karaoke resalta la palabra activa o lo ya dicho`() {
        val words = listOf(KaraokeWord(0, 300_000, 0, 4), KaraokeWord(500_000, 800_000, 5, 10))
        val word = Karaoke(words, style = KaraokeStyle.WORD)
        assertThat(word.highlightedRanges(100_000, 10)).containsExactly(0 until 4)
        assertThat(word.highlightedRanges(400_000, 10)).containsExactly(0 until 4)
        assertThat(word.highlightedRanges(600_000, 10)).containsExactly(5 until 10)
        val fill = Karaoke(words, style = KaraokeStyle.FILL)
        assertThat(fill.highlightedRanges(600_000, 10)).containsExactly(0 until 4, 5 until 10).inOrder()
        assertThat(fill.highlightedRanges(600_000, 7)).containsExactly(0 until 4, 5 until 7).inOrder()
    }

    @Test
    fun `al dividir un texto karaoke la segunda parte corre sus palabras`() {
        val spec = TextSpec("Hola mundo", karaoke = Karaoke(listOf(KaraokeWord(0, 300_000, 0, 4), KaraokeWord(1_200_000, 1_500_000, 5, 10))))
        val shifted = Clip("t", "", 0, 0, 2_000_000, text = spec).animationShifted(-1_000_000)
        assertThat(shifted.text!!.karaoke!!.words).containsExactly(KaraokeWord(200_000, 500_000, 5, 10))
    }
}
