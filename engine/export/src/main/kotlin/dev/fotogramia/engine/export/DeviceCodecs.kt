package dev.fotogramia.engine.export

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build

/** Capacidad de un códec de video del dispositivo para una resolución y frecuencia. */
data class VideoCodecSupport(
    val mimeType: String,
    val codecName: String,
    val hardwareAccelerated: Boolean,
    val supports1080p60: Boolean,
    val supports4k30: Boolean,
    val supports4k60: Boolean,
    val hdrEditing: Boolean,
)

data class DeviceCodecReport(
    val encoders: List<VideoCodecSupport>,
    val decoders: List<VideoCodecSupport>,
) {
    fun bestEncoder(mimeType: String): VideoCodecSupport? =
        encoders.filter { it.mimeType == mimeType }.maxWithOrNull(
            compareBy<VideoCodecSupport>({ it.hardwareAccelerated }, { it.supports4k60 }, { it.supports4k30 }),
        )
}

/**
 * Detección de códecs con [MediaCodecList] (PoC 5 y 6). Se consulta en tiempo de ejecución porque
 * la disponibilidad depende del fabricante y no se puede suponer.
 */
object DeviceCodecs {

    val VIDEO_MIME_TYPES = listOf("video/avc", "video/hevc", "video/x-vnd.on2.vp9", "video/av01")

    fun report(): DeviceCodecReport {
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        val encoders = mutableListOf<VideoCodecSupport>()
        val decoders = mutableListOf<VideoCodecSupport>()
        for (info in infos) {
            for (type in info.supportedTypes) {
                val mime = type.lowercase()
                if (mime !in VIDEO_MIME_TYPES) continue
                val support = describe(info, mime)
                if (info.isEncoder) encoders += support else decoders += support
            }
        }
        return DeviceCodecReport(encoders, decoders)
    }

    /**
     * Algún codificador de [mimeType] admite [width] x [height] a [frameRate] (en cualquier
     * orientación); con [hdr], solo los que tienen `FEATURE_HdrEditing` (ADR-0020).
     */
    fun canEncode(mimeType: String, width: Int, height: Int, frameRate: Double, hdr: Boolean = false): Boolean =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            if (!info.isEncoder || info.supportedTypes.none { it.equals(mimeType, ignoreCase = true) }) return@any false
            val capabilities = info.getCapabilitiesForType(mimeType)
            if (hdr && !hdrEditing(capabilities)) return@any false
            val video = capabilities.videoCapabilities ?: return@any false
            video.areSizeAndRateSupported(width, height, frameRate) || video.areSizeAndRateSupported(height, width, frameRate)
        }

    /**
     * Mayor tasa de bits, en bits por segundo, que admite algún codificador de [mimeType] para
     * [width] x [height] a [frameRate] (`VideoCapabilities.getBitrateRange`), o `null` si ninguno
     * admite ese tamaño. Es un límite del codificador: no dice que alcance esa tasa.
     */
    fun maxBitrate(mimeType: String, width: Int, height: Int, frameRate: Double, hdr: Boolean = false): Int? =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.mapNotNull { info ->
            if (!info.isEncoder || info.supportedTypes.none { it.equals(mimeType, ignoreCase = true) }) return@mapNotNull null
            val capabilities = info.getCapabilitiesForType(mimeType)
            if (hdr && !hdrEditing(capabilities)) return@mapNotNull null
            val video = capabilities.videoCapabilities ?: return@mapNotNull null
            val supported = video.areSizeAndRateSupported(width, height, frameRate) || video.areSizeAndRateSupported(height, width, frameRate)
            if (supported) video.bitrateRange.upper else null
        }.maxOrNull()

    private fun hdrEditing(capabilities: MediaCodecInfo.CodecCapabilities): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && capabilities.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_HdrEditing)

    private fun describe(info: MediaCodecInfo, mime: String): VideoCodecSupport {
        val capabilities = info.getCapabilitiesForType(mime)
        val video = capabilities.videoCapabilities
        fun supports(width: Int, height: Int, fps: Double): Boolean =
            video != null && (
                video.areSizeAndRateSupported(width, height, fps) ||
                    video.areSizeAndRateSupported(height, width, fps)
                )
        val hdrEditing = info.isEncoder && hdrEditing(capabilities)
        return VideoCodecSupport(
            mimeType = mime,
            codecName = info.name,
            hardwareAccelerated = info.isHardwareAccelerated,
            supports1080p60 = supports(1920, 1080, 60.0),
            supports4k30 = supports(3840, 2160, 30.0),
            supports4k60 = supports(3840, 2160, 60.0),
            hdrEditing = hdrEditing,
        )
    }
}
