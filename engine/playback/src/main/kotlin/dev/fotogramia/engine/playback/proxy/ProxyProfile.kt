package dev.fotogramia.engine.playback.proxy

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Rango del medio original, en microsegundos de su propio tiempo de fuente. */
internal data class ProxyRange(val startUs: Long, val endUs: Long) {
    init {
        require(startUs >= 0 && endUs > startUs) { "Rango de proxy inválido: $startUs..$endUs" }
    }

    val durationUs: Long get() = endUs - startUs

    /** [other] cabe entero dentro de este rango. */
    operator fun contains(other: ProxyRange): Boolean = other.startUs >= startUs && other.endUs <= endUs
}

/** Tamaño en píxeles de un cuadro tal como se ve (ya girado), no como está almacenado. */
internal data class ProxySize(val width: Int, val height: Int)

/**
 * Perfil de codificación del proxy: H.264 con el lado corto fijado en [shortSide] píxeles. Los
 * cuadros clave llegan cada [gopSeconds] segundos para que un salto de la vista previa empiece
 * cerca del destino.
 */
internal data class ProxyProfile(val shortSide: Int, val gopSeconds: Float = DEFAULT_GOP_SECONDS) {
    init {
        require(shortSide in SUPPORTED_SHORT_SIDES) { "Lado corto no admitido: $shortSide (admitidos: $SUPPORTED_SHORT_SIDES)" }
        require(gopSeconds > 0f) { "El intervalo entre cuadros clave debe ser positivo" }
    }

    /** Identificador estable para el nombre del archivo de caché; sin guiones bajos. */
    val id: String get() = "h264-${shortSide}p-gop${(gopSeconds * 1000).roundToInt()}ms"

    /** Tasa de bits para [size] a [frameRate] cuadros por segundo, acotada para que no se dispare. */
    fun bitrate(size: ProxySize, frameRate: Double): Int {
        val fps = if (frameRate.isFinite() && frameRate > 0.0) frameRate else FALLBACK_FRAME_RATE
        val bits = size.width.toDouble() * size.height * min(fps, MAX_FRAME_RATE) * BITS_PER_PIXEL
        return bits.toLong().coerceIn(MIN_BITRATE, MAX_BITRATE).toInt()
    }

    companion object {
        val SUPPORTED_SHORT_SIDES: List<Int> = listOf(480, 720, 1080)
        const val DEFAULT_GOP_SECONDS = 1f
        private const val BITS_PER_PIXEL = 0.10
        private const val FALLBACK_FRAME_RATE = 30.0
        private const val MAX_FRAME_RATE = 120.0
        private const val MIN_BITRATE = 1_500_000L
        private const val MAX_BITRATE = 16_000_000L
    }
}

internal object ProxyGeometry {

    /**
     * Tamaño del proxy para un video que se ve de [width] x [height] (orientación ya aplicada). El
     * lado corto pasa a [shortSide] y el largo conserva la proporción, redondeado a par porque el
     * codificador lo exige. Devuelve `null` si el video no es más grande que el perfil (no hay nada
     * que reducir) o si las medidas no son válidas.
     */
    fun target(width: Int, height: Int, shortSide: Int): ProxySize? {
        if (width <= 0 || height <= 0) return null
        val short = min(width, height)
        if (short <= shortSide) return null
        val long = max(width, height)
        val scaledLong = even(long.toDouble() * shortSide / short)
        return if (width >= height) ProxySize(scaledLong, shortSide) else ProxySize(shortSide, scaledLong)
    }

    /** Entero par más cercano a [value], como mínimo 2. */
    fun even(value: Double): Int = max(2, (value / 2.0).roundToInt() * 2)

    /** Los dos tamaños coinciden salvo [tolerancePx] de redondeo; un tamaño girado no coincide. */
    fun matches(actual: ProxySize, expected: ProxySize, tolerancePx: Int = 2): Boolean =
        kotlin.math.abs(actual.width - expected.width) <= tolerancePx && kotlin.math.abs(actual.height - expected.height) <= tolerancePx
}
