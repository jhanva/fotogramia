package dev.fotogramia.engine.model

import java.util.Locale
import kotlin.math.roundToLong

/** Palabra reconocida en el audio, con tiempos de proyecto (ADR-0022). */
data class SpokenWord(val startUs: Long, val endUs: Long, val text: String) {
    init {
        require(endUs >= startUs) { "La palabra termina antes de empezar" }
    }
}

/**
 * Un subtítulo: [text] ya partido en líneas con `\n` y las palabras que lo forman, cada una con su
 * rango de caracteres dentro de [text]. Tiempos de proyecto.
 */
data class SubtitleCue(
    val startUs: Long,
    val endUs: Long,
    val text: String,
    val words: List<CueWord> = emptyList(),
) {
    data class CueWord(val startUs: Long, val endUs: Long, val start: Int, val end: Int)

    val durationUs: Long get() = endUs - startUs

    /** Palabras en tiempo relativo del clip que empieza en [startUs], para el karaoke. */
    fun karaokeWords(): List<KaraokeWord> = words.map { word ->
        val start = (word.startUs - startUs).coerceIn(0, durationUs)
        KaraokeWord(start, (word.endUs - startUs).coerceIn(start, durationUs), word.start, word.end)
    }
}

/** Parte las palabras reconocidas en subtítulos legibles (ADR-0022). */
object SubtitleBuilder {

    /** Caracteres por línea: unas 32 letras caben en un lienzo vertical sin achicar la fuente. */
    const val MAX_LINE_CHARS = 32
    const val MAX_LINES = 2
    const val MAX_CUE_US = 6_000_000L
    const val MIN_CUE_US = 700_000L

    /** Un silencio más largo que esto separa subtítulos. */
    const val PAUSE_US = 800_000L

    private val SENTENCE_END = Regex("[.!?…]$")

    /**
     * Agrupa [words] (en orden) en subtítulos. Se corta cuando la siguiente palabra no cabe en
     * [maxLines] líneas de [maxLineChars], tras una pausa, al pasar de [MAX_CUE_US] o al terminar
     * una frase. Cada subtítulo dura al menos [MIN_CUE_US] sin pisar al siguiente.
     */
    fun cues(
        words: List<SpokenWord>,
        maxLineChars: Int = MAX_LINE_CHARS,
        maxLines: Int = MAX_LINES,
    ): List<SubtitleCue> {
        val clean = words.map { it.copy(text = it.text.trim()) }.filter { it.text.isNotEmpty() }.sortedBy { it.startUs }
        val groups = mutableListOf<List<SpokenWord>>()
        var current = mutableListOf<SpokenWord>()
        for (word in clean) {
            val last = current.lastOrNull()
            val breakHere = last != null && (
                word.startUs - last.endUs > PAUSE_US ||
                    word.endUs - current.first().startUs > MAX_CUE_US ||
                    SENTENCE_END.containsMatchIn(last.text) ||
                    wrap(current.map { it.text } + word.text, maxLineChars).size > maxLines
                )
            if (breakHere) {
                groups += current
                current = mutableListOf()
            }
            current += word
        }
        if (current.isNotEmpty()) groups += current

        return groups.mapIndexed { index, group ->
            val start = group.first().startUs
            val nextStart = groups.getOrNull(index + 1)?.first()?.startUs ?: Long.MAX_VALUE
            val end = maxOf(group.last().endUs, start + MIN_CUE_US).coerceAtMost(nextStart).coerceAtLeast(start + 1)
            build(start, end, group, maxLineChars)
        }
    }

    private fun build(startUs: Long, endUs: Long, words: List<SpokenWord>, maxLineChars: Int): SubtitleCue {
        val lines = wrap(words.map { it.text }, maxLineChars)
        val text = StringBuilder()
        val cueWords = mutableListOf<SubtitleCue.CueWord>()
        var wordIndex = 0
        lines.forEachIndexed { lineIndex, line ->
            if (lineIndex > 0) text.append('\n')
            line.forEachIndexed { i, piece ->
                if (i > 0) text.append(' ')
                val word = words[wordIndex++]
                val from = text.length
                text.append(piece)
                cueWords += SubtitleCue.CueWord(word.startUs.coerceIn(startUs, endUs), word.endUs.coerceIn(startUs, endUs), from, text.length)
            }
        }
        return SubtitleCue(startUs, endUs, text.toString(), cueWords)
    }

    /**
     * Reparte las palabras en líneas de hasta [maxChars] caracteres (una palabra más larga ocupa su
     * línea entera). Con dos líneas se equilibran para que la de abajo no quede con una palabra.
     */
    internal fun wrap(words: List<String>, maxChars: Int): List<List<String>> {
        val lines = mutableListOf<MutableList<String>>()
        var length = 0
        for (word in words) {
            val line = lines.lastOrNull()
            if (line == null || length + 1 + word.length > maxChars) {
                lines += mutableListOf(word)
                length = word.length
            } else {
                line += word
                length += 1 + word.length
            }
        }
        if (lines.size == 2) {
            // Mueve palabras de la primera a la segunda mientras quede más corta y no se pase.
            val first = lines[0]
            val second = lines[1]
            while (first.size > 1) {
                val candidate = first.last()
                val newFirst = first.dropLast(1).joinToString(" ").length
                val newSecond = (listOf(candidate) + second).joinToString(" ").length
                if (newSecond > maxChars || newSecond > newFirst + candidate.length) break
                second.add(0, first.removeAt(first.lastIndex))
            }
        }
        return lines
    }
}

/** Subtítulo exportable: texto plano con tiempos de proyecto. */
data class TimedText(val startUs: Long, val endUs: Long, val text: String)

/** Formatos de archivo de subtítulos (ADR-0022). */
object SubtitleFormats {

    /** Clips de texto de [track] en orden de tiempo, listos para exportar. */
    fun fromTrack(track: Track): List<TimedText> = track.clips
        .filter { it.text != null && it.text.content.isNotBlank() }
        .sortedBy { it.timelineStartUs }
        .map { TimedText(it.timelineStartUs, it.timelineEndUs, it.text!!.content.trim()) }

    /** SubRip: índice, `hh:mm:ss,mmm --> hh:mm:ss,mmm`, texto y línea en blanco. */
    fun srt(cues: List<TimedText>): String = buildString {
        cues.forEachIndexed { index, cue ->
            append(index + 1).append('\n')
            append(time(cue.startUs, ',')).append(" --> ").append(time(cue.endUs, ',')).append('\n')
            append(cue.text.lines().filter { it.isNotBlank() }.joinToString("\n")).append("\n\n")
        }
    }

    /** WebVTT: cabecera y tiempos con punto decimal. Una línea en blanco cortaría el subtítulo. */
    fun vtt(cues: List<TimedText>): String = buildString {
        append("WEBVTT\n\n")
        cues.forEach { cue ->
            append(time(cue.startUs, '.')).append(" --> ").append(time(cue.endUs, '.')).append('\n')
            append(cue.text.lines().filter { it.isNotBlank() }.joinToString("\n").replace("-->", "->")).append("\n\n")
        }
    }

    private fun time(us: Long, separator: Char): String {
        val totalMs = (us / 1000.0).roundToLong().coerceAtLeast(0)
        val ms = totalMs % 1000
        val s = totalMs / 1000 % 60
        val m = totalMs / 60_000 % 60
        val h = totalMs / 3_600_000
        return String.format(Locale.ROOT, "%02d:%02d:%02d%c%03d", h, m, s, separator, ms)
    }
}
