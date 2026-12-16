package dev.fotogramia.feature.editor

import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.dbToGain
import dev.fotogramia.engine.model.gainToDb
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Curva de volumen de la línea de tiempo (ADR-0026): escala en dB entre la pantalla y la ganancia
 * del clip, y edición de sus keyframes de volumen y fundidos. Sin Compose, para probarla en JVM.
 * Los tiempos son de clip, como `Clip.volume`.
 */
internal object VolumeCurve {
    /** Abajo de la banda: por debajo de este nivel se considera silencio. */
    const val MIN_DB = -40f

    /** Arriba de la banda: el volumen máximo del modelo (200 %, unos +6 dB). */
    val MAX_DB: Float = gainToDb(Clip.MAX_VOLUME)

    /** Distancia en dB a la que un punto se pega a 0 dB. */
    const val SNAP_DB = 0.75f

    /** Separación mínima entre dos puntos: dos veces la tolerancia con que se reconocen. */
    const val MIN_GAP_US = 2 * AnimatedValue.KEYFRAME_TOLERANCE_US + 1

    /** Altura en pantalla de [gain] en una banda de [top] a [bottom]. */
    fun yOf(gain: Float, top: Float, bottom: Float): Float {
        val db = gainToDb(gain).coerceIn(MIN_DB, MAX_DB)
        return top + (MAX_DB - db) / (MAX_DB - MIN_DB) * (bottom - top)
    }

    /**
     * Ganancia para la altura [y]. En el borde inferior es silencio (0); cerca de 0 dB se pega a 1
     * si [snap] está activo.
     */
    fun gainAt(y: Float, top: Float, bottom: Float, snap: Boolean = true): Float {
        val fraction = ((y - top) / (bottom - top)).coerceIn(0f, 1f)
        val db = MAX_DB - fraction * (MAX_DB - MIN_DB)
        if (db <= MIN_DB + 0.01f) return 0f
        if (snap && abs(db) <= SNAP_DB) return 1f
        return dbToGain(db).coerceIn(0f, Clip.MAX_VOLUME)
    }

    /** Si la ganancia quedó pegada a 0 dB. */
    fun isUnity(gain: Float): Boolean = gain == 1f

    /** Texto de la lectura: "-12.0 dB · 25 %", "+3.5 dB · 150 %" o "Silencio". */
    fun label(gain: Float): String {
        if (gain <= 0f) return "Silencio"
        val db = gainToDb(gain)
        val sign = if (db > 0.05f) "+" else ""
        return "$sign${"%.1f".format(java.util.Locale.ROOT, db)} dB · ${(gain * 100).roundToLong()} %"
    }

    /** Añade un punto en [timeUs] con el valor que la curva ya tiene ahí: el sonido no cambia. */
    fun addPoint(volume: AnimatedValue, timeUs: Long): AnimatedValue = volume.withKeyframeAt(timeUs)

    /** Quita el punto de [timeUs]; si era el único, el volumen queda constante en su valor. */
    fun removePoint(volume: AnimatedValue, timeUs: Long): AnimatedValue = volume.withoutKeyframeAt(timeUs)

    /**
     * Mueve el punto de [fromUs] a [toUs] con ganancia [gain]. El tiempo no pasa a los puntos
     * vecinos ni sale de 0..[durationUs]; conserva la curva del tramo que empieza en el punto.
     * Devuelve el volumen nuevo y el tiempo en que quedó el punto.
     */
    fun movePoint(volume: AnimatedValue, fromUs: Long, toUs: Long, gain: Float, durationUs: Long): Pair<AnimatedValue, Long> {
        val target = volume.keyframeAt(fromUs) ?: return volume to fromUs
        val index = volume.keyframes.indexOf(target)
        val previous = volume.keyframes.getOrNull(index - 1)
        val next = volume.keyframes.getOrNull(index + 1)
        val low = previous?.let { it.timeUs + MIN_GAP_US } ?: 0L
        val high = next?.let { it.timeUs - MIN_GAP_US } ?: durationUs
        val time = if (low > high) target.timeUs else toUs.coerceIn(low, high)
        val moved = target.copy(timeUs = time, value = gain.coerceIn(0f, Clip.MAX_VOLUME))
        val keyframes = volume.keyframes.toMutableList().also { it[index] = moved }
        return volume.copy(keyframes = keyframes) to time
    }

    /** Punto más cercano a ([x], [y]) dentro de [radius], o `null`. Devuelve su tiempo. */
    fun hitPoint(volume: AnimatedValue, x: Float, y: Float, radius: Float, xOf: (Long) -> Float, yOf: (Float) -> Float): Long? =
        volume.keyframes
            .map { it.timeUs to Math.hypot((xOf(it.timeUs) - x).toDouble(), (yOf(it.value) - y).toDouble()) }
            .filter { it.second <= radius }
            .minByOrNull { it.second }
            ?.first

    /** Fundido de entrada en [fadeInUs], redondeado a 10 ms, sin pisar el de salida. */
    fun fadeIn(clip: Clip, fadeInUs: Long): Long = round10ms(fadeInUs).coerceIn(0L, (clip.timelineDurationUs - clip.fadeOutUs).coerceAtLeast(0L))

    /** Fundido de salida en [fadeOutUs], redondeado a 10 ms, sin pisar el de entrada. */
    fun fadeOut(clip: Clip, fadeOutUs: Long): Long = round10ms(fadeOutUs).coerceIn(0L, (clip.timelineDurationUs - clip.fadeInUs).coerceAtLeast(0L))

    private fun round10ms(us: Long): Long = (us / 10_000.0).roundToLong() * 10_000
}
