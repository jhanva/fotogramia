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
}

@Singleton
class DeviceExportCapabilities @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : ExportCapabilities {

    override fun canEncode(codec: VideoCodec, width: Int, height: Int, frameRate: Double, hdr: Boolean): Boolean =
        DeviceCodecs.canEncode(codec.mimeType, width, height, frameRate, hdr)

    override fun hdrMediaIds(project: Project): Set<String> = MediaColor.hdrMediaIds(context, project)
}
