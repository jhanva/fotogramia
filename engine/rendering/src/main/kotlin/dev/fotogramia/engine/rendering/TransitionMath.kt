package dev.fotogramia.engine.rendering

import dev.fotogramia.engine.model.TransitionType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Referencia en Kotlin de las transiciones del catálogo (ADR-0014). `TransitionEffect` hace lo
 * mismo en GLSL; las pruebas comparan ambos y la vista previa del panel usa esta versión.
 *
 * Coordenadas normalizadas del lienzo con origen arriba a la izquierda. El clip entrante va encima
 * y es el único que decide qué se ve, con su alfa; el saliente queda debajo, siempre opaco, y solo
 * cambia de dónde muestrea (empujes) o se pixela. Así el resultado no depende de que los dos
 * carriles del compositor reciban cuadros del mismo instante.
 */
object TransitionMath {

    /** Muestra de un clip en un píxel. Para el entrante, fuera de [0, 1] es transparente. */
    data class ClipSample(val x: Float, val y: Float, val alpha: Float, val tint: Float)

    /** Ancho del borde suave de las cortinillas, en unidades del campo que recorre el borde. */
    const val EDGE = 0.003f

    /** Tamaño máximo del bloque del pixelado, en fracciones del lado corto. */
    const val MAX_BLOCK = 0.08f

    const val BLINDS = 8f

    /** Escala por debajo de la cual un zoom se considera vacío. */
    const val MIN_SCALE = 1e-3f

    /** Escala inicial del entrante en "alejar": empieza ampliado y vuelve a su tamaño. */
    const val ZOOM_OUT_START = 1.6f

    /** Número que identifica a cada tipo en el shader. */
    fun code(type: TransitionType): Int = type.ordinal

    /** Color de los fundidos a negro o a blanco. */
    fun dipColor(type: TransitionType): Int? = when (type) {
        TransitionType.DIP_BLACK -> 0xFF000000.toInt()
        TransitionType.DIP_WHITE -> 0xFFFFFFFF.toInt()
        else -> null
    }

    /** `true` si el clip saliente también cambia (se mueve o se pixela). */
    fun affectsOutgoing(type: TransitionType): Boolean = isPush(type) || type == TransitionType.PIXELATE

    /**
     * Muestra del clip [incoming] (o del saliente) en ([x], [y]) con progreso [progress] ya
     * suavizado, para un lienzo de proporción [aspect] (ancho entre alto).
     */
    fun sample(type: TransitionType, incoming: Boolean, progress: Float, x: Float, y: Float, aspect: Float): ClipSample {
        val p = progress.coerceIn(0f, 1f)
        if (!incoming) return outgoingSample(type, p, x, y, aspect)
        return when (type) {
            TransitionType.CROSSFADE -> ClipSample(x, y, p, 0f)
            // Primera mitad: el color cubre al saliente; segunda: el entrante sale del color.
            TransitionType.DIP_BLACK, TransitionType.DIP_WHITE ->
                if (p < 0.5f) ClipSample(x, y, 2f * p, 1f) else ClipSample(x, y, 1f, 2f - 2f * p)
            TransitionType.WIPE_LEFT, TransitionType.WIPE_RIGHT, TransitionType.WIPE_UP, TransitionType.WIPE_DOWN,
            TransitionType.IRIS, TransitionType.CLOCK, TransitionType.BLINDS ->
                ClipSample(x, y, wipeOwnership(field(type, x, y, aspect), p), 0f)
            TransitionType.PUSH_LEFT, TransitionType.PUSH_RIGHT, TransitionType.PUSH_UP, TransitionType.PUSH_DOWN,
            TransitionType.SLIDE_LEFT, TransitionType.SLIDE_RIGHT, TransitionType.SLIDE_UP, TransitionType.SLIDE_DOWN -> {
                val (dx, dy) = direction(type)
                val inX = x - dx * (1f - p)
                val inY = y - dy * (1f - p)
                ClipSample(inX, inY, inside(inX, inY), 0f)
            }
            TransitionType.ZOOM_IN -> {
                // Con escala nula el entrante no ocupa nada, ni el píxel central.
                val s = max(p, MIN_SCALE)
                val inX = (x - 0.5f) / s + 0.5f
                val inY = (y - 0.5f) / s + 0.5f
                ClipSample(inX, inY, if (p < MIN_SCALE) 0f else inside(inX, inY), 0f)
            }
            TransitionType.ZOOM_OUT -> {
                val s = ZOOM_OUT_START + (1f - ZOOM_OUT_START) * p
                ClipSample((x - 0.5f) / s + 0.5f, (y - 0.5f) / s + 0.5f, p, 0f)
            }
            TransitionType.PIXELATE -> {
                val (sx, sy) = pixelate(p, x, y, aspect)
                ClipSample(sx, sy, if (p >= 0.5f) 1f else 0f, 0f)
            }
        }
    }

