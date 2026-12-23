package dev.fotogramia.engine.playback

/**
 * Límites de la reproducción: la duración real del proyecto ([durationUs], el fin del último clip
 * de cualquier pista) y la duración de un cuadro ([frameUs]). El reproductor de Media3 puede
 * seguir avanzando más allá de ese fin (por ejemplo, con la duración completa de un medio largo
 * recortado), así que el motor decide aquí cuándo detenerse en vez de fiarse de su fin de medio.
 */
internal data class PlaybackBounds(val durationUs: Long, val frameUs: Long) {

    /** Hay un proyecto reproducible; sin duración no se limita nada. */
    val isKnown: Boolean get() = durationUs > 0

    /**
     * Posición del último cuadro: donde queda el cabezal al terminar, con ese cuadro a la vista.
     * Es un número entero de milisegundos porque el reproductor salta y publica su posición en
     * milisegundos: un valor con microsegundos sobrantes quedaría por encima de lo que el reproductor
     * puede informar tras saltar ahí, y [isAtEnd] no lo reconocería.
     */
    val lastFrameUs: Long get() = ((durationUs - frameUs.coerceAtLeast(1)).coerceAtLeast(0) / US_PER_MS) * US_PER_MS

    /** La reproducción alcanzó o pasó el fin del proyecto. */
    fun hasEnded(positionUs: Long): Boolean = isKnown && positionUs >= durationUs

    /** El cabezal está en el último cuadro o después: reproducir debe empezar de cero. */
    fun isAtEnd(positionUs: Long): Boolean = isKnown && positionUs >= lastFrameUs

    /** Posición publicada: nunca negativa ni más allá del fin del proyecto. */
    fun clamp(positionUs: Long): Long = if (isKnown) positionUs.coerceIn(0, durationUs) else positionUs.coerceAtLeast(0)

    private companion object {
        const val US_PER_MS = 1000L
    }
}

/**
 * Detecta una reproducción congelada: el reproductor informa que reproduce, pero su posición no avanza
 * durante [limitMs]. Es la señal del defecto de cierre de flujo de la cadencia (la posición quedaba
 * fija en el límite entre dos cortes), y de cualquier variante de cadencia nueva que lo repita. No
 * mide cuadros: solo la posición que publica el reproductor, cada vez que el motor la lee.
 */
internal class StallWatch(private val limitMs: Long) {

    private var lastPositionMs = NONE
    private var sinceMs = 0L

    /** Olvida lo visto: al empezar a reproducir, saltar o cambiar de reproductor. */
    fun reset() {
        lastPositionMs = NONE
    }

    /**
     * Registra la posición [positionMs] leída en el instante [nowMs] (un reloj monótono) y dice si ya
     * lleva congelada al menos [limitMs]. Debe llamarse solo mientras el reproductor reproduce.
     */
    fun isStalled(positionMs: Long, nowMs: Long): Boolean {
        if (lastPositionMs == NONE || positionMs != lastPositionMs) {
            lastPositionMs = positionMs
            sinceMs = nowMs
            return false
        }
        return nowMs - sinceMs >= limitMs
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
    }
}
