package dev.fotogramia.core.media

import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.fotogramia.engine.model.MediaRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Permisos persistentes y disponibilidad de los medios referenciados. La app nunca copia los
 * originales (ADR-0004): si el usuario borra o mueve un archivo, el proyecto lo marca como faltante.
 */
interface MediaAccess {
    /**
     * Conserva el permiso de lectura tras reiniciar. Devuelve `false` si el proveedor no lo
     * admite; en ese caso el medio sigue usable mientras dure la concesión temporal.
     */
    fun persistReadPermission(uri: Uri): Boolean

    suspend fun isAvailable(uri: Uri): Boolean

    /** Identificadores de los medios del proyecto que ya no se pueden abrir. */
    suspend fun missing(media: List<MediaRef>): Set<String>
}

class ContentMediaAccess(private val context: Context) : MediaAccess {

    override fun persistReadPermission(uri: Uri): Boolean = try {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    } catch (e: SecurityException) {
        false
    }

    override suspend fun isAvailable(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (e: IOException) {
            false
        } catch (e: SecurityException) {
            false
        } catch (e: IllegalArgumentException) {
            false
        }
    }

    override suspend fun missing(media: List<MediaRef>): Set<String> =
        media.filterNot { isAvailable(Uri.parse(it.uri)) }.mapTo(mutableSetOf()) { it.id }
}
