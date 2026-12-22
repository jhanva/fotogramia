package dev.fotogramia.engine.model

/**
 * Aspecto de unos subtítulos (ADR-0022): estilo del texto, posición, cómo se resalta la palabra
 * que suena y cómo se agrupan las palabras en líneas. Es lo único que cambia al restilizar unos
 * subtítulos ya generados: el texto y el tiempo de cada palabra se conservan.
 *
 * [offsetY] va en fracciones del alto del lienzo desde el centro (negativo, hacia abajo).
 * [maxWordsPerLine] 0 deja que decida el ancho de [maxLineChars].
 */
data class SubtitleStyle(
    val id: String = "personalizado",
    val name: String = "Personalizado",
    val text: TextSpec = TextSpec(content = "", bold = true, sizeFraction = 0.045f, strokeWidth = 0.12f),
    val offsetY: Float = -0.34f,
    val karaoke: KaraokeStyle = KaraokeStyle.NONE,
    val highlightColor: Int = Karaoke.YELLOW,
    val highlightBackground: Int = 0,
    val highlightScale: Float = 1f,
    val maxLines: Int = SubtitleBuilder.MAX_LINES,
    val maxWordsPerLine: Int = 0,
    val maxLineChars: Int = SubtitleBuilder.MAX_LINE_CHARS,
) {
    init {
        require(maxLines in 1..MAX_LINES) { "Líneas por subtítulo fuera de rango" }
        require(maxWordsPerLine in 0..SubtitleBuilder.MAX_WORDS_PER_LINE) { "Palabras por línea fuera de rango" }
        require(offsetY in -MAX_OFFSET..MAX_OFFSET) { "Posición del subtítulo fuera de rango" }
    }

    /** `true` si resalta la palabra que suena. */
    val isKaraoke: Boolean get() = karaoke != KaraokeStyle.NONE

    /** Posición del subtítulo sobre [base]: solo cambia la vertical. */
    fun place(base: ClipTransform = ClipTransform.IDENTITY): ClipTransform = base.copy(offsetY = AnimatedValue.of(offsetY))

    /** Texto de [cue] con este estilo; guarda siempre el tiempo de cada palabra. */
    fun specFor(cue: SubtitleCue): TextSpec = text.copy(content = cue.text, karaoke = karaokeFor(cue.karaokeWords()))

    /** Resaltado de este estilo sobre [words]. */
    fun karaokeFor(words: List<KaraokeWord>): Karaoke =
        Karaoke(words, highlightColor, karaoke, highlightBackground, highlightScale)

    /** Agrupa [words] en subtítulos según las líneas y palabras por línea de este estilo. */
    fun cues(words: List<SpokenWord>): List<SubtitleCue> = SubtitleBuilder.cues(words, maxLineChars, maxLines, maxWordsPerLine)

    /**
     * Aplica este estilo a un clip de texto ya existente: cambia la apariencia y conserva el
     * contenido, el tiempo de las palabras y las animaciones que el usuario añadió al clip.
     */
    fun restyle(old: TextSpec): TextSpec {
        val words = old.karaoke?.words
        return text.copy(
            content = old.content,
            animationIn = text.animationIn ?: old.animationIn,
            animationOut = text.animationOut ?: old.animationOut,
            loop = text.loop ?: old.loop,
            karaoke = if (words.isNullOrEmpty()) null else karaokeFor(words),
        )
    }

    companion object {
        const val MAX_LINES = 2

        /** Mayor desplazamiento vertical que ofrece el editor, en fracciones del lienzo. */
        const val MAX_OFFSET = 0.45f

        val DEFAULT = SubtitleStyle()
    }
}

/**
 * Plantillas de subtítulos pensadas para video vertical 9:16 (ADR-0022): letra grande, pocas
 * palabras por línea y fuera de las zonas que tapan los botones de las redes.
 */
object SubtitleStyles {
    private const val BLACK = TextSpec.BLACK
    private const val WHITE = TextSpec.WHITE
    private const val BOX = 0xCC000000.toInt()
    private const val GREEN = 0xFF69F0AE.toInt()
    private const val CYAN = 0xFF4DD0E1.toInt()
    private const val TEAL = 0xFF006064.toInt()
    private const val PINK = 0xFFFF4081.toInt()

