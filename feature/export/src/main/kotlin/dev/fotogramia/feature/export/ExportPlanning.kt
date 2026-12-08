package dev.fotogramia.feature.export

import dev.fotogramia.engine.export.ExportFormat
import dev.fotogramia.engine.export.ExportSettings
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Cálculos previos a exportar, sin dependencias de Android. */
object ExportPlanning {

    /** Margen fijo para el contenedor, el audio y el sistema de archivos. */
    private const val MARGIN_BYTES = 64L * 1024 * 1024

    /**
     * Estimación conservadora del tamaño del MP4 con [settings]: la tasa de video pedida al
     * codificador con un 25 % de margen (los de hardware se pasan algo en escenas complejas) más el
     * audio AAC.
     */
    fun estimatedBytes(durationUs: Long, width: Int, height: Int, frameRate: Double, settings: ExportSettings): Long {
        val (outWidth, outHeight) = ExportFormat.outputSize(width, height, settings.shortSide)
        val video = ExportFormat.videoBitrate(outWidth, outHeight, frameRate, settings.videoCodec, settings.quality) * 1.25
        val seconds = durationUs / 1_000_000.0
        return ((video + AUDIO_BITS_PER_SECOND) * seconds / 8).toLong()
    }

    /** Lados cortos que se ofrecen, de menor a mayor. */
    val SHORT_SIDES = listOf(720, 1080, 1440, 2160)

    fun resolutionLabel(shortSide: Int): String = if (shortSide == 2160) "4K" else "${shortSide}p"

    /**
     * Lados cortos cuyo tamaño de salida admite [canEncode] para un lienzo de [width] x
     * [height]. Si el lado corto del lienzo no está en [SHORT_SIDES] (un formato propio) se añade.
     */
    fun resolutions(width: Int, height: Int, canEncode: (Int, Int) -> Boolean): List<Int> =
        (SHORT_SIDES + minOf(width, height)).distinct().sorted().filter { side ->
            val (w, h) = ExportFormat.outputSize(width, height, side)
            canEncode(w, h)
        }

    /** Resolución inicial: la del lienzo si se puede, si no la mayor disponible por debajo. */
    fun defaultShortSide(width: Int, height: Int, available: List<Int>): Int? {
        val canvas = minOf(width, height)
        return available.lastOrNull { it <= canvas } ?: available.firstOrNull()
    }

    private const val AUDIO_BITS_PER_SECOND = 192_000.0

    /**
     * Espacio necesario: el archivo temporal y la copia en la galería coexisten un momento, así
     * que se pide el doble de la estimación más el margen.
     */
    fun requiredBytes(estimatedBytes: Long): Long = estimatedBytes * 2 + MARGIN_BYTES

    fun displayName(now: LocalDateTime): String =
        "fotogramia_" + now.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)) + ".mp4"

    fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        if (mb < 1) return "menos de 1 MB"
        return if (mb >= 1024) String.format(Locale.ROOT, "%.1f GB", mb / 1024) else String.format(Locale.ROOT, "%.0f MB", mb)
    }

    const val RELATIVE_DIRECTORY = "Movies/fotogramia"
}
