package dev.fotogramia.engine.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Colocación de un clip sobre el lienzo (ADR-0013). Tras ajustar el medio al lienzo se aplica,
 * en este orden: recorte de la fuente, volteos, escala, rotación y desplazamiento.
 *
 * [offsetX] y [offsetY] van en fracciones del lienzo desde el centro: 0.5 lleva el centro del
 * clip al borde derecho (o superior). Los valores animables admiten
 * keyframes en tiempo relativo del clip (ADR-0016).
 */
@Serializable
data class ClipTransform(
    val offsetX: AnimatedValue = AnimatedValue.of(0f),
    val offsetY: AnimatedValue = AnimatedValue.of(0f),
    val scale: AnimatedValue = AnimatedValue.of(1f),
    val rotationDegrees: AnimatedValue = AnimatedValue.of(0f),
    val opacity: AnimatedValue = AnimatedValue.of(1f),
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val crop: CropRect = CropRect.FULL,
) {
    /** `true` si no mueve, escala, rota, voltea, recorta ni cambia la opacidad. */
    val isIdentity: Boolean
        get() = this == IDENTITY

    /** `true` si alguna propiedad tiene keyframes. */
    val isAnimated: Boolean
        get() = animated.any { it.isAnimated }

    /** Tiempos de clip con keyframe en alguna propiedad, ordenados y sin repetir (ADR-0016). */
    val keyframeTimes: List<Long>
        get() = animated.flatMap { value -> value.keyframes.map { it.timeUs } }.distinct().sorted()

    /** Aplica [transform] a las cinco propiedades animables. */
    fun mapAnimated(transform: (AnimatedValue) -> AnimatedValue): ClipTransform = copy(
        offsetX = transform(offsetX),
        offsetY = transform(offsetY),
        scale = transform(scale),
        rotationDegrees = transform(rotationDegrees),
        opacity = transform(opacity),
    )

    fun shifted(deltaUs: Long): ClipTransform = mapAnimated { it.shifted(deltaUs) }

    fun scaledTime(factor: Double): ClipTransform = mapAnimated { it.scaledTime(factor) }

    /** La transformación que se ve en [timeUs], sin animación (para congelar un cuadro). */
    fun frozenAt(timeUs: Long): ClipTransform = mapAnimated { it.frozenAt(timeUs) }

    /** Keyframe en [timeUs] en todas las propiedades, con el valor actual de cada una. */
    fun withKeyframeAt(timeUs: Long): ClipTransform = mapAnimated { it.withKeyframeAt(timeUs) }

    fun withoutKeyframeAt(timeUs: Long): ClipTransform = mapAnimated { it.withoutKeyframeAt(timeUs) }

    fun withInterpolationAt(timeUs: Long, interpolation: Interpolation): ClipTransform =
        mapAnimated { it.withInterpolationAt(timeUs, interpolation) }

    /** `true` si hay un keyframe en [timeUs] en alguna propiedad. */
    fun hasKeyframeAt(timeUs: Long): Boolean = animated.any { it.keyframeAt(timeUs) != null }

    private val animated: List<AnimatedValue>
        get() = listOf(offsetX, offsetY, scale, rotationDegrees, opacity)

    companion object {
        val IDENTITY = ClipTransform()
    }
}

/** Región visible de la fuente en fracciones de su ancho y alto, con origen arriba a la izquierda. */
@Serializable
data class CropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    init {
        require(left in 0f..1f && right in 0f..1f && top in 0f..1f && bottom in 0f..1f) {
            "El recorte debe estar dentro de la fuente"
        }
        require(right - left >= MIN_SIZE && bottom - top >= MIN_SIZE) { "El recorte es demasiado pequeño" }
    }

    val isFull: Boolean get() = this == FULL

    companion object {
        const val MIN_SIZE = 0.05f
        val FULL = CropRect()
    }
}

@Serializable
enum class TextFont { SANS, SERIF, MONO, CONDENSED }

@Serializable
enum class TextAlignment { START, CENTER, END }

/**
 * Contenido y estilo de un clip de texto. El tamaño es una fracción del alto del lienzo para
 * que el texto conserve su proporción al cambiar la resolución de salida. Los colores son ARGB.
 */
@Serializable
data class TextSpec(
    val content: String,
    val font: TextFont = TextFont.SANS,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val sizeFraction: Float = 0.06f,
    val color: Int = WHITE,
    val align: TextAlignment = TextAlignment.CENTER,
    val strokeColor: Int = BLACK,
    /** Grosor del contorno en fracciones del tamaño de letra; 0 sin contorno. */
    val strokeWidth: Float = 0f,
    /** Caja de fondo detrás del texto; 0 (transparente) la desactiva. */
    val backgroundColor: Int = 0,
    val shadow: Boolean = false,
    /** Animaciones de entrada y salida y bucle mientras se ve (ADR-0019). */
    val animationIn: TextAnimation? = null,
    val animationOut: TextAnimation? = null,
    val loop: TextLoopType? = null,
) {
    init {
        require(sizeFraction in 0.01f..0.5f) { "Tamaño de texto fuera de rango" }
        require(strokeWidth in 0f..0.3f) { "Grosor de contorno fuera de rango" }
    }

    companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val BLACK = 0xFF000000.toInt()
    }
}

/** Relleno del lienzo donde los clips no lo cubren (barras o lienzo con otra proporción). */
@Serializable
sealed interface Background {

    @Serializable
    @SerialName("solid")
    data class Solid(val color: Int = TextSpec.BLACK) : Background

    /** Degradado lineal; [angleDegrees] 0 va de izquierda a derecha y 90 de abajo arriba. */
    @Serializable
    @SerialName("gradient")
    data class Gradient(val startColor: Int, val endColor: Int, val angleDegrees: Float = 90f) : Background

    /** Cada clip de la pista principal, ampliado hasta cubrir el lienzo y desenfocado. */
    @Serializable
    @SerialName("blur")
    data class Blur(val sigma: Float = 24f) : Background {
        init {
            require(sigma in 1f..100f) { "Desenfoque fuera de rango" }
        }
    }

    companion object {
        val DEFAULT: Background = Solid()
    }
}
