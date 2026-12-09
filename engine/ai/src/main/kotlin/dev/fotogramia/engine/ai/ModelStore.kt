package dev.fotogramia.engine.ai

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Acceso de solo lectura a los modelos empaquetados en la app. */
interface BundledModels {
    /** Abre el modelo empaquetado o devuelve null si el APK no lo trae. */
    fun open(file: String): InputStream?
}

/** Estado de un modelo en este dispositivo. */
sealed interface ModelState {
    /** Empaquetado; [verified] es null mientras no se haya comprobado su SHA-256 en esta versión. */
    data class Bundled(val verified: Boolean?) : ModelState

    /** Importado por el usuario y verificado al copiarlo. */
    data object Imported : ModelState

    /** Importable pero aún no importado, o empaquetado y ausente del APK. */
    data object Missing : ModelState
}

/** Resultado de importar un archivo. Los rechazados no dejan nada en disco. */
sealed interface ImportResult {
    data object Imported : ImportResult
    data object NotImportable : ImportResult
    data class WrongSize(val actual: Long, val expected: Long) : ImportResult
    data class WrongHash(val actual: String) : ImportResult
}

/**
 * Gestor de modelos (ADR-0008 y ADR-0021). Verifica por SHA-256 todo modelo antes de usarlo:
 * los empaquetados una vez por versión de la app ([versionKey]), los importados al copiarlos.
 * Un modelo importado se escribe primero en un temporal y solo se mueve a su nombre final si el
 * tamaño y el hash coinciden con el manifiesto.
 */
class ModelStore(
    val manifest: ModelManifest,
    private val bundled: BundledModels,
    private val importDir: File,
    private val versionKey: String,
) {
    private val verifiedFile = File(importDir, VERIFIED_FILE)

    fun state(spec: ModelSpec): ModelState = when (spec.delivery) {
        ModelDelivery.BUNDLED -> {
            val present = bundled.open(spec.file)?.use { true } ?: false
            if (!present) ModelState.Missing else ModelState.Bundled(verifiedRecords()[spec.id]?.let { it == spec.sha256 })
        }
        ModelDelivery.IMPORT -> if (importedFile(spec) != null) ModelState.Imported else ModelState.Missing
    }

    /**
     * Calcula el SHA-256 del modelo empaquetado y guarda el resultado para esta versión de la app.
     * Devuelve false si no coincide o si el APK no trae el modelo.
     */
    fun verifyBundled(spec: ModelSpec): Boolean {
        require(spec.delivery == ModelDelivery.BUNDLED) { "${spec.id} no es empaquetado" }
        val actual = bundled.open(spec.file)?.use { sha256(it) } ?: return false
        val records = verifiedRecords().toMutableMap()
        records[spec.id] = actual
        writeRecords(records)
        return actual == spec.sha256
    }

    /** Archivo del modelo importado, solo si existe con el tamaño autorizado. */
    fun importedFile(spec: ModelSpec): File? {
        if (spec.delivery != ModelDelivery.IMPORT) return null
        val file = File(importDir, spec.file)
        return file.takeIf { it.isFile && it.length() == spec.bytes }
    }

    fun import(spec: ModelSpec, input: InputStream): ImportResult {
        if (spec.delivery != ModelDelivery.IMPORT) return ImportResult.NotImportable
        importDir.mkdirs()
        val temp = File(importDir, spec.file + ".part")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            temp.outputStream().use { out ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > spec.bytes) return ImportResult.WrongSize(total, spec.bytes)
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                }
                out.flush()
                out.fd.sync()
            }
            if (total != spec.bytes) return ImportResult.WrongSize(total, spec.bytes)
            val actual = digest.digest().toHex()
            if (actual != spec.sha256) return ImportResult.WrongHash(actual)
            move(temp, File(importDir, spec.file))
            return ImportResult.Imported
        } finally {
            temp.delete()
        }
    }

    fun delete(spec: ModelSpec): Boolean {
        if (spec.delivery != ModelDelivery.IMPORT) return false
        return File(importDir, spec.file).delete()
    }

    private fun verifiedRecords(): Map<String, String> {
        if (!verifiedFile.isFile) return emptyMap()
        val lines = verifiedFile.readLines()
        if (lines.firstOrNull() != versionKey) return emptyMap()
        return lines.drop(1).mapNotNull { line ->
            val parts = line.split(' ')
            if (parts.size == 2) parts[0] to parts[1] else null
        }.toMap()
    }

    private fun writeRecords(records: Map<String, String>) {
        importDir.mkdirs()
        val text = buildString {
            appendLine(versionKey)
            records.forEach { (id, sha) -> appendLine("$id $sha") }
        }
        val temp = File(importDir, "$VERIFIED_FILE.tmp")
        temp.writeText(text)
        move(temp, verifiedFile)
    }

    private fun move(from: File, to: File) {
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            throw IOException("No se pudo guardar ${to.name}", e)
        }
    }

    companion object {
        private const val VERIFIED_FILE = "verified.txt"
        private const val BUFFER = 1 shl 16

        fun sha256(input: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
            return digest.digest().toHex()
        }

        private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
