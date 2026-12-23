package dev.fotogramia.engine.playback.proxy

import java.io.Closeable
import java.io.File

/**
 * Lo que el motor necesita saber de un archivo de video para planificar y comprobar un proxy.
 * [width] y [height] son los del cuadro tal como se ve, con la rotación del contenedor ya aplicada.
 */
internal interface SourceSession : Closeable, SyncPoints {
    val mime: String
    val width: Int
    val height: Int
    val hdr: Boolean
    val hasVideo: Boolean
    val hasAudio: Boolean

    /** Duración medida en el contenedor (la mayor de sus pistas); 0 si no se conoce. */
    val durationUs: Long
}

/** Abre archivos para inspeccionarlos. En Android es [ExtractorSourceReader]. */
internal interface SourceReader {
    /** `null` si el archivo no existe, no se puede leer o no es un medio. Debe cerrarse. */
    fun open(uri: String): SourceSession?
}

/**
 * Trabajo de codificación. [width] y [height] son el tamaño de salida tal como se verá (orientación
 * ya aplicada); [toEndOfSource] indica que el rango llega al final del medio y no hay que fijar un
 * final.
 */
internal data class TranscodeJob(
    val sourceUri: String,
    val range: ProxyRange,
    val toEndOfSource: Boolean,
    val width: Int,
    val height: Int,
    val bitrate: Int,
    val gopSeconds: Float,
    val output: File,
)

internal interface ProxyTranscoder {
    /**
     * Escribe [TranscodeJob.output] con el rango codificado en H.264, con audio. Se suspende hasta
     * que termina; al cancelarse detiene la codificación y deja de escribir. [onProgress] recibe una
     * fracción de 0 a 1 y puede llamarse desde cualquier hilo. Lanza una excepción si falla.
     */
    suspend fun transcode(job: TranscodeJob, onProgress: (Float) -> Unit)
}
