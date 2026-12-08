package dev.fotogramia.engine.export

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Proxy invertido de un video completo para clips en reversa (ADR-0015).
 *
 * 1. Transformer recodifica el video con todos los cuadros como clave, sin audio.
 * 2. Las muestras de ese archivo se copian en orden inverso con marcas nuevas: cada cuadro se
 *    decodifica solo, así que no hace falta volver a codificar.
 * 3. El audio original se decodifica a PCM, se lee al revés y se codifica en AAC.
 *
 * El resultado dura lo mismo que el original: el contenido del instante t aparece en D - t.
 */
@UnstableApi
class ReverseProxyBuilder(private val context: Context) {

    /** [onProgress] recibe de 0 a 100. Los temporales van junto a [output] y se borran al terminar. */
    suspend fun build(source: Uri, output: File, onProgress: (Int) -> Unit = {}) {
        output.parentFile?.mkdirs()
        val intra = File(output.parentFile, output.nameWithoutExtension + ".intra.mp4")
        val pcm = File(output.parentFile, output.nameWithoutExtension + ".pcm")
        val partial = File(output.parentFile, output.nameWithoutExtension + ".partial.mp4")
        try {
            transcodeAllIntra(source, intra) { onProgress(it * 6 / 10) }
            val audio = decodeAudio(source, pcm)
            onProgress(70)
            mux(intra, audio, pcm, partial) { onProgress(70 + it * 3 / 10) }
            if (output.exists()) output.delete()
            check(partial.renameTo(output)) { "No se pudo guardar el proxy invertido" }
            onProgress(100)
        } finally {
            intra.delete()
            pcm.delete()
            partial.delete()
        }
    }

