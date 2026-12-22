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

    @Test
    fun `las palabras por linea limitan cada linea y cada subtitulo`() {
        val text = "uno dos tres cuatro cinco seis siete".split(" ")
        val words = text.mapIndexed { i, w -> SpokenWord(i * 300_000L, i * 300_000L + 250_000, w) }
        val twoByLine = SubtitleBuilder.cues(words, maxLines = 1, maxWordsPerLine = 2)
        assertThat(twoByLine.map { it.text }).containsExactly("uno dos", "tres cuatro", "cinco seis", "siete").inOrder()
        val twoLines = SubtitleBuilder.cues(words, maxLines = 2, maxWordsPerLine = 3)
        assertThat(twoLines.map { it.text }).containsExactly("uno dos tres\ncuatro cinco seis", "siete").inOrder()
        twoLines.forEach { cue -> assertThat(cue.text.lines().all { it.split(" ").size <= 3 }).isTrue() }
    }

    @Test
    fun `una palabra por linea y la mejor agrupacion no pierden palabras`() {
        val words = (0 until 9).map { SpokenWord(it * 300_000L, it * 300_000L + 250_000, "p$it") }
        val cues = SubtitleBuilder.cues(words, maxLines = 1, maxWordsPerLine = 1)
        assertThat(cues).hasSize(9)
        cues.forEachIndexed { i, cue ->
            assertThat(cue.text).isEqualTo("p$i")
            assertThat(cue.words.single().let { cue.text.substring(it.start, it.end) }).isEqualTo("p$i")
        }
    }

    @Test
    fun `los inicios son crecientes aunque dos palabras compartan instante`() {
        val cues = SubtitleBuilder.cues(listOf(SpokenWord(1000, 1000, "Sí."), SpokenWord(1000, 1000, "Vale.")))
        assertThat(cues).hasSize(2)
        assertThat(cues[1].startUs).isAtLeast(cues[0].endUs)
        assertThat(cues[0].endUs).isGreaterThan(cues[0].startUs)
    }

    @Test
    fun `el cierre de comillas o parentesis tambien termina la frase`() {
        val cues = SubtitleBuilder.cues(listOf(SpokenWord(0, 300_000, "dijo \"hola.\""), SpokenWord(400_000, 700_000, "luego")))
        assertThat(cues.map { it.text }).containsExactly("dijo \"hola.\"", "luego").inOrder()
    }

    @Test
    fun `agrupar de nuevo las palabras guardadas da los mismos subtitulos`() {
        val text = "esta frase es bastante larga para una sola linea de subtitulo y sigue un poco más".split(" ")
        val words = text.mapIndexed { i, w -> SpokenWord(i * 300_000L, i * 300_000L + 250_000, w) }
        val cues = SubtitleBuilder.cues(words)
        val clips = cues.mapIndexed { i, cue ->
            Clip("c$i", "", cue.startUs, 0, cue.durationUs, text = SubtitleStyle.DEFAULT.specFor(cue))
        }
        val recovered = SubtitleBuilder.wordsOf(Track("t", TrackKind.TEXT, clips))
        assertThat(recovered).isEqualTo(words)
        assertThat(SubtitleBuilder.cues(recovered!!)).isEqualTo(cues)
    }

    @Test
    fun `el estilo NONE no resalta y la plantilla vertical se valida`() {
        val words = listOf(KaraokeWord(0, 300_000, 0, 4))
        assertThat(Karaoke(words, style = KaraokeStyle.NONE).highlightedRanges(100_000, 4)).isEmpty()
        SubtitleStyles.all.forEach { style ->
            val cues = SubtitleSample.cues(style)
            assertThat(cues).isNotEmpty()
            cues.forEach { cue ->
                assertThat(cue.text.lines().size).isAtMost(style.maxLines)
                if (style.maxWordsPerLine > 0) cue.text.lines().forEach { assertThat(it.split(" ").size).isAtMost(style.maxWordsPerLine) }
            }
        }
        assertThat(SubtitleStyles.all.map { it.id }).containsNoDuplicates()
    }

    @Test
    fun `la palabra activa admite caja y tamano dentro del rango`() {
        Karaoke(words = emptyList(), highlightBackground = 0xFFFFD54F.toInt(), highlightScale = 1.3f)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { Karaoke(emptyList(), highlightScale = 0.8f) }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { Karaoke(emptyList(), highlightScale = 2f) }
    }

    @Test
    fun `un proyecto con subtitulos karaoke se guarda y se lee igual`() {
        val cues = SubtitleSample.cues(SubtitleStyles.byId("pastilla")!!)
        val style = SubtitleStyles.byId("pastilla")!!
        val clip = Clip("c", "", cues[0].startUs, 0, cues[0].durationUs, text = style.specFor(cues[0]))
        val project = Project(id = "p", name = "p", canvas = Canvas(1080, 1920), tracks = listOf(Track("subs", TrackKind.TEXT, listOf(clip))))
        val json = ProjectCodec.encode(project)
        assertThat(ProjectCodec.decode(json)).isEqualTo(project)
    }
}
