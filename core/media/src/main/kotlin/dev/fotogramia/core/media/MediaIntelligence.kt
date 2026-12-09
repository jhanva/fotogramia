package dev.fotogramia.core.media

import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.SpokenWord
import java.io.File

/**
 * Análisis de medios con los modelos locales (ADR-0021, ADR-0022). Todo corre en el dispositivo;
 * el editor solo ve los resultados. [onProgress] recibe de 0 a 1.
 */
interface MediaIntelligence {

    /**
     * Palabras habladas en [media] entre [sourceStartUs] y [sourceEndUs], con tiempos de fuente.
     * [language] es un código ISO 639-1 o "auto".
     */
    suspend fun transcribe(
        media: MediaRef,
        sourceStartUs: Long,
        sourceEndUs: Long,
        language: String,
        onProgress: (Float) -> Unit,
    ): List<SpokenWord>

    /**
     * Centro horizontal (0 a 1) de la cara más grande en cada tiempo de fuente de [sourceTimesUs],
     * o `null` donde no hay cara.
     */
    suspend fun faceCenters(media: MediaRef, sourceTimesUs: List<Long>, onProgress: (Float) -> Unit): List<Float?>

    /**
     * Guarda en [output] (PNG) la imagen [media] ampliada con superresolución; devuelve ancho y
     * alto del resultado.
     */
    suspend fun upscale(media: MediaRef, output: File, onProgress: (Float) -> Unit): Pair<Int, Int>

    companion object {
        /** Lado mayor máximo de una imagen para ampliarla: por encima tarda demasiado y no aporta. */
        const val MAX_UPSCALE_INPUT = 1280

        /** Lado mayor máximo del resultado de la superresolución. */
        const val MAX_UPSCALE_OUTPUT = 4096
    }
}
