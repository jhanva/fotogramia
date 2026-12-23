package dev.fotogramia.feature.export

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.fotogramia.engine.export.DeviceCodecs
import dev.fotogramia.engine.export.MediaColor
import dev.fotogramia.engine.export.VideoCodec
import dev.fotogramia.engine.model.Project
import javax.inject.Inject
import javax.inject.Singleton

/** Lo que el dispositivo y los medios permiten exportar (ADR-0020). Llamar fuera del hilo principal. */
interface ExportCapabilities {
    fun canEncode(codec: VideoCodec, width: Int, height: Int, frameRate: Double, hdr: Boolean): Boolean
    fun hdrMediaIds(project: Project): Set<String>

    /** Máxima tasa de video, en bits por segundo, que informa el codificador para ese tamaño; `null` si no la informa. */
    fun maxBitrate(codec: VideoCodec, width: Int, height: Int, frameRate: Double, hdr: Boolean): Int? = null
}

@Singleton
class DeviceExportCapabilities @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : ExportCapabilities {

    override fun canEncode(codec: VideoCodec, width: Int, height: Int, frameRate: Double, hdr: Boolean): Boolean =
        DeviceCodecs.canEncode(codec.mimeType, width, height, frameRate, hdr)

    override fun maxBitrate(codec: VideoCodec, width: Int, height: Int, frameRate: Double, hdr: Boolean): Int? =
        DeviceCodecs.maxBitrate(codec.mimeType, width, height, frameRate, hdr)

    override fun hdrMediaIds(project: Project): Set<String> = MediaColor.hdrMediaIds(context, project)
}
