package dev.fotogramia.core.media

import dev.fotogramia.engine.model.MediaRef
import java.io.File

/**
 * Archivos derivados de un medio que el editor guarda dentro del proyecto (ADR-0015): cuadros
 * congelados y proxies invertidos. Nunca modifica el medio original.
 */
interface MediaDerivatives {
    /** Guarda en [output] (PNG) el cuadro de [media] en [sourceUs]; devuelve ancho y alto. */
    suspend fun extractFrame(media: MediaRef, sourceUs: Long, output: File): Pair<Int, Int>

    /** Genera en [output] el proxy invertido de [media] completo; [onProgress] recibe de 0 a 100. */
    suspend fun buildReversed(media: MediaRef, output: File, onProgress: (Int) -> Unit)
}
