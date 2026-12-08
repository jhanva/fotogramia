package dev.fotogramia.engine.model

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Animaciones de entrada y salida de un clip de texto (ADR-0019). La salida es la entrada al
 * revés: el texto que entra subiendo sale bajando por donde vino.
 */
@Serializable
enum class TextAnimationType(val label: String) {
    FADE("Fundido"),
    RISE("Subir"),
    DROP("Caer"),
    SLIDE("Deslizar"),
    ZOOM("Zoom"),
    POP("Rebote"),
    TYPEWRITER("Máquina de escribir"),
    WORDS("Palabras"),
    WIPE("Barrido"),
}

@Serializable
data class TextAnimation(val type: TextAnimationType, val durationUs: Long = DEFAULT_DURATION_US) {
    init {
        require(durationUs in MIN_DURATION_US..MAX_DURATION_US) { "Duración de animación fuera de rango" }
    }

    companion object {
        const val DEFAULT_DURATION_US = 600_000L
        const val MIN_DURATION_US = 100_000L
        const val MAX_DURATION_US = 5_000_000L
    }
}

/** Movimiento continuo mientras el texto está en pantalla. */
@Serializable
enum class TextLoopType(val label: String) {
    PULSE("Latido"),
    FLOAT("Flotar"),
    BLINK("Parpadeo"),
}

/**
 * Estado del texto en un instante, que se compone con la transformación del clip: [alpha]
 * multiplica la opacidad, [dx] y [dy] desplazan en fracciones del lienzo (y hacia arriba),
 * [scale] multiplica la escala, [reveal] es la fracción de caracteres visibles (o de palabras con
 * [byWords]) y [wipe] la fracción del ancho visible de izquierda a derecha.
 */
data class TextFrame(
    val alpha: Float = 1f,
    val dx: Float = 0f,
    val dy: Float = 0f,
    val scale: Float = 1f,
    val reveal: Float = 1f,
    val byWords: Boolean = false,
    val wipe: Float = 1f,
) {
    val isIdentity: Boolean get() = this == IDENTITY

    companion object {
        val IDENTITY = TextFrame()
    }
}

object TextMotion {
    /** Desplazamiento de las animaciones de movimiento, en fracción del lienzo. */
    const val TRAVEL = 0.12f

    /**
     * Estado del texto [spec] en el tiempo de clip [clipTimeUs] de un clip de [durationUs]. Si la
     * entrada y la salida no caben juntas, cada una se acorta a la mitad del clip.
     */
    fun at(spec: TextSpec, clipTimeUs: Long, durationUs: Long): TextFrame {
        var frame = TextFrame.IDENTITY
        val half = max(1L, durationUs / 2)
        spec.animationIn?.let { animation ->
            val length = min(animation.durationUs, half)
            if (clipTimeUs < length) frame = combine(frame, phase(animation.type, clipTimeUs.toFloat() / length))
        }
        spec.animationOut?.let { animation ->
            val length = min(animation.durationUs, half)
            val remaining = durationUs - clipTimeUs
            if (remaining < length) frame = combine(frame, phase(animation.type, remaining.coerceAtLeast(0).toFloat() / length))
        }
        spec.loop?.let { frame = combine(frame, loop(it, clipTimeUs)) }
        return frame
    }

    /** Estado de una animación de entrada en el progreso [p] (0 al empezar, 1 al terminar). */
    fun phase(type: TextAnimationType, p: Float): TextFrame {
        val t = p.coerceIn(0f, 1f)
        val out = easeOutCubic(t)
        return when (type) {
            TextAnimationType.FADE -> TextFrame(alpha = t)
            TextAnimationType.RISE -> TextFrame(alpha = out, dy = -TRAVEL * (1 - out))
            TextAnimationType.DROP -> TextFrame(alpha = out, dy = TRAVEL * (1 - out))
            TextAnimationType.SLIDE -> TextFrame(alpha = out, dx = -TRAVEL * 2 * (1 - out))
            TextAnimationType.ZOOM -> TextFrame(alpha = out, scale = 0.5f + 0.5f * out)
            TextAnimationType.POP -> TextFrame(alpha = min(1f, t * 3), scale = easeOutBack(t).coerceAtLeast(0f))
            TextAnimationType.TYPEWRITER -> TextFrame(reveal = t)
            TextAnimationType.WORDS -> TextFrame(reveal = t, byWords = true)
            TextAnimationType.WIPE -> TextFrame(wipe = out)
        }
    }

    /** Bucles con periodo fijo, en tiempo de clip. */
    fun loop(type: TextLoopType, clipTimeUs: Long): TextFrame {
        val seconds = clipTimeUs / 1_000_000.0
        return when (type) {
            TextLoopType.PULSE -> TextFrame(scale = 1f + 0.06f * sin(2 * PI * seconds / 0.8).toFloat())
            TextLoopType.FLOAT -> TextFrame(dy = 0.015f * sin(2 * PI * seconds / 2.0).toFloat())
            TextLoopType.BLINK -> TextFrame(alpha = if ((seconds / 0.5).toInt() % 2 == 0) 1f else 0.25f)
        }
    }

    private fun combine(a: TextFrame, b: TextFrame) = TextFrame(
        alpha = a.alpha * b.alpha,
        dx = a.dx + b.dx,
        dy = a.dy + b.dy,
        scale = a.scale * b.scale,
        reveal = min(a.reveal, b.reveal),
        byWords = if (b.reveal < 1f) b.byWords else a.byWords,
        wipe = min(a.wipe, b.wipe),
    )

    private fun easeOutCubic(t: Float) = 1f - (1f - t).pow(3)

    /** Sobrepasa el final un 10 % y vuelve: el "rebote" de [TextAnimationType.POP]. */
    private fun easeOutBack(t: Float): Float {
        val c1 = 1.70158f
        val c3 = c1 + 1f
        return 1f + c3 * (t - 1f).pow(3) + c1 * (t - 1f).pow(2)
    }

    /**
     * Caracteres visibles de [text] para una fracción [reveal]: por caracteres o por palabras
     * completas (cuenta los espacios que las separan).
     */
    fun visibleChars(text: String, reveal: Float, byWords: Boolean): Int {
        if (reveal >= 1f) return text.length
        if (reveal <= 0f) return 0
        if (!byWords) return (text.length * reveal).toInt()
        val words = Regex("\\S+").findAll(text).toList()
        if (words.isEmpty()) return text.length
        val shown = (words.size * reveal).toInt()
        return if (shown == 0) 0 else words[shown - 1].range.last + 1
    }
}
