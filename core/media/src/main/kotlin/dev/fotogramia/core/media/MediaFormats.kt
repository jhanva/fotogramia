package dev.fotogramia.core.media

import dev.fotogramia.engine.model.MediaKind
import java.security.MessageDigest

/** Reglas puras de clasificación y huella, separadas de Android para poder probarlas en JVM. */
object MediaFormats {

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")
    private val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mov", "3gp", "webm", "mkv")
    private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "amr")

    /** Clase de medio a partir del tipo MIME o, si falta, de la extensión del nombre. */
    fun kindOf(mimeType: String?, displayName: String?): MediaKind? {
        val mime = mimeType?.lowercase()
        when {
            mime == null || mime == "application/octet-stream" -> Unit
            mime.startsWith("image/") -> return MediaKind.IMAGE
            mime.startsWith("video/") -> return MediaKind.VIDEO
            mime.startsWith("audio/") -> return MediaKind.AUDIO
        }
        val extension = displayName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return when (extension) {
            in IMAGE_EXTENSIONS -> MediaKind.IMAGE
            in VIDEO_EXTENSIONS -> MediaKind.VIDEO
            in AUDIO_EXTENSIONS -> MediaKind.AUDIO
            else -> null
        }
    }

    /** Dimensiones visibles tras aplicar la rotación indicada en los metadatos. */
    fun displaySize(width: Int, height: Int, rotationDegrees: Int): Pair<Int, Int> {
        val normalized = ((rotationDegrees % 360) + 360) % 360
        return if (normalized == 90 || normalized == 270) height to width else width to height
    }

    /**
     * Huella para relocalizar un medio si su URI deja de ser válida: tamaño en bytes y SHA-256 de
     * los primeros [HEAD_BYTES]. No identifica el archivo de forma criptográficamente única, pero
     * basta para distinguir medios del mismo dispositivo sin leerlos enteros.
     */
    fun fingerprint(sizeBytes: Long, head: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(head)
        val hex = digest.joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
        return "v1:$sizeBytes:$hex"
    }

    const val HEAD_BYTES = 1 shl 20

    /**
     * Píxeles máximos de una imagen importada: 200 MP cubre las cámaras de móvil de mayor
     * resolución; más que eso suele ser una imagen hecha para agotar la memoria al decodificarla.
     */
    const val MAX_IMAGE_PIXELS = 210_000_000L
}

/** Grados de rotación del tag de orientación EXIF (1, 3, 6, 8; los espejados se tratan igual). */
internal fun exifRotationDegrees(orientation: Int): Int = when (orientation) {
    3, 4 -> 180
    5, 6 -> 90
    7, 8 -> 270
    else -> 0
}

internal fun android.media.ExifInterface.rotationDegreesCompat(): Int =
    exifRotationDegrees(getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL))
