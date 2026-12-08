package dev.fotogramia.core.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.LruCache
import dev.fotogramia.engine.model.MediaRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

/**
 * Forma de onda de un medio con audio: pico absoluto (0 a 1) por cada tramo de [BUCKET_US] de la
 * fuente. Se decodifica una vez por medio con MediaCodec y se guarda en memoria.
 */
class WaveformCache(private val context: Context) {

    private val cache = LruCache<String, FloatArray>(MAX_ENTRIES)
    private val mutex = Mutex()

    fun peek(media: MediaRef): FloatArray? = cache.get(media.uri)

    suspend fun peaks(media: MediaRef): FloatArray? {
        cache.get(media.uri)?.let { return it }
        return mutex.withLock {
            cache.get(media.uri) ?: withContext(Dispatchers.IO) {
                runCatching { decode(Uri.parse(media.uri)) }.getOrNull()
            }?.also { cache.put(media.uri, it) }
        }
    }

    private suspend fun decode(uri: Uri): FloatArray? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            val format = extractor.getTrackFormat(index)
            extractor.selectTrack(index)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else return null
            val peaks = FloatArray((durationUs / BUCKET_US + 1).toInt())
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                while (true) {
                    coroutineContext.ensureActive()
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                        if (inIndex >= 0) {
                            val size = extractor.readSampleData(codec.getInputBuffer(inIndex)!!, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                    if (outIndex < 0) continue
                    val samples = codec.getOutputBuffer(outIndex)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                    val frames = samples.remaining() / channels
                    for (frame in 0 until frames) {
                        val bucket = ((info.presentationTimeUs + frame * 1_000_000L / rate) / BUCKET_US).toInt()
                        if (bucket !in peaks.indices) continue
                        val value = abs(samples.get(frame * channels).toInt()) / 32768f
                        if (value > peaks[bucket]) peaks[bucket] = value
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            } finally {
                codec.release()
            }
            return peaks
        } finally {
            extractor.release()
        }
    }

    companion object {
        const val BUCKET_US = 20_000L
        private const val MAX_ENTRIES = 16
        private const val TIMEOUT_US = 10_000L
    }
}
