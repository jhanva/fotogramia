package dev.fotogramia.engine.rendering

import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.Karaoke
import dev.fotogramia.engine.model.KaraokeStyle
import dev.fotogramia.engine.model.KaraokeWord
import dev.fotogramia.engine.model.Keyframe
import dev.fotogramia.engine.model.TextAlignment
import dev.fotogramia.engine.model.TextAnimation
import dev.fotogramia.engine.model.TextAnimationType
import dev.fotogramia.engine.model.TextFont
import dev.fotogramia.engine.model.TextLoopType
import dev.fotogramia.engine.model.TextSpec

/** Un conjunto de capas de texto que se dibujan juntas, con un nombre para los mensajes de fallo. */
internal class TextScenario(val name: String, val layers: List<TextLayer>) {

    /**
     * Tiempos de presentación a 30 fps hasta poco después de la última capa, más los instantes
     * exactos de inicio y fin de cada capa y el anterior a cada uno.
     */
    fun times(stepUs: Long = 33_333L): List<Long> {
        val end = layers.maxOf { it.endPtsUs } + 200_000L
        val regular = generateSequence(0L) { it + stepUs }.takeWhile { it <= end }
        val edges = layers.flatMap { listOf(it.startPtsUs - 1, it.startPtsUs, it.endPtsUs - 1, it.endPtsUs) }.filter { it >= 0 }
        return (regular + edges).distinct().sorted().toList()
    }
}

internal object TextScenarios {

    private fun at(offsetX: Float = 0f, offsetY: Float = 0f, opacity: Float = 1f) = ClipTransform(
        offsetX = AnimatedValue.of(offsetX),
        offsetY = AnimatedValue.of(offsetY),
        opacity = AnimatedValue.of(opacity),
    )

    private fun ramp(from: Float, to: Float, endUs: Long) = AnimatedValue(keyframes = listOf(Keyframe(0L, from), Keyframe(endUs, to)))

    /** Una palabra cada [wordUs], con los rangos de caracteres reales de [text]. */
    fun karaokeWords(text: String, wordUs: Long): List<KaraokeWord> =
        Regex("\\S+").findAll(text).mapIndexed { index, match ->
            KaraokeWord(index * wordUs, (index + 1) * wordUs, match.range.first, match.range.last + 1)
        }.toList()

    val all: List<TextScenario> by lazy {
        listOf(
            fixedTitle(),
            fades(),
            reveals(),
            loops(),
            karaoke(),
            keyframed(),
            overlapping(),
            offscreenAndBlank(),
        )
    }

    val fixed: TextScenario get() = all.first { it.name == FIXED }
    val karaokeScenario: TextScenario get() = all.first { it.name == KARAOKE }

    const val FIXED = "titulo fijo con contorno, sombra y caja"
    const val KARAOKE = "karaoke relleno y palabra"

    private fun fixedTitle() = TextScenario(
        FIXED,
        listOf(
            TextLayer(
                1_000_000L,
                4_000_000L,
                TextSpec(
                    content = "Título de prueba",
                    sizeFraction = 0.08f,
                    bold = true,
                    strokeWidth = 0.08f,
                    shadow = true,
                    backgroundColor = 0x99203040.toInt(),
                ),
                at(offsetY = -0.3f),
            ),
        ),
    )

    private fun fades() = TextScenario(
        "fundidos y entradas con movimiento",
        listOf(
            TextLayer(
                0L,
                3_000_000L,
                TextSpec(
                    content = "Entra y sale",
                    sizeFraction = 0.07f,
                    shadow = true,
                    animationIn = TextAnimation(TextAnimationType.FADE, 600_000L),
                    animationOut = TextAnimation(TextAnimationType.RISE, 500_000L),
                ),
                at(opacity = 0.8f),
            ),
            TextLayer(
                500_000L,
                2_500_000L,
                TextSpec(
                    content = "Rebote y zoom",
                    sizeFraction = 0.06f,
                    italic = true,
                    animationIn = TextAnimation(TextAnimationType.POP, 700_000L),
                    animationOut = TextAnimation(TextAnimationType.ZOOM, 400_000L),
                ),
                at(offsetY = -0.25f),
            ),
        ),
    )

    private fun reveals() = TextScenario(
        "maquina de escribir, palabras y barrido",
        listOf(
            TextLayer(
                0L,
                3_000_000L,
                TextSpec(
                    content = "Primera línea\nSegunda línea más larga",
                    sizeFraction = 0.05f,
                    align = TextAlignment.START,
                    animationIn = TextAnimation(TextAnimationType.TYPEWRITER, 1_200_000L),
                ),
                at(offsetY = 0.25f),
            ),
            TextLayer(
                0L,
                3_000_000L,
                TextSpec(
                    content = "Una dos tres cuatro cinco seis",
                    sizeFraction = 0.05f,
                    font = TextFont.SERIF,
                    animationIn = TextAnimation(TextAnimationType.WORDS, 1_200_000L),
                    animationOut = TextAnimation(TextAnimationType.WORDS, 800_000L),
                ),
                at(),
            ),
            TextLayer(
                0L,
                3_000_000L,
                TextSpec(
                    content = "Barrido",
                    sizeFraction = 0.09f,
                    strokeWidth = 0.06f,
                    animationIn = TextAnimation(TextAnimationType.WIPE, 900_000L),
                    animationOut = TextAnimation(TextAnimationType.WIPE, 900_000L),
                ),
                at(offsetY = -0.25f),
            ),
        ),
    )