    val all: List<SubtitleStyle> = listOf(
        SubtitleStyle(
            id = "clasico", name = "Clásico",
            text = TextSpec("", bold = true, sizeFraction = 0.045f, strokeWidth = 0.12f),
            offsetY = -0.30f,
        ),
        SubtitleStyle(
            id = "karaoke", name = "Karaoke",
            text = TextSpec("", bold = true, sizeFraction = 0.05f, strokeWidth = 0.12f),
            offsetY = -0.28f, karaoke = KaraokeStyle.WORD,
        ),
        SubtitleStyle(
            id = "impacto", name = "Impacto",
            text = TextSpec("", bold = true, sizeFraction = 0.075f, strokeWidth = 0.14f, shadow = true),
            offsetY = -0.10f, karaoke = KaraokeStyle.WORD, highlightColor = GREEN, highlightScale = 1.2f,
            maxLines = 1, maxWordsPerLine = 2,
        ),
        SubtitleStyle(
            id = "pastilla", name = "Pastilla",
            text = TextSpec("", bold = true, sizeFraction = 0.06f, strokeWidth = 0.04f, shadow = true),
            offsetY = -0.18f, karaoke = KaraokeStyle.WORD, highlightColor = BLACK,
            highlightBackground = Karaoke.YELLOW, highlightScale = 1.08f, maxLines = 1, maxWordsPerLine = 3,
        ),
        SubtitleStyle(
            id = "caja", name = "Caja",
            text = TextSpec("", sizeFraction = 0.045f, backgroundColor = BOX),
            offsetY = -0.32f, karaoke = KaraokeStyle.FILL, highlightColor = Karaoke.YELLOW, maxWordsPerLine = 4,
        ),
        SubtitleStyle(
            id = "neon", name = "Neón",
            text = TextSpec("", bold = true, sizeFraction = 0.06f, color = CYAN, strokeColor = TEAL, strokeWidth = 0.1f, shadow = true),
            offsetY = -0.22f, karaoke = KaraokeStyle.WORD, highlightColor = WHITE, highlightBackground = PINK,
            maxLines = 1, maxWordsPerLine = 3,
        ),
        SubtitleStyle(
            id = "cine", name = "Cine",
            text = TextSpec("", font = TextFont.SERIF, italic = true, sizeFraction = 0.04f, strokeWidth = 0.06f, shadow = true),
            offsetY = -0.36f,
        ),
    )

    fun byId(id: String): SubtitleStyle? = all.firstOrNull { it.id == id }
}

/** Subtítulos de muestra para la vista previa animada del editor: pasan por el mismo camino que los reales. */
object SubtitleSample {
    private const val WORD_US = 380_000L

    /** Frase de muestra con sus tiempos. */
    val words: List<SpokenWord> = "Así se verá cada palabra mientras suena en tu video vertical"
        .split(' ')
        .mapIndexed { i, text -> SpokenWord(i * WORD_US, i * WORD_US + WORD_US - 40_000, text) }

    /** Subtítulos de muestra agrupados como pide [style]. */
    fun cues(style: SubtitleStyle): List<SubtitleCue> = style.cues(words)
}

/** Dónde están los subtítulos de un proyecto y cómo reconocerlos. */
object SubtitleTracks {

    /**
     * Pista de subtítulos sobre la que actúan exportar y restilizar: la pista de texto seleccionada
     * o, si no, la última con algún subtítulo transcrito (guarda el tiempo de sus palabras) y, si no
     * hay, la última pista de texto con clips salvo con [onlyTranscribed]: restilizar no debe tocar
     * los títulos que el usuario escribió. Una pista que mezcla títulos y subtítulos cuenta como de
     * subtítulos.
     */
    fun find(project: Project, selectedTrackId: String?, onlyTranscribed: Boolean = false): Track? {
        val texts = project.tracks.filter { it.kind == TrackKind.TEXT && it.clips.isNotEmpty() }
        return texts.firstOrNull { it.id == selectedTrackId }
            ?: texts.lastOrNull { track -> track.clips.any { SubtitleBuilder.isTranscribed(it) } }
            ?: texts.lastOrNull().takeUnless { onlyTranscribed }
    }
}
