package dev.fotogramia.feature.export

import dev.fotogramia.engine.export.ExportFormat
import dev.fotogramia.engine.export.ExportQuality
import dev.fotogramia.engine.export.ExportSettings
import dev.fotogramia.engine.export.VideoCodec
import dev.fotogramia.engine.model.Project
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Cálculos previos a exportar, sin dependencias de Android. */
object ExportPlanning {

    /** Margen fijo para el contenedor, el audio y el sistema de archivos. */
    private const val MARGIN_BYTES = 64L * 1024 * 1024

    /**
     * Estimación conservadora del tamaño del MP4 con [settings]: la tasa de video pedida al
     * codificador (la manual si la hay) con un 25 % de margen (los de hardware se pasan algo en
     * escenas complejas) más el audio AAC. Con tasa manual el tamaño real puede aun así diferir.
     */
    fun estimatedBytes(durationUs: Long, width: Int, height: Int, frameRate: Double, settings: ExportSettings): Long {
        val seconds = durationUs / 1_000_000.0
        if (settings.audioOnly) return (AUDIO_BITS_PER_SECOND * seconds / 8).toLong()
        val (outWidth, outHeight) = ExportFormat.outputSize(width, height, settings.shortSide)
        val video = ExportFormat.requestedBitrate(outWidth, outHeight, frameRate, settings) * 1.25
        return ((video + AUDIO_BITS_PER_SECOND) * seconds / 8).toLong()
    }

    /**
     * Copia de [project] con la frecuencia de [rate] en el lienzo, que es la que usa el export. El
     * original no cambia: la frecuencia del proyecto es la de edición y la de salida es una elección
     * de cada exportación. Con `null` o la misma frecuencia devuelve el mismo proyecto.
     */
    fun withFrameRate(project: Project, rate: FrameRate?): Project {
        if (rate == null || rate == FrameRate.of(project)) return project
        return project.copy(canvas = project.canvas.copy(frameRateNum = rate.num, frameRateDen = rate.den))
    }

    /** Tasa de video que pedirá el export al codificador, por ejemplo "12.4 Mbps". */
    fun bitrateLabel(bitsPerSecond: Int): String =
        if (bitsPerSecond >= 1_000_000) String.format(Locale.ROOT, "%.1f Mbps", bitsPerSecond / 1_000_000.0)
        else String.format(Locale.ROOT, "%d kbps", bitsPerSecond / 1000)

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

    fun displayName(now: LocalDateTime, audioOnly: Boolean = false): String =
        "fotogramia_" + now.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)) + if (audioOnly) ".m4a" else ".mp4"

    fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        if (mb < 1) return "menos de 1 MB"
        return if (mb >= 1024) String.format(Locale.ROOT, "%.1f GB", mb / 1024) else String.format(Locale.ROOT, "%.0f MB", mb)
    }

    const val RELATIVE_DIRECTORY = "Movies/fotogramia"
    const val RELATIVE_AUDIO_DIRECTORY = "Music/fotogramia"

    /**
     * Ajustes de export pensados para publicar (Fase 5). No fijan el lienzo: si su proporción no
     * coincide, [presetMismatch] lo avisa para cambiarlo en el editor.
     */
    val PRESETS = listOf(
        ExportPreset("Vertical para redes", "9:16, 1080p, H.264, calidad alta", 9, 16, 1080, VideoCodec.H264, ExportQuality.HIGH),
        ExportPreset("Horizontal 1080p", "16:9, H.264, calidad alta", 16, 9, 1080, VideoCodec.H264, ExportQuality.HIGH),
        ExportPreset("Publicación 4:5", "4:5, 1080p, H.264, calidad alta", 4, 5, 1080, VideoCodec.H264, ExportQuality.HIGH),
        ExportPreset("Cuadrado", "1:1, 1080p, H.264, calidad alta", 1, 1, 1080, VideoCodec.H264, ExportQuality.HIGH),
        ExportPreset("Archivo 4K", "Cualquier formato, 4K, HEVC, calidad alta", 0, 0, 2160, VideoCodec.HEVC, ExportQuality.HIGH),
        ExportPreset("Ligero para enviar", "Cualquier formato, 720p, H.264, normal", 0, 0, 720, VideoCodec.H264, ExportQuality.STANDARD),
    )

    /** Aviso si el lienzo de [width] x [height] no tiene la proporción de [preset]; `null` si encaja. */
    fun presetMismatch(preset: ExportPreset, width: Int, height: Int): String? {
        if (preset.aspectWidth == 0) return null
        if (width.toLong() * preset.aspectHeight == height.toLong() * preset.aspectWidth) return null
        return "El lienzo es ${aspectLabel(width, height)} y este formato es ${preset.aspectWidth}:${preset.aspectHeight}: cámbialo en Lienzo para que no queden bandas"
    }

    /** Lado corto de la opción segura tras un fallo: 1080p en H.264 SDR, o la mayor por debajo. */
    const val SAFE_SHORT_SIDE = 1080

    /**
     * Ajuste más compatible al que pasar tras un fallo: H.264 sin HDR a 1080p o la mayor resolución
     * por debajo de [h264Sides]. `null` si ya se exportaba así (o más ligero), si era solo audio o si
     * no hay resoluciones H.264; [canvasShortSide] es el lado corto cuando la resolución es la del
     * lienzo.
     */
    fun safeFallback(settings: ExportSettings, canvasShortSide: Int, h264Sides: List<Int>): Int? {
        if (settings.audioOnly) return null
        val side = h264Sides.lastOrNull { it <= SAFE_SHORT_SIDE } ?: return null
        val current = settings.shortSide ?: canvasShortSide
        val heavier = settings.videoCodec != VideoCodec.H264 || settings.keepHdr || current > side
        return side.takeIf { heavier }
    }

    /**
     * Una línea con lo que saldrá, en el orden en que se lee una ficha técnica: resolución, códec,
     * cuadros por segundo y calidad (o la tasa pedida si es manual), más HDR si se conserva.
     */
    fun settingsLine(settings: ExportSettings, canvasShortSide: Int, frameRate: Double): String {
        if (settings.audioOnly) return "M4A · AAC estéreo"
        val side = settings.shortSide ?: canvasShortSide
        val codec = if (settings.videoCodec == VideoCodec.H264) "H.264" else "HEVC"
        val fps = String.format(Locale.ROOT, if (frameRate % 1.0 == 0.0) "%.0f" else "%.2f", frameRate)
        val hdr = if (settings.keepHdr) " · HDR" else ""
        val quality = settings.customBitrateMbps
            ?.let { "Tasa manual ${bitrateLabel(ExportFormat.mbpsToBps(it))}" }
            ?: "Calidad ${settings.quality.label.lowercase(Locale.ROOT)}"
        return "${resolutionLabel(side)} · $codec · $fps fps · $quality$hdr"
    }

    /** Proporción reducida, por ejemplo 1080x1920 da "9:16". */
    fun aspectLabel(width: Int, height: Int): String {
        tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
        val d = gcd(width, height).coerceAtLeast(1)
        return "${width / d}:${height / d}"
    }
}

/** Ajustes de export con nombre; [aspectWidth] y [aspectHeight] en cero valen para cualquier lienzo. */
data class ExportPreset(
    val label: String,
    val description: String,
    val aspectWidth: Int,
    val aspectHeight: Int,
    val shortSide: Int,
    val codec: VideoCodec,
    val quality: ExportQuality,
)