    private suspend fun transcodeAllIntra(source: Uri, output: File, onProgress: (Int) -> Unit) = withContext(Dispatchers.Main) {
        val format = trackFormat(source, "video/") ?: throw ExportFailedException("El medio no tiene video", null)
        val width = format.getInteger(MediaFormat.KEY_WIDTH)
        val height = format.getInteger(MediaFormat.KEY_HEIGHT)
        val frameRate = if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) format.getInteger(MediaFormat.KEY_FRAME_RATE) else 30
        val settings = VideoEncoderSettings.Builder()
            .setiFrameIntervalSeconds(0f)
            .setBitrate((width.toLong() * height * frameRate * BITS_PER_PIXEL).toInt().coerceIn(MIN_BITRATE, MAX_BITRATE))
            .build()
        val encoders = DefaultEncoderFactory.Builder(context).setRequestedVideoEncoderSettings(settings).build()
        val item = EditedMediaItem.Builder(MediaItem.fromUri(source)).setRemoveAudio(true).build()
        if (output.exists()) output.delete()
        coroutineScope {
            var transformer: Transformer? = null
            val progressJob = launch {
                val holder = ProgressHolder()
                while (true) {
                    delay(PROGRESS_INTERVAL_MS)
                    if (transformer?.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                }
            }
            try {
                suspendCancellableCoroutine<ExportResult> { continuation ->
                    val instance = Transformer.Builder(context)
                        .setEncoderFactory(encoders)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                continuation.resume(exportResult)
                            }

                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                continuation.resumeWithException(
                                    ExportFailedException("No se pudo preparar la reversa: ${exportException.errorCodeName}", exportException),
                                )
                            }
                        })
                        .build()
                    transformer = instance
                    continuation.invokeOnCancellation { Handler(Looper.getMainLooper()).post { instance.cancel() } }
                    instance.start(item, output.absolutePath)
                }
            } finally {
                progressJob.cancel()
            }
        }
    }

    /** PCM de 16 bits intercalado del audio del medio, o `null` si no tiene. */
    private class Pcm(val sampleRate: Int, val channels: Int)

    private suspend fun decodeAudio(source: Uri, output: File): Pcm? = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, source, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return@withContext null
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            decoder.configure(format, null, null, 0)
            decoder.start()
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val info = MediaCodec.BufferInfo()
            output.outputStream().buffered().use { out ->
                var inputDone = false
                var outputDone = false
                val chunk = ByteArray(64 * 1024)
                while (!outputDone) {
                    ensureActive()
                    if (!inputDone) {
                        val index = decoder.dequeueInputBuffer(TIMEOUT_US)
                        if (index >= 0) {
                            val size = extractor.readSampleData(decoder.getInputBuffer(index)!!, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIndex = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                    when {
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            sampleRate = decoder.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = decoder.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        outIndex >= 0 -> {
                            val buffer = decoder.getOutputBuffer(outIndex)!!
                            buffer.position(info.offset)
                            var remaining = info.size
                            while (remaining > 0) {
                                val n = minOf(remaining, chunk.size)
                                buffer.get(chunk, 0, n)
                                out.write(chunk, 0, n)
                                remaining -= n
                            }
                            decoder.releaseOutputBuffer(outIndex, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
            }
            decoder.stop()
            decoder.release()
            Pcm(sampleRate, channels)
        } finally {
            extractor.release()
        }
    }

    /**
     * Escribe el video invertido y, si hay, el audio invertido, intercalados por marca de tiempo.
     */
    private suspend fun mux(intra: File, audio: Pcm?, pcm: File, output: File, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val video = MediaExtractor()
        video.setDataSource(intra.absolutePath)
        val videoTrack = (0 until video.trackCount).first {
            video.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
        }
        val videoFormat = video.getTrackFormat(videoTrack)
        video.selectTrack(videoTrack)
        val times = mutableListOf<Long>()
        while (video.sampleTime >= 0) {
            if (video.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC == 0) {
                throw ExportFailedException("El codificador no generó todos los cuadros como clave", null)
            }
            times += video.sampleTime
            video.advance()
        }
        val sorted = times.sorted()
        val last = sorted.last()

        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) muxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION))
        val outVideo = muxer.addTrack(videoFormat)
        val encoder = audio?.let { AudioReverser(pcm, it.sampleRate, it.channels) }
        val outAudio = encoder?.let { muxer.addTrack(it.outputFormat) }
        muxer.start()
        try {
            val buffer = ByteBuffer.allocateDirect(videoFormat.maxInputSizeOr(4 * 1024 * 1024))
            val info = MediaCodec.BufferInfo()
            for ((written, time) in sorted.asReversed().withIndex()) {
                ensureActive()
                val presentation = last - time
                // Antes de cada cuadro de video, el audio que le precede.
                if (encoder != null && outAudio != null) encoder.drainUntil(presentation) { data, meta -> muxer.writeSampleData(outAudio, data, meta) }
                video.seekTo(time, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                buffer.clear()
                val size = video.readSampleData(buffer, 0)
                if (size < 0) continue
                info.set(0, size, presentation, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                muxer.writeSampleData(outVideo, buffer, info)
                if (written % 10 == 0) onProgress(written * 100 / sorted.size)
            }
            if (encoder != null && outAudio != null) encoder.drainUntil(Long.MAX_VALUE) { data, meta -> muxer.writeSampleData(outAudio, data, meta) }
            muxer.stop()
        } finally {
            muxer.release()
            video.release()
            encoder?.release()
        }
    }

    private fun MediaFormat.maxInputSizeOr(fallback: Int): Int =
        if (containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) maxOf(getInteger(MediaFormat.KEY_MAX_INPUT_SIZE), fallback) else fallback

    private fun trackFormat(source: Uri, prefix: String): MediaFormat? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, source, null)
            return (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
                .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith(prefix) == true }
        } finally {
            extractor.release()
        }
    }

    /**
     * Codifica en AAC el PCM leído desde el final hacia el principio. Se prepara al crearse para
     * conocer el formato de salida antes de arrancar el multiplexor.
     */
    private class AudioReverser(pcm: File, private val sampleRate: Int, private val channels: Int) {
        private val file = RandomAccessFile(pcm, "r")
        private val frameBytes = 2 * channels
        private var remainingFrames = file.length() / frameBytes
        private var framesQueued = 0L
        private val codec: MediaCodec
        private val info = MediaCodec.BufferInfo()
        private var inputDone = false
        private var outputDone = false
        private val pending = ArrayDeque<Pair<ByteBuffer, MediaCodec.BufferInfo>>()
        val outputFormat: MediaFormat

        init {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_FRAMES * 2 * channels)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            // El formato de salida llega con el primer resultado; las muestras que salgan antes se
            // guardan para escribirlas cuando el multiplexor esté listo.
            var found: MediaFormat? = null
            while (found == null) {
                feed()
                val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> found = codec.outputFormat
                    index >= 0 -> keep(index)
                }
            }
            outputFormat = found
        }

        private fun feed() {
            if (inputDone) return
            val index = codec.dequeueInputBuffer(TIMEOUT_US)
            if (index < 0) return
            val frames = minOf(CHUNK_FRAMES.toLong(), remainingFrames).toInt()
            val presentation = framesQueued * 1_000_000L / sampleRate
            if (frames == 0) {
                codec.queueInputBuffer(index, 0, 0, presentation, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                inputDone = true
                return
            }
            val bytes = ByteArray(frames * frameBytes)
            remainingFrames -= frames
            file.seek(remainingFrames * frameBytes)
            file.readFully(bytes)
            // Invierte el orden de los cuadros de muestra conservando el orden de canales.
            val reversed = ByteArray(bytes.size)
            for (f in 0 until frames) {
                System.arraycopy(bytes, (frames - 1 - f) * frameBytes, reversed, f * frameBytes, frameBytes)
            }
            val input = codec.getInputBuffer(index)!!
            input.clear()
            input.order(ByteOrder.nativeOrder()).put(reversed)
            codec.queueInputBuffer(index, 0, reversed.size, presentation, 0)
            framesQueued += frames
        }

        private fun keep(index: Int) {
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0 || info.size == 0) {
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                codec.releaseOutputBuffer(index, false)
                return
            }
            val source = codec.getOutputBuffer(index)!!
            source.position(info.offset).limit(info.offset + info.size)
            val copy = ByteBuffer.allocateDirect(info.size).put(source).also { it.flip() }
            val meta = MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) }
            pending.addLast(copy to meta)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            codec.releaseOutputBuffer(index, false)
        }

        /** Escribe con [write] todas las muestras codificadas hasta la marca [untilUs]. */
        fun drainUntil(untilUs: Long, write: (ByteBuffer, MediaCodec.BufferInfo) -> Unit) {
            while (true) {
                while (pending.isNotEmpty() && pending.first().second.presentationTimeUs <= untilUs) {
                    val (data, meta) = pending.removeFirst()
                    write(data, meta)
                }
                if (outputDone || pending.isNotEmpty()) return
                feed()
                val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                if (index >= 0) keep(index)
            }
        }

        fun release() {
            codec.stop()
            codec.release()
            file.close()
        }
    }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 250L
        const val TIMEOUT_US = 10_000L
        const val BITS_PER_PIXEL = 0.6
        const val MIN_BITRATE = 4_000_000
        const val MAX_BITRATE = 80_000_000
        const val AUDIO_BITRATE = 192_000
        const val CHUNK_FRAMES = 1024
    }
}
