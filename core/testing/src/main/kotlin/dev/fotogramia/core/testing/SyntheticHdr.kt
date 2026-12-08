package dev.fotogramia.core.testing

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.File

/**
 * Video HDR sintético (HEVC Main10, BT.2020, HLG) codificado en el dispositivo a partir de cuadros
 * P010 de color sólido. Sirve para probar el export HDR sin medios reales (ADR-0020).
 */
object SyntheticHdr {

    const val WIDTH = 640
    const val HEIGHT = 360
    private const val FRAME_US = 33_333L
    private const val COLOR_FORMAT_P010 = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUVP010

    /** Codificador HEVC que acepta P010 y Main10, o `null` si el dispositivo no tiene ninguno. */
    fun encoderName(): String? = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .filter { info -> info.isEncoder && info.supportedTypes.any { it.equals(MIME, ignoreCase = true) } }
        .filter { info ->
            val capabilities = info.getCapabilitiesForType(MIME)
            COLOR_FORMAT_P010 in capabilities.colorFormats &&
                capabilities.profileLevels.any { it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 }
        }
        .sortedByDescending { it.isHardwareAccelerated }
        .firstOrNull()?.name

    /**
     * Clip de [durationUs] con luma [y] y croma [u], [v] en valores de 10 bits de rango limitado
     * (64 a 940 para la luma, 64 a 960 para la croma, 512 es gris).
     */
    fun hlgVideo(context: Context, name: String, durationUs: Long, y: Int = 600, u: Int = 400, v: Int = 700): File {
        val encoderName = checkNotNull(encoderName()) { "Sin codificador HEVC de 10 bits" }
        val output = File(context.cacheDir, "synthetic/$name.mp4").apply { parentFile?.mkdirs(); delete() }
        val format = MediaFormat.createVideoFormat(MIME, WIDTH, HEIGHT).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, COLOR_FORMAT_P010)
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10)
            setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setColorKeys()
        }
        val codec = MediaCodec.createByCodecName(encoderName)
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val frames = (durationUs / FRAME_US).toInt()
            val info = MediaCodec.BufferInfo()
            var queued = 0
            var track = -1
            var done = false
            while (!done) {
                if (queued <= frames) {
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        if (queued == frames) {
                            codec.queueInputBuffer(index, 0, 0, queued * FRAME_US, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        } else {
                            fill(codec, index, y, u, v)
                            codec.queueInputBuffer(index, 0, WIDTH * HEIGHT * 3, queued * FRAME_US, 0)
                        }
                        queued++
                    }
                }
                val out = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat.apply { setColorKeys() })
                        muxer.start()
                    }
                    out >= 0 -> {
                        val buffer = checkNotNull(codec.getOutputBuffer(out))
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                            muxer.writeSampleData(track, buffer, info)
                        }
                        codec.releaseOutputBuffer(out, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
                    }
                }
            }
        } finally {
            codec.release()
            runCatching { muxer.stop() }
            muxer.release()
        }
        Log.i("FotogramiaPoc", "HDR sintético con $encoderName: ${output.length()} bytes")
        return output
    }

    /** `C.COLOR_TRANSFER_*` de la primera pista de video de [file], o `null` si no lo declara. */
    fun colorTransfer(file: File): Int? = videoFormat(file).takeIf { it.containsKey(MediaFormat.KEY_COLOR_TRANSFER) }
        ?.getInteger(MediaFormat.KEY_COLOR_TRANSFER)

    fun videoFormat(file: File): MediaFormat {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            return (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
                .first { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
        } finally {
            extractor.release()
        }
    }

    private fun MediaFormat.setColorKeys() {
        setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT2020)
        setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_HLG)
        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
    }

    /** Escribe un cuadro P010: muestras de 16 bits con los 10 bits útiles arriba. */
    private fun fill(codec: MediaCodec, index: Int, y: Int, u: Int, v: Int) {
        val image = checkNotNull(codec.getInputImage(index)) { "El codificador no expone imágenes de entrada" }
        val planes = image.planes
        fun write(plane: Int, width: Int, height: Int, value: Int) {
            val p = planes[plane]
            val buffer = p.buffer
            val sample = value shl 6
            for (row in 0 until height) for (col in 0 until width) {
                val offset = row * p.rowStride + col * p.pixelStride
                if (offset + 1 < buffer.capacity()) {
                    buffer.put(offset, (sample and 0xFF).toByte())
                    buffer.put(offset + 1, (sample shr 8).toByte())
                }
            }
        }
        write(0, WIDTH, HEIGHT, y)
        write(1, WIDTH / 2, HEIGHT / 2, u)
        write(2, WIDTH / 2, HEIGHT / 2, v)
    }

    private const val MIME = MediaFormat.MIMETYPE_VIDEO_HEVC
}