    private fun outgoingSample(type: TransitionType, p: Float, x: Float, y: Float, aspect: Float): ClipSample = when {
        isPush(type) -> {
            // Se recorta al borde para que un desfase entre carriles no deje franjas vacías.
            val (dx, dy) = direction(type)
            ClipSample((x + dx * p).coerceIn(0f, 1f), (y + dy * p).coerceIn(0f, 1f), 1f, 0f)
        }
        type == TransitionType.PIXELATE -> {
            val (sx, sy) = pixelate(p, x, y, aspect)
            ClipSample(sx, sy, 1f, 0f)
        }
        else -> ClipSample(x, y, 1f, 0f)
    }

    /** Centro del bloque del pixelado; los bloques crecen hasta la mitad y vuelven a cero. */
    private fun pixelate(p: Float, x: Float, y: Float, aspect: Float): Pair<Float, Float> {
        val block = MAX_BLOCK * (1f - abs(2f * p - 1f))
        if (block < 1e-4f) return x to y
        val bx = if (aspect < 1f) block else block / aspect
        val by = if (aspect < 1f) block * aspect else block
        return ((floor(x / bx) + 0.5f) * bx).coerceIn(0f, 1f) to ((floor(y / by) + 0.5f) * by).coerceIn(0f, 1f)
    }

    /** Campo que recorre el borde de cada cortinilla, de 0 a 1. */
    fun field(type: TransitionType, x: Float, y: Float, aspect: Float): Float = when (type) {
        TransitionType.WIPE_LEFT -> x
        TransitionType.WIPE_RIGHT -> 1f - x
        TransitionType.WIPE_UP -> y
        TransitionType.WIPE_DOWN -> 1f - y
        TransitionType.IRIS -> {
            val dx = (x - 0.5f) * aspect
            val dy = y - 0.5f
            sqrt(dx * dx + dy * dy) / sqrt(aspect * aspect * 0.25f + 0.25f)
        }
        TransitionType.CLOCK -> {
            // Ángulo desde las doce en sentido horario.
            val angle = atan2((x - 0.5f) * aspect, 0.5f - y)
            ((angle + 2 * PI.toFloat()) % (2 * PI.toFloat())) / (2 * PI.toFloat())
        }
        TransitionType.BLINDS -> {
            val v = y * BLINDS
            v - floor(v)
        }
        else -> error("$type no es una cortinilla")
    }

    /**
     * Peso del clip entrante: 1 donde el borde ya pasó. El umbral se ensancha para que en 0 no
     * asome nada y en 1 cubra todo pese al borde suave.
     */
    fun wipeOwnership(field: Float, progress: Float): Float {
        val threshold = progress * (1f + 2f * EDGE) - EDGE
        return 1f - smoothstep(threshold - EDGE, threshold + EDGE, field)
    }

    /** Lado por el que entra el clip nuevo, como vector unitario con y hacia abajo. */
    fun direction(type: TransitionType): Pair<Float, Float> = when (type) {
        TransitionType.PUSH_LEFT, TransitionType.SLIDE_LEFT -> -1f to 0f
        TransitionType.PUSH_RIGHT, TransitionType.SLIDE_RIGHT -> 1f to 0f
        TransitionType.PUSH_UP, TransitionType.SLIDE_UP -> 0f to -1f
        TransitionType.PUSH_DOWN, TransitionType.SLIDE_DOWN -> 0f to 1f
        else -> 0f to 0f
    }

    private fun isPush(type: TransitionType) = type in setOf(
        TransitionType.PUSH_LEFT, TransitionType.PUSH_RIGHT, TransitionType.PUSH_UP, TransitionType.PUSH_DOWN,
    )

    fun inside(x: Float, y: Float): Float = if (x in 0f..1f && y in 0f..1f) 1f else 0f

    private fun smoothstep(edge0: Float, edge1: Float, v: Float): Float {
        val t = ((v - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Mezcla lineal de dos colores ARGB opacos. */
    fun mix(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun ch(shift: Int) = (((a shr shift) and 0xFF) * (1f - k) + ((b shr shift) and 0xFF) * k + 0.5f).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /**
     * Color final de un píxel con el saliente debajo y el entrante encima. Sirve a la vista previa
     * y a las pruebas; [outgoing] y [incoming] devuelven el color de cada clip.
     */
    fun composite(
        type: TransitionType,
        progress: Float,
        x: Float,
        y: Float,
        aspect: Float,
        outgoing: (Float, Float) -> Int,
        incoming: (Float, Float) -> Int,
    ): Int {
        val dip = dipColor(type) ?: 0xFF000000.toInt()
        val out = sample(type, false, progress, x, y, aspect)
        val below = outgoing(out.x, out.y)
        val inS = sample(type, true, progress, x, y, aspect)
        val alpha = inS.alpha * inside(inS.x, inS.y)
        if (alpha <= 0f) return below
        val above = mix(incoming(inS.x.coerceIn(0f, 1f), inS.y.coerceIn(0f, 1f)), dip, inS.tint)
        return mix(below, above, alpha)
    }
}
