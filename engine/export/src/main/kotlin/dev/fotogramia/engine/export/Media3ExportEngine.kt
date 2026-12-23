package dev.fotogramia.engine.export

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.timeline.CompositionCompiler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Implementación con Media3 Transformer. Debe usarse desde un contexto con Looper principal. */
@UnstableApi
class Media3ExportEngine(private val context: Context) : ExportEngine {

    private val mainHandler = Handler(Looper.getMainLooper())

    override suspend fun export(
        project: Project,
        output: File,
        settings: ExportSettings,
        onProgress: (Int) -> Unit,
    ): ExportOutcome = withContext(Dispatchers.Main) {
        if (!settings.audioOnly && settings.keepHdr) {
            if (settings.videoCodec != VideoCodec.HEVC) throw ExportFailedException("El HDR necesita HEVC")
            // Resguardo: algunos casos no compatibles cierran el proceso dentro de Media3 (HdrPolicy).
            val hdrIds = withContext(Dispatchers.IO) { MediaColor.hdrMediaIds(context, project) }
            HdrPolicy.blocker(project, hdrIds)?.let { throw ExportFailedException(it) }
        }
        val canvas = project.canvas
        val (width, height) = ExportFormat.outputSize(canvas.width, canvas.height, settings.shortSide)
        // Se compila con el lienzo al tamaño de salida: todo el modelo es relativo al lienzo, así que
        // texto, desenfoque y máscaras se dibujan a esa resolución en vez de escalarse al final.
        val sized = project.copy(canvas = canvas.copy(width = width, height = height))
        val hdrMode = if (settings.keepHdr) Composition.HDR_MODE_KEEP_HDR else Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL
        val compiled = if (settings.audioOnly) CompositionCompiler.compileAudio(project) else CompositionCompiler.compile(sized, hdrMode)
        val frameRate = canvas.frameRateNum.toDouble() / canvas.frameRateDen
        if (!settings.audioOnly && settings.customBitrateMbps != null) {
            // Se rechaza antes de codificar: pedir una tasa fuera de rango da imagen deshecha o un error del codificador.
            val deviceMax = withContext(Dispatchers.IO) {
                DeviceCodecs.maxBitrate(settings.videoCodec.mimeType, width, height, frameRate, settings.keepHdr)
            }
            val range = ExportFormat.safeBitrateRange(width, height, frameRate, settings.videoCodec, deviceMax)
            ExportFormat.bitrateError(settings.customBitrateMbps, range)?.let { throw ExportFailedException(it) }
        }
        val bitrate = ExportFormat.requestedBitrate(width, height, frameRate, settings)
        val encoders = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
            .setEnableFallback(true)
            .build()
        output.parentFile?.mkdirs()
        if (output.exists()) output.delete()

        coroutineScope {
            var transformer: Transformer? = null
            val progressJob = launch {
                val holder = ProgressHolder()
                while (true) {
                    delay(PROGRESS_INTERVAL_MS)
                    if (transformer?.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                        onProgress(holder.progress)
                    }
                }
            }
            try {
                val result = suspendCancellableCoroutine { continuation ->
                    val builder = Transformer.Builder(context).setEncoderFactory(encoders)
                    if (!settings.audioOnly) builder.setVideoMimeType(settings.videoCodec.mimeType)
                    val instance = builder
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                continuation.resume(exportResult)
                            }

                            override fun onError(
                                composition: Composition,
                                exportResult: ExportResult,
                                exportException: ExportException,
                            ) {
                                continuation.resumeWithException(
                                    ExportFailedException("La exportación falló: ${exportException.errorCodeName}", exportException),
                                )
                            }
                        })
                        .build()
                    transformer = instance
                    continuation.invokeOnCancellation {
                        // Transformer solo acepta llamadas desde el hilo de su Looper.
                        mainHandler.post {
                            instance.cancel()
                            output.delete()
                        }
                    }
                    instance.start(compiled.composition, output.absolutePath)
                }
                onProgress(100)
                ExportOutcome(
                    file = output,
                    approximateDurationUs = if (result.approximateDurationMs == C.TIME_UNSET) C.TIME_UNSET else result.approximateDurationMs * 1000,
                    fileSizeBytes = result.fileSizeBytes,
                    width = result.width,
                    height = result.height,
                    videoEncoderName = result.videoEncoderName,
                    averageVideoBitrate = result.averageVideoBitrate.takeIf { it != C.RATE_UNSET_INT },
                    hdr = result.colorInfo?.colorTransfer.let { it == C.COLOR_TRANSFER_HLG || it == C.COLOR_TRANSFER_ST2084 },
                )
            } catch (e: Exception) {
                output.delete()
                throw e
            } finally {
                progressJob.cancel()
            }
        }
    }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 250L
    }
}
