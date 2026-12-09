package dev.fotogramia.engine.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Forma de una máscara geométrica. La lineal deja visible un semiplano. */
@Serializable
enum class MaskShape { RECTANGLE, ELLIPSE, LINEAR }

/**
 * Máscara geométrica de un clip de video (ADR-0014), en fracciones del medio tras su recorte, con
 * origen arriba a la izquierda. Se aplica antes de ajustar el medio al lienzo, así acompaña al
 * clip cuando se transforma.
 *
 * [width] y [height] son el tamaño de la forma (en la lineal no se usan); [feather] es el ancho
 * del borde suave en fracciones del lado corto. La lineal deja visible el lado al que apunta la
 * normal: con rotación 0 la mitad superior.
 */
@Serializable
data class ClipMask(
    val shape: MaskShape = MaskShape.ELLIPSE,
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val width: Float = 0.6f,
    val height: Float = 0.6f,
    val rotationDegrees: Float = 0f,
    val feather: Float = 0.02f,
    val inverted: Boolean = false,
) {
    init {
        require(centerX in -1f..2f && centerY in -1f..2f) { "Centro de máscara fuera de rango" }
        require(width in MIN_SIZE..MAX_SIZE && height in MIN_SIZE..MAX_SIZE) { "Tamaño de máscara fuera de rango" }
        require(feather in 0f..MAX_FEATHER) { "Suavizado fuera de rango" }
        require(rotationDegrees.isFinite()) { "Rotación inválida" }
    }

    companion object {
        const val MIN_SIZE = 0.02f
        const val MAX_SIZE = 2f
        const val MAX_FEATHER = 0.5f
    }
}

/** Clave de color de un clip de video: vuelve transparente un color (chroma) o un rango de luz (luma). */
@Serializable
sealed interface ClipKey {

    /**
     * Chroma key en CbCr. [similarity] es la distancia al color clave por debajo de la cual el
     * píxel desaparece, [smoothness] el ancho de la transición y [spill] cuánto se desatura el
     * borde teñido por el fondo.
     */
    @Serializable
    @SerialName("chroma")
    data class Chroma(
        val color: Int = GREEN,
        val similarity: Float = 0.18f,
        val smoothness: Float = 0.08f,
        val spill: Float = 0.5f,
    ) : ClipKey {
        init {
            require(similarity in 0f..1f && smoothness in 0f..1f && spill in 0f..1f) { "Parámetros de chroma fuera de rango" }
        }
    }

    /**
     * Luma key: desaparecen los píxeles por debajo de [threshold] de luminancia, o por encima si
     * [keepDark] es verdadero.
     */
    @Serializable
    @SerialName("luma")
    data class Luma(
        val threshold: Float = 0.15f,
        val smoothness: Float = 0.05f,
        val keepDark: Boolean = false,
    ) : ClipKey {
        init {
            require(threshold in 0f..1f && smoothness in 0f..1f) { "Parámetros de luma fuera de rango" }
        }
    }

    companion object {
        /** Verde y azul de croma habituales (sRGB opaco). */
        const val GREEN = 0xFF00B140.toInt()
        const val BLUE = 0xFF0047BB.toInt()
    }
}

/** Qué se hace con el fondo detrás de la persona (ADR-0022). */
@Serializable
enum class PersonMatteMode {
    /** El fondo se vuelve transparente: deja ver las pistas de debajo o el fondo del proyecto. */
    REMOVE,

    /** El fondo se desenfoca y la persona queda nítida. */
    BLUR,
}

/**
 * Recorte de la persona de un clip de video con el segmentador de selfies, cuadro a cuadro
 * (ADR-0022). [blur] es el radio del desenfoque en fracciones del lado corto; [softness] suaviza
 * el borde de la máscara (0 duro, 1 muy suave).
 */
@Serializable
data class PersonMatte(
    val mode: PersonMatteMode = PersonMatteMode.REMOVE,
    val blur: Float = 0.02f,
    val softness: Float = 0.3f,
) {
    init {
        require(blur in 0f..MAX_BLUR) { "Desenfoque fuera de rango" }
        require(softness in 0f..1f) { "Suavizado fuera de rango" }
    }

    companion object {
        const val MAX_BLUR = 0.05f
    }
}
