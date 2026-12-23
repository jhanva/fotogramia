package dev.fotogramia.engine.playback.proxy

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Codifica un rango del original a H.264 con [Transformer] (el mismo motor que el export, sin
 * efectos de proyecto): solo reduce el tamaño. El rango se recorta con la configuración de recorte
 * de Media3; el sonido pasa por el pipeline de audio de Transformer, que conserva las muestras AAC
 * cuando puede y si no recodifica a AAC; el tiempo de cada cuadro es el del original menos el inicio
 * del rango.
 *
 * Orientación: el tamaño de salida se da ya girado ([TranscodeJob.width] por [TranscodeJob.height]) y
 * `Presentation` actúa sobre el cuadro girado, así un video vertical grabado con rotación sale vertical
 * y sin metadato de rotación. El motor lo comprueba después de codificar.
 *
 * Transformer exige un hilo con `Looper`: todo el trabajo con él ocurre en el hilo principal, y la
 * corrutina que llama solo espera. Al cancelarla se cancela la exportación y se suelta el archivo.
 */
@OptIn(UnstableApi::class)
internal class Media3ProxyTranscoder(private val context: Context) : ProxyTranscoder {

    override suspend fun transcode(job: TranscodeJob, onProgress: (Float) -> Unit) {
        suspendCancellableCoroutine { continuation ->
            val main = Handler(Looper.getMainLooper())
            val holder = ProgressHolder()
            var transformer: Transformer? = null
            var stopped = false

            // Solo se toca en el hilo principal.
            val poll = object : Runnable {
                override fun run() {
                    val current = transformer
                    if (stopped || current == null) return
                    if (current.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                    main.postDelayed(this, PROGRESS_INTERVAL_MS)
                }
            }

            fun stop(cancel: Boolean) {
                stopped = true
                main.removeCallbacks(poll)
                if (cancel) transformer?.cancel()
            }

            main.post {
                if (!continuation.isActive) return@post
                try {
                    val clipping = MediaItem.ClippingConfiguration.Builder().setStartPositionUs(job.range.startUs)
                    if (!job.toEndOfSource) clipping.setEndPositionUs(job.range.endUs)
                    val item = MediaItem.Builder().setUri(Uri.parse(job.sourceUri)).setClippingConfiguration(clipping.build()).build()
                    val edited = EditedMediaItem.Builder(item)
                        .setEffects(
                            Effects(
                                emptyList(),
                                listOf(Presentation.createForWidthAndHeight(job.width, job.height, Presentation.LAYOUT_SCALE_TO_FIT)),
                            ),
                        )
                        .build()
                    val encoders = DefaultEncoderFactory.Builder(context)
                        .setRequestedVideoEncoderSettings(
                            VideoEncoderSettings.Builder().setBitrate(job.bitrate).setiFrameIntervalSeconds(job.gopSeconds).build(),
                        )
                        .build()
                    val started = Transformer.Builder(context)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setEncoderFactory(encoders)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                stop(cancel = false)
                                if (continuation.isActive) continuation.resume(Unit)
                            }

                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                stop(cancel = false)
                                if (continuation.isActive) continuation.resumeWithException(exportException)
                            }
                        })
                        .build()
                    transformer = started
                    started.start(edited, job.output.absolutePath)
                    main.postDelayed(poll, PROGRESS_INTERVAL_MS)
                } catch (e: Exception) {
                    stop(cancel = false)
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }

            continuation.invokeOnCancellation { main.post { stop(cancel = true) } }
        }
    }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 250L
    }
}
