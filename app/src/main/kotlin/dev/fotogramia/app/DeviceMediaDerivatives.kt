package dev.fotogramia.app

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import dev.fotogramia.core.media.MediaDerivatives
import dev.fotogramia.core.media.MediaProbeException
import dev.fotogramia.engine.export.ReverseProxyBuilder
import dev.fotogramia.engine.model.MediaRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Cuadros con `MediaMetadataRetriever` y proxies invertidos con [ReverseProxyBuilder]. */
class DeviceMediaDerivatives(private val context: Context) : MediaDerivatives {

    override suspend fun extractFrame(media: MediaRef, sourceUs: Long, output: File): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.parse(media.uri))
            val frame = retriever.getFrameAtTime(sourceUs, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: throw MediaProbeException("No se pudo leer el cuadro")
            output.parentFile?.mkdirs()
            val partial = File(output.parentFile, output.name + ".partial")
            partial.outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
            check(partial.renameTo(output)) { "No se pudo guardar el cuadro" }
            val size = frame.width to frame.height
            frame.recycle()
            size
        } finally {
            retriever.release()
        }
    }

    @OptIn(UnstableApi::class)
    override suspend fun buildReversed(media: MediaRef, output: File, onProgress: (Int) -> Unit) {
        ReverseProxyBuilder(context).build(Uri.parse(media.uri), output, onProgress)
    }
}
