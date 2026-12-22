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

    /** Una frase termina en `. ! ? …`, con comillas o paréntesis de cierre detrás. */
    private val SENTENCE_END = Regex("[.!?…][\"'”’»)\\]]*$")

    /** Palabras por línea que ofrece el editor; 0 deja que decida el ancho de [MAX_LINE_CHARS]. */
    const val MAX_WORDS_PER_LINE = 6

    /**
     * Agrupa [words] (en orden) en subtítulos. Se corta cuando la siguiente palabra no cabe en
     * [maxLines] líneas de [maxLineChars] caracteres y [maxWordsPerLine] palabras (0 sin límite de
     * palabras), tras una pausa, al pasar de [MAX_CUE_US] o al terminar una frase. Cada subtítulo
     * dura al menos [MIN_CUE_US] sin pisar al siguiente, y sus inicios son estrictamente crecientes
     * aunque dos palabras compartan instante.
     */
    fun cues(
        words: List<SpokenWord>,
        maxLineChars: Int = MAX_LINE_CHARS,
        maxLines: Int = MAX_LINES,
        maxWordsPerLine: Int = 0,
    ): List<SubtitleCue> {
        require(maxLines >= 1) { "Se necesita al menos una línea" }
        require(maxWordsPerLine >= 0) { "Las palabras por línea no pueden ser negativas" }
        val clean = words.map { it.copy(text = it.text.trim()) }.filter { it.text.isNotEmpty() }.sortedBy { it.startUs }
        val groups = mutableListOf<List<SpokenWord>>()
        var current = mutableListOf<SpokenWord>()
        for (word in clean) {
            val last = current.lastOrNull()
            val breakHere = last != null && (
                word.startUs - last.endUs > PAUSE_US ||
                    word.endUs - current.first().startUs > MAX_CUE_US ||
                    SENTENCE_END.containsMatchIn(last.text) ||
                    wrap(current.map { it.text } + word.text, maxLineChars, maxWordsPerLine).size > maxLines
                )
            if (breakHere) {
                groups += current
                current = mutableListOf()
            }
            current += word
        }
        if (current.isNotEmpty()) groups += current

        val cues = mutableListOf<SubtitleCue>()
        var cursor = Long.MIN_VALUE
        groups.forEachIndexed { index, group ->
            val start = maxOf(group.first().startUs, cursor)
            val nextStart = groups.getOrNull(index + 1)?.first()?.startUs ?: Long.MAX_VALUE
            val end = maxOf(group.last().endUs, start + MIN_CUE_US).coerceAtMost(nextStart).coerceAtLeast(start + 1)
            cues += build(start, end, group, maxLineChars, maxWordsPerLine)
            cursor = end
        }
        return cues
    }

    /**
     * Palabras con su tiempo de proyecto de los subtítulos de [track], para volver a agruparlas sin
     * transcribir otra vez. Es `null` si algún clip no es un subtítulo transcrito (por ejemplo, un
     * título del usuario o un texto editado a mano): una pista mixta se agrupa por tramos con
     * [regrouped], sin tocar esos clips.
     */
    fun wordsOf(track: Track): List<SpokenWord>? {
        if (track.kind != TrackKind.TEXT || track.clips.isEmpty()) return null
        val words = mutableListOf<SpokenWord>()
        for (clip in track.clips.sortedBy { it.timelineStartUs }) words += wordsOf(clip) ?: return null
        return words.takeIf { it.isNotEmpty() }
    }

    /**
     * Palabras con su tiempo de proyecto de un clip de subtítulo transcrito, o `null` si [clip] no
     * lo es: no es de texto, perdió el tiempo de sus palabras al editarse su contenido o sus rangos
     * no caben en el texto.
     */
    fun wordsOf(clip: Clip): List<SpokenWord>? {
        val spec = clip.text ?: return null
        val karaoke = spec.karaoke?.takeIf { it.words.isNotEmpty() } ?: return null
        val words = mutableListOf<SpokenWord>()
        for (word in karaoke.words) {
            if (word.end > spec.content.length || word.start >= word.end) return null
            if (word.startUs >= clip.timelineDurationUs) continue
            val start = clip.timelineStartUs + word.startUs
            val end = clip.timelineStartUs + word.endUs.coerceAtMost(clip.timelineDurationUs)
            words += SpokenWord(start, maxOf(start, end), spec.content.substring(word.start, word.end))
        }
        return words.takeIf { it.isNotEmpty() }
    }

    /** `true` si [clip] es un subtítulo transcrito: guarda el tiempo de sus palabras. */
    fun isTranscribed(clip: Clip): Boolean = wordsOf(clip) != null

    /**
     * Subtítulos nuevos para los clips transcritos de [track] agrupados como pide [style]. Cada tramo
     * de clips transcritos contiguos se agrupa por separado: los clips que no lo son (títulos del
     * usuario, textos editados a mano) cortan el tramo y se quedan donde están, y ningún subtítulo
     * nuevo pasa del inicio del clip que sigue a su tramo, así que nunca los pisa.
     */
    fun regrouped(track: Track, style: SubtitleStyle): List<SubtitleCue> {
        val clips = track.clips.sortedBy { it.timelineStartUs }
        val cues = mutableListOf<SubtitleCue>()
        var from = 0
        while (from < clips.size) {
            if (!isTranscribed(clips[from])) {
                from++
                continue
            }
            var to = from
            while (to < clips.size && isTranscribed(clips[to])) to++
            val limitUs = clips.getOrNull(to)?.timelineStartUs ?: Long.MAX_VALUE
            val words = clips.subList(from, to).flatMap { wordsOf(it).orEmpty() }
            cues += style.cues(words).map { if (it.endUs > limitUs) it.copy(endUs = limitUs) else it }
            from = to
        }
        return cues
    }

    private fun build(startUs: Long, endUs: Long, words: List<SpokenWord>, maxLineChars: Int, maxWordsPerLine: Int): SubtitleCue {
        val lines = wrap(words.map { it.text }, maxLineChars, maxWordsPerLine)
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
     * Reparte las palabras en líneas de hasta [maxChars] caracteres y [maxWords] palabras (0 sin
     * límite); una palabra más larga ocupa su línea entera. Con dos líneas y sin límite de palabras se
     * equilibran para que la de abajo no quede con una palabra.
     */
    internal fun wrap(words: List<String>, maxChars: Int, maxWords: Int = 0): List<List<String>> {
        val lines = mutableListOf<MutableList<String>>()
        var length = 0
        for (word in words) {
            val line = lines.lastOrNull()
            if (line == null || length + 1 + word.length > maxChars || (maxWords > 0 && line.size >= maxWords)) {
                lines += mutableListOf(word)
                length = word.length
            } else {
                line += word
                length += 1 + word.length
            }
        }
        if (lines.size == 2 && maxWords == 0) {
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
