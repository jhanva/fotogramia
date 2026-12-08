package dev.fotogramia.engine.export

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.Project

/** Transferencia de color de los medios, leída del contenedor sin decodificar (ADR-0020). */
object MediaColor {

    /** Videos de [project] con transferencia HLG o PQ. Un medio que no se puede leer cuenta como SDR. */
    fun hdrMediaIds(context: Context, project: Project): Set<String> =
        project.media.filter { it.kind == MediaKind.VIDEO && isHdr(context, Uri.parse(it.uri)) }.map { it.id }.toSet()

    fun isHdr(context: Context, uri: Uri): Boolean {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
                .filter { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
                .any { format ->
                    format.containsKey(MediaFormat.KEY_COLOR_TRANSFER) &&
                        format.getInteger(MediaFormat.KEY_COLOR_TRANSFER).let {
                            it == MediaFormat.COLOR_TRANSFER_HLG || it == MediaFormat.COLOR_TRANSFER_ST2084
                        }
                }
        } catch (e: Exception) {
            false
        } finally {
            extractor.release()
        }
    }
}