    private fun loops() = TextScenario(
        "bucles de latido, flotar y parpadeo",
        listOf(
            TextLoopType.PULSE to -0.3f,
            TextLoopType.FLOAT to 0f,
            TextLoopType.BLINK to 0.3f,
        ).map { (loop, y) ->
            TextLayer(
                0L,
                3_000_000L,
                TextSpec(content = loop.name, sizeFraction = 0.06f, loop = loop, backgroundColor = 0x66000000),
                at(offsetY = y),
            )
        },
    )

    private fun karaoke(): TextScenario {
        val text = "Esto es una prueba de karaoke largo"
        val words = karaokeWords(text, 300_000L)
        val end = words.last().endUs + 300_000L
        return TextScenario(
            KARAOKE,
            listOf(
                TextLayer(
                    0L,
                    end,
                    TextSpec(
                        content = text,
                        sizeFraction = 0.06f,
                        bold = true,
                        strokeWidth = 0.06f,
                        karaoke = Karaoke(
                            words = words,
                            highlightColor = 0xFFFFD54F.toInt(),
                            style = KaraokeStyle.FILL,
                            highlightBackground = 0xCC112233.toInt(),
                            highlightScale = 1.3f,
                        ),
                    ),
                    at(),
                ),
                TextLayer(
                    0L,
                    end,
                    TextSpec(
                        content = text,
                        sizeFraction = 0.05f,
                        shadow = true,
                        karaoke = Karaoke(words = words, highlightColor = 0xFF40C4FF.toInt(), style = KaraokeStyle.WORD),
                    ),
                    at(offsetY = -0.3f),
                ),
            ),
        )
    }

    private fun keyframed() = TextScenario(
        "transformacion con keyframes y volteo",
        listOf(
            TextLayer(
                0L,
                2_500_000L,
                TextSpec(content = "Gira y escala", sizeFraction = 0.07f, strokeWidth = 0.05f, shadow = true),
                ClipTransform(
                    offsetX = ramp(-0.3f, 0.3f, 2_000_000L),
                    rotationDegrees = ramp(0f, 45f, 2_000_000L),
                    scale = ramp(1f, 1.5f, 2_000_000L),
                    opacity = ramp(1f, 0.3f, 2_000_000L),
                    flipHorizontal = true,
                ),
            ),
        ),
    )

    private fun overlapping() = TextScenario(
        "capas solapadas con alfa, capa lejana y texto que se ajusta",
        listOf(
            TextLayer(0L, 3_000_000L, TextSpec(content = "Capa uno", sizeFraction = 0.12f, backgroundColor = 0x8000AA00.toInt()), at(offsetX = -0.1f, opacity = 0.6f)),
            TextLayer(
                500_000L,
                3_500_000L,
                TextSpec(content = "Capa dos", sizeFraction = 0.12f, color = 0xFFFF4040.toInt(), shadow = true),
                at(offsetY = 0.03f, opacity = 0.6f),
            ),
            TextLayer(
                1_000_000L,
                2_000_000L,
                TextSpec(content = "Capa tres", sizeFraction = 0.1f, animationIn = TextAnimation(TextAnimationType.FADE, 400_000L)),
                at(offsetX = 0.1f, offsetY = -0.02f, opacity = 0.6f),
            ),
            TextLayer(0L, 4_000_000L, TextSpec(content = "Pie fijo", sizeFraction = 0.05f), at(offsetY = -0.4f)),
            TextLayer(
                0L,
                3_000_000L,
                TextSpec(content = "Texto muy largo que debe ajustarse al ancho disponible", sizeFraction = 0.05f),
                ClipTransform(offsetY = AnimatedValue.of(0.35f), scale = ramp(1f, 3f, 2_000_000L)),
            ),
        ),
    )

    private fun offscreenAndBlank() = TextScenario(
        "fuera del cuadro, parcial y en blanco",
        listOf(
            TextLayer(0L, 2_000_000L, TextSpec(content = "Fuera"), at(offsetX = 3f)),
            TextLayer(0L, 2_000_000L, TextSpec(content = "Medio fuera", sizeFraction = 0.08f), ClipTransform(offsetX = AnimatedValue.of(0.45f), scale = AnimatedValue.of(2f))),
            TextLayer(0L, 2_000_000L, TextSpec(content = "   "), at()),
            TextLayer(0L, 2_000_000L, TextSpec(content = "Invisible"), at(opacity = 0f)),
        ),
    )
}
