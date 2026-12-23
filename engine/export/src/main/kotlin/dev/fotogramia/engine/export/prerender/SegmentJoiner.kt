package dev.fotogramia.engine.export.prerender

import java.io.File

/** Tramo de video que entra en la unión: su archivo y lo que ocupa en la línea de tiempo del derivado. */
data class JoinPart(val file: File, val durationUs: Long)

/** Los segmentos no se pueden unir sin recodificar o la unión falló. Se reproduce por segmentos. */
class SegmentJoinException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Une segmentos ya codificados en un solo archivo, sin recodificar el video. Bloqueante. */
fun interface SegmentJoiner {
    /**
     * Escribe en [output] el video de [parts], cada uno a partir de la suma de las duraciones
     * anteriores (así no se acumula deriva), y el sonido de [audio], que es continuo y cubre todos
     * los tramos (`null` si no hay sonido). El sonido de cada tramo se descarta. [checkpoint] se llama
     * entre muestras y lanza si el trabajo se canceló.
     *
     * @return la duración del archivo escrito, en microsegundos.
     * @throws SegmentJoinException si los formatos no son compatibles o no se pudo escribir.
     */
    fun join(parts: List<JoinPart>, audio: File?, output: File, checkpoint: () -> Unit): Long
}
