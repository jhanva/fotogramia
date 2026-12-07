package dev.fotogramia.engine.export

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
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
        val compiled = CompositionCompiler.compile(project)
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
                    val instance = Transformer.Builder(context)
                        .setVideoMimeType(settings.videoCodec.mimeType)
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
