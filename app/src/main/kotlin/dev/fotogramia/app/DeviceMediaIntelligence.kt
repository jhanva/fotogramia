package dev.fotogramia.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import dev.fotogramia.core.media.MediaIntelligence
import dev.fotogramia.engine.ai.AndroidModelStore
import dev.fotogramia.engine.ai.FaceDetector
import dev.fotogramia.engine.ai.LiteRtModel
import dev.fotogramia.engine.ai.ModelIds
import dev.fotogramia.engine.ai.ModelStore
import dev.fotogramia.engine.ai.SuperResolution
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.SpokenWord
import dev.fotogramia.engine.speech.AudioDecoder
import dev.fotogramia.engine.speech.WhisperModel
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Análisis con los modelos locales (ADR-0022): whisper, BlazeFace y Real-ESRGAN. */
class DeviceMediaIntelligence(private val context: Context, private val models: ModelStore) : MediaIntelligence {

    override suspend fun transcribe(
        media: MediaRef,
        sourceStartUs: Long,
        sourceEndUs: Long,
        language: String,
        onProgress: (Float) -> Unit,
    ): List<SpokenWord> = withContext(Dispatchers.Default) {
        val samples = AudioDecoder.decode(context, Uri.parse(media.uri), sourceStartUs, sourceEndUs) { onProgress(it * DECODE_SHARE) }
        if (samples == null || samples.isEmpty()) return@withContext emptyList()
        coroutineContext.ensureActive()
        val vad = AndroidModelStore.bundledFile(context, models.manifest.byId(ModelIds.SILERO_VAD))
        val model = loadWhisper()
        try {
            coroutineScope {
                val poll = launch {
                    while (isActive) {
                        delay(POLL_MS)
                        onProgress(DECODE_SHARE + (1 - DECODE_SHARE) * model.progress() / 100f)
                    }
                }
                val work = async { model.transcribe(samples, language, vadModel = vad) }
                val segments = try {
                    work.await()
                } catch (e: CancellationException) {
                    model.cancel()
                    throw e
                } finally {
                    poll.cancel()
                }
                segments.flatMap { segment ->
                    val words = segment.words.ifEmpty {
                        listOf(dev.fotogramia.engine.speech.WhisperWord(segment.startMs, segment.endMs, segment.text))
                    }
                    words.filter { it.text.isNotBlank() }.map {
                        SpokenWord(sourceStartUs + it.startMs * 1000, sourceStartUs + it.endMs * 1000, it.text)
                    }
                }
            }
        } finally {
            model.close()
        }
    }

    /** whisper small si se importó (más preciso, más lento); si no, el base empaquetado. */
    private fun loadWhisper(): WhisperModel {
        val small = models.importedFile(models.manifest.byId(ModelIds.WHISPER_SMALL))
        if (small != null) {
            runCatching { return WhisperModel.fromFile(small) }.onFailure { Log.w(TAG, "No se pudo cargar whisper small", it) }
        }
        return WhisperModel.fromAsset(context.assets, models.manifest.byId(ModelIds.WHISPER_BASE))
    }

    override suspend fun faceCenters(media: MediaRef, sourceTimesUs: List<Long>, onProgress: (Float) -> Unit): List<Float?> =
        withContext(Dispatchers.Default) {
            val detector = FaceDetector(LiteRtModel.fromAsset(context.assets, models.manifest.byId(ModelIds.BLAZE_FACE_FULL_RANGE)))
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, Uri.parse(media.uri))
                sourceTimesUs.mapIndexed { index, timeUs ->
                    coroutineContext.ensureActive()
                    val frame = retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, FRAME_SIDE, FRAME_SIDE)
                    val center = frame?.let { bitmap ->
                        try {
                            detector.detect(bitmap).maxByOrNull { it.area }?.centerX?.coerceIn(0f, 1f)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                    onProgress((index + 1).toFloat() / sourceTimesUs.size)
                    center
                }
            } finally {
                retriever.release()
                detector.close()
            }
        }

    override suspend fun upscale(media: MediaRef, output: File, onProgress: (Float) -> Unit): Pair<Int, Int> =
        withContext(Dispatchers.Default) {
            val source = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(media.uri))) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            require(maxOf(source.width, source.height) <= MediaIntelligence.MAX_UPSCALE_INPUT) { "La imagen ya tiene resolución suficiente" }
            val job = coroutineContext
            val upscaled = SuperResolution(LiteRtModel.fromAsset(context.assets, models.manifest.byId(ModelIds.REAL_ESRGAN_X4))).use { sr ->
                val start = System.nanoTime()
                sr.upscale(source, onProgress) { job.isActive }.also {
                    Log.i(TAG, "Superresolución ${source.width}x${source.height} en ${(System.nanoTime() - start) / 1_000_000} ms")
                }
            }
            source.recycle()
            val longest = maxOf(upscaled.width, upscaled.height)
            val final = if (longest > MediaIntelligence.MAX_UPSCALE_OUTPUT) {
                val ratio = MediaIntelligence.MAX_UPSCALE_OUTPUT.toFloat() / longest
                Bitmap.createScaledBitmap(upscaled, (upscaled.width * ratio).toInt(), (upscaled.height * ratio).toInt(), true).also { upscaled.recycle() }
            } else {
                upscaled
            }
            output.parentFile?.mkdirs()
            output.outputStream().use { final.compress(Bitmap.CompressFormat.PNG, 100, it) }
            (final.width to final.height).also { final.recycle() }
        }

    private companion object {
        const val TAG = "FotogramiaIA"
        const val DECODE_SHARE = 0.15f
        const val POLL_MS = 250L
        const val FRAME_SIDE = 320
    }
}
