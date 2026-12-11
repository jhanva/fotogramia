package dev.fotogramia.core.storage

import dev.fotogramia.engine.model.Cover
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.ProjectCodec
import dev.fotogramia.engine.model.ProjectSanity
import java.io.File

/** Resumen para la lista de proyectos, sin cargar el documento entero en la UI. */
data class ProjectSummary(
    val id: String,
    val name: String,
    val durationUs: Long,
    val clipCount: Int,
    val modifiedAtMs: Long,
    val canvasWidth: Int,
    val canvasHeight: Int,
    val frameRate: Double = 30.0,
    val cover: Cover? = null,
    /** El documento y su respaldo no se pueden leer: solo se puede eliminar. */
    val damaged: Boolean = false,
)

/** Resultado de abrir un proyecto: indica si hubo que recurrir al respaldo. */
data class LoadedProject(val project: Project, val recoveredFromBackup: Boolean)

class ProjectNotFoundException(id: String) : Exception("No existe el proyecto $id")
class ProjectCorruptedException(id: String, cause: Throwable) : Exception("El proyecto $id no se puede leer", cause)

/**
 * Proyectos guardados como carpetas dentro de [root] (ADR-0004): `project.json` es la fuente de
 * verdad y `project.json.bak` la versión anterior. Los medios originales nunca se copian ni se
 * modifican; el documento solo guarda sus URI.
 */
class ProjectStore(private val root: File) {

    private fun dir(id: String): File {
        require(ID_PATTERN.matches(id)) { "Identificador de proyecto inválido" }
        return File(root, id)
    }

    /** Carpeta [name] dentro del proyecto para archivos derivados (cuadros, proxies); se crea si falta. */
    fun assetDir(id: String, name: String): File {
        require(ASSET_PATTERN.matches(name)) { "Carpeta inválida" }
        return File(dir(id), name).apply { mkdirs() }
    }

    private fun documentOf(id: String) = File(dir(id), DOCUMENT)
    private fun backupOf(id: String) = File(dir(id), BACKUP)

    fun save(project: Project) {
        AtomicFile.write(documentOf(project.id), ProjectCodec.encode(project).toByteArray(Charsets.UTF_8), backupOf(project.id))
    }

    fun load(id: String): LoadedProject {
        val document = documentOf(id)
        val backup = backupOf(id)
        if (!document.exists() && !backup.exists()) throw ProjectNotFoundException(id)
        val primary = runCatching { decode(document, id) }
        primary.getOrNull()?.let { return LoadedProject(it, recoveredFromBackup = false) }
        val fallback = runCatching { decode(backup, id) }
        fallback.getOrNull()?.let { return LoadedProject(it, recoveredFromBackup = true) }
        throw ProjectCorruptedException(id, primary.exceptionOrNull() ?: fallback.exceptionOrNull()!!)
    }

    fun list(): List<ProjectSummary> {
        val dirs = root.listFiles { file -> file.isDirectory && ID_PATTERN.matches(file.name) } ?: return emptyList()
        return dirs.mapNotNull { folder ->
            val loaded = try {
                load(folder.name)
            } catch (e: ProjectNotFoundException) {
                return@mapNotNull null
            } catch (e: Exception) {
                return@mapNotNull damagedSummary(folder)
            }
            val project = loaded.project
            ProjectSummary(
                id = project.id,
                name = project.name,
                durationUs = project.durationUs,
                clipCount = project.tracks.sumOf { it.clips.size },
                modifiedAtMs = File(folder, DOCUMENT).lastModified(),
                canvasWidth = project.canvas.width,
                canvasHeight = project.canvas.height,
                frameRate = project.canvas.frameRateNum.toDouble() / project.canvas.frameRateDen,
                cover = project.cover,
            )
        }.sortedByDescending { it.modifiedAtMs }
    }

    fun delete(id: String) {
        dir(id).deleteRecursively()
    }

    fun duplicate(id: String, newId: String, newName: String): Project {
        val copy = load(id).project.copy(id = newId, name = newName)
        save(copy)
        return copy
    }

    /**
     * Lee un documento con límites (Fase 5): tamaño máximo, valores razonables ([ProjectSanity]) y
     * el identificador de su carpeta, para que un documento copiado o manipulado nunca se guarde
     * encima de otro proyecto.
     */
    private fun decode(file: File, id: String): Project {
        if (file.length() > MAX_DOCUMENT_BYTES) throw IllegalArgumentException("El documento es demasiado grande")
        val project = ProjectCodec.decode(file.readText(Charsets.UTF_8))
        val problems = ProjectSanity.problems(project)
        if (problems.isNotEmpty()) throw IllegalArgumentException("Documento inválido: $problems")
        return if (project.id == id) project else project.copy(id = id)
    }

    private fun damagedSummary(folder: File) = ProjectSummary(
        id = folder.name,
        name = "Proyecto dañado",
        durationUs = 0,
        clipCount = 0,
        modifiedAtMs = maxOf(File(folder, DOCUMENT).lastModified(), folder.lastModified()),
        canvasWidth = 0,
        canvasHeight = 0,
        damaged = true,
    )

    private companion object {
        const val DOCUMENT = "project.json"
        const val BACKUP = "project.json.bak"

        /** Un proyecto real ocupa decenas de KB; 16 MB ya no es un documento razonable. */
        const val MAX_DOCUMENT_BYTES = 16L * 1024 * 1024

        /** Evita rutas con separadores o `..` (path traversal) en los identificadores. */
        val ID_PATTERN = Regex("^[A-Za-z0-9_-]{1,64}$")
        private val ASSET_PATTERN = Regex("^[a-z]{1,16}$")
    }
}
