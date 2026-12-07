package dev.fotogramia.feature.export

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Cálculos previos a exportar, sin dependencias de Android. */
object ExportPlanning {

    /** Margen fijo para el contenedor, el audio y el sistema de archivos. */
    private const val MARGIN_BYTES = 64L * 1024 * 1024

    /**
     * Estimación conservadora del tamaño del MP4: 0,25 bits por píxel y cuadro (por encima de lo
     * que suelen elegir los codificadores H.264 de hardware para 1080p) más el audio AAC.
     */
    fun estimatedBytes(durationUs: Long, width: Int, height: Int, frameRate: Double): Long {
        val seconds = durationUs / 1_000_000.0
        val videoBitsPerSecond = width.toDouble() * height * frameRate * 0.25
        val audioBitsPerSecond = 192_000.0
        return ((videoBitsPerSecond + audioBitsPerSecond) * seconds / 8).toLong()
    }

    /**
     * Espacio necesario: el archivo temporal y la copia en la galería coexisten un momento, así
     * que se pide el doble de la estimación más el margen.
     */
    fun requiredBytes(estimatedBytes: Long): Long = estimatedBytes * 2 + MARGIN_BYTES

    fun displayName(now: LocalDateTime): String =
        "fotogramia_" + now.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)) + ".mp4"

    fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024) String.format(Locale.ROOT, "%.1f GB", mb / 1024) else String.format(Locale.ROOT, "%.0f MB", mb)
    }

    const val RELATIVE_DIRECTORY = "Movies/fotogramia"
}
