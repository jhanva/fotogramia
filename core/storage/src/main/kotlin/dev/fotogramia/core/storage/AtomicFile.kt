package dev.fotogramia.core.storage

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Escritura atómica: se escribe un temporal, se sincroniza a disco y se renombra sobre el destino.
 * Un corte en cualquier punto deja el archivo anterior intacto o el nuevo completo, nunca uno a
 * medias. Antes de reemplazar se conserva la versión previa como respaldo.
 */
internal object AtomicFile {

    fun write(target: File, content: ByteArray, backup: File? = null) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, target.name + ".tmp")
        FileOutputStream(temp).use { out ->
            out.write(content)
            out.flush()
            out.fd.sync()
        }
        if (backup != null && target.exists()) {
            Files.copy(target.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
