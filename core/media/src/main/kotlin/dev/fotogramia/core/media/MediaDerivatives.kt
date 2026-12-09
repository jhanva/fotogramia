package dev.fotogramia.core.media

import dev.fotogramia.engine.model.MediaRef
import java.io.File

/**
 * Archivos derivados de un medio que el editor guarda dentro del proyecto (ADR-0015): cuadros
 * congelados, proxies invertidos y copias de recursos como las LUT. Nunca modifica el original.
 */
interface MediaDerivatives {
    /** Guarda en [output] (PNG) el cuadro de [media] en [sourceUs]; devuelve ancho y alto. */
    suspend fun extractFrame(media: MediaRef, sourceUs: Long, output: File): Pair<Int, Int>

    /** Genera en [output] el proxy invertido de [media] completo; [onProgress] recibe de 0 a 100. */
    suspend fun buildReversed(media: MediaRef, output: File, onProgress: (Int) -> Unit)

    /** Copia en [output] el archivo de [uri] (por ejemplo, una LUT importada) y devuelve su texto. */
    suspend fun copyText(uri: String, output: File): String

    /** Escribe [text] en UTF-8 en el documento [uri] elegido por el usuario (por ejemplo, subtítulos). */
    suspend fun writeText(uri: String, text: String)
}
